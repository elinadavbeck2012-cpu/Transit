"""Builds the compact timetable database the app ships and downloads.

Usage: python build_db.py <gtfs.zip or extracted dir> <output dir>

Writes transit.db.z (gzip) and manifest.json. Every value comes from the
Ministry of Transport GTFS file; nothing is filled in when it is missing.
See docs/database.md for the format.
"""
import datetime as dt
import gzip
import hashlib
import json
import math
import multiprocessing
import os
import re
import shutil
import sqlite3
import sys
import tempfile
import zipfile

import duckdb

SCHEMA_VERSION = 1
FILES = ["agency", "calendar", "routes", "stops", "trips", "stop_times", "shapes"]
DAYS = "sunday monday tuesday wednesday thursday friday saturday".split()
SHAPE_TOLERANCE_M = 8

SCHEMA = """
create table meta(key text primary key, value text not null) without rowid;
create table agency(id integer primary key, name text not null);
create table stop(id integer primary key, code integer, name text not null, city text not null,
  street text not null, platform text not null, lat integer not null, lon integer not null,
  parent integer, kind integer not null, norm text not null);
create table route(id integer primary key, agency integer not null, num text not null,
  origin text not null, dest text not null, line integer, dir text not null, type integer not null);
create table service(id integer primary key, days integer not null, start integer not null, end integer not null);
create table pattern(id integer primary key, route integer not null, shape integer, headsign text not null, stops blob not null);
create table trip(pattern integer not null, service integer not null, start integer not null, wheelchair integer not null);
create table stop_pattern(stop integer not null, pattern integer not null, primary key(stop, pattern)) without rowid;
create table shape(id integer primary key, points blob not null);
"""


def varint(out, n):
    """Zigzag varint, matching Varint.kt."""
    n = n * 2 if n >= 0 else -n * 2 - 1
    while n > 127:
        out.append(n & 127 | 128)
        n >>= 7
    out.append(n)


def encode_stops(stops):
    """stops: [(stop_id, seconds since trip start, flags)]; flags 1 = no boarding, 2 = no alighting."""
    out = bytearray()
    prev_id = prev_t = 0
    for sid, t, flags in stops:
        varint(out, sid - prev_id)
        varint(out, (t - prev_t) * 4 + flags)
        prev_id, prev_t = sid, t
    return bytes(out)


def simplify(points, tolerance=SHAPE_TOLERANCE_M):
    """Douglas-Peucker on [(lon, lat)] with a tolerance in metres."""
    if len(points) < 3:
        return points
    kx = 111320 * math.cos(math.radians(points[0][1]))
    q = [(x * kx, y * 110574) for x, y in points]
    keep = [False] * len(q)
    keep[0] = keep[-1] = True
    stack = [(0, len(q) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = q[a]
        dx, dy = q[b][0] - ax, q[b][1] - ay
        length = dx * dx + dy * dy
        worst, index = 0, 0
        for i in range(a + 1, b):
            px, py = q[i][0] - ax, q[i][1] - ay
            t = max(0, min(1, (px * dx + py * dy) / length)) if length else 0
            d = (px - t * dx) ** 2 + (py - t * dy) ** 2
            if d > worst:
                worst, index = d, i
        if worst > tolerance * tolerance:
            keep[index] = True
            stack += [(a, index), (index, b)]
    return [p for p, k in zip(points, keep) if k]


def encode_shape(points):
    out = bytearray()
    px = py = 0
    for lon, lat in simplify(points):
        x, y = round(lon * 1e5), round(lat * 1e5)
        varint(out, x - px)
        varint(out, y - py)
        px, py = x, y
    return bytes(out)


def normalize(text):
    """Search key. Must stay identical to SearchText.normalize in the app."""
    text = re.sub(r"[\"'`׳״’”“]", "", text)
    text = re.sub(r"[^0-9A-Za-z\u05d0-\u05ea]+", " ", text)
    text = " ".join(text.lower().split())
    # The timetable shortens "station" in several ways; people type the full word.
    text = re.sub(r"(^| )ת מרכזית(?= |$)", r"\1תחנה מרכזית", text)
    return re.sub(r"(^| )ת רכבת(?= |$)", r"\1תחנת רכבת", text)


def clean_name(text):
    return re.sub(r"\s+", " ", text.replace("''", '"')).strip()


def parse_stop_desc(desc):
    m = re.match(r"\s*רחוב:(.*?)עיר:(.*?)רציף:(.*?)קומה:", desc or "")
    return [clean_name(x) for x in m.groups()] if m else ["", "", ""]


def parse_route(long_name, desc):
    """Returns (origin, destination, licensed line number, direction)."""
    ends = (long_name or "").split("<->")
    origin = clean_name(ends[0])
    dest = clean_name(re.sub(r"-\d.?$", "", ends[1])) if len(ends) > 1 else ""
    m = re.match(r"(\d+)-(\d+)-", desc or "")
    return origin, dest, int(m[1]) if m else None, m[2] if m else ""


def load(con, folder):
    for name in FILES:
        path = os.path.join(folder, name + ".txt")
        con.execute(
            f"create table {name} as select * from read_csv(?, header=true, all_varchar=true, "
            "delim=',', quote='\"', escape='\"')", [path])
    con.execute("""
        create table st as select trip_id, stop_sequence::int seq, stop_id::int sid,
          split_part(departure_time,':',1)::int*3600 + split_part(departure_time,':',2)::int*60
            + split_part(departure_time,':',3)::int t,
          (coalesce(pickup_type,'0')='1')::int + 2*(coalesce(drop_off_type,'0')='1')::int flags
        from stop_times""")


def build(folder, db_path, built_at):
    con = duckdb.connect()
    load(con, folder)
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    db.executescript(SCHEMA)
    q = lambda sql: con.execute(sql).fetchall()

    db.executemany("insert into agency values(?,?)",
                   [(int(a), clean_name(n)) for a, n in q("select agency_id, agency_name from agency")])
    routes = q("select route_id::int, agency_id::int, coalesce(route_short_name,''), route_long_name, route_desc, route_type::int from routes")
    db.executemany("insert into route values(?,?,?,?,?,?,?,?)",
                   [(r, a, n.strip(), *parse_route(l, d), t) for r, a, n, l, d, t in routes])
    db.executemany("insert into service values(?,?,?,?)", [
        (int(r[0]), sum(int(v) << i for i, v in enumerate(r[1:8])), int(r[8]), int(r[9]))
        for r in q(f"select service_id,{','.join(DAYS)},start_date,end_date from calendar")])

    # Trips with the same route, shape and relative times share one pattern.
    con.execute("""
        create table tp as select trip_id, min(t) start,
          md5(string_agg(sid||','||(t-t0)||','||flags, ';' order by seq)) h
        from (select *, min(t) over (partition by trip_id) t0 from st) group by 1""")
    con.execute("""
        create table pt as select tp.*, dense_rank() over (order by route_id::int, shape_id, trip_headsign, h) p,
          route_id::int route, shape_id::int shape, coalesce(trip_headsign,'') head, service_id::int svc,
          coalesce(wheelchair_accessible::int,0) wheel
        from tp join trips using(trip_id)""")
    patterns = q("""
        select p, any_value(route), any_value(shape), any_value(head),
          list((sid, t-start, flags) order by seq)
        from st join (select p, min(trip_id) trip_id from pt group by p) using(trip_id)
          join pt using(trip_id, p) group by p order by p""")
    db.executemany("insert into pattern values(?,?,?,?,?)",
                   [(p, r, s, clean_name(h), encode_stops(v)) for p, r, s, h, v in patterns])
    db.executemany("insert or ignore into stop_pattern values(?,?)",
                   [(s[0], p) for p, _, _, _, v in patterns for s in v])
    db.executemany("insert into trip values(?,?,?,?)",
                   q("select p, svc, start, wheel from pt order by 1,2,3"))

    kind = {}
    route_type = {r[0]: r[5] for r in routes}
    # Rail wins over tram, tram over cable, everything else is a bus.
    rank = {2: 3, 0: 2, 5: 1}
    for _, r, _, _, v in patterns:
        t = route_type[r]
        t = t if t in rank else 3
        for s in v:
            if s[0] not in kind or rank.get(t, 0) > rank.get(kind[s[0]], 0):
                kind[s[0]] = t
    # A parent station takes the kind of its platforms, so it can be shown in their place.
    parents = dict(q("""select c.stop_id::int, c.parent_station::int from stops c
        join stops p on p.stop_id = c.parent_station"""))
    for child, parent in parents.items():
        k = kind.get(child)
        if k is not None and (parent not in kind or rank.get(k, 0) > rank.get(kind[parent], 0)):
            kind[parent] = k
    rows = []
    for sid, code, name, desc, lat, lon in q(
            "select stop_id::int, try_cast(stop_code as int), stop_name, stop_desc, stop_lat::double, stop_lon::double from stops"):
        street, city, platform = parse_stop_desc(desc)
        name = clean_name(name)
        # -1: no trips in the current timetable.
        rows.append((sid, code, name, city, street, platform, round(lat * 1e6), round(lon * 1e6),
                     parents.get(sid), kind.get(sid, -1), normalize(f"{name} {city}")))
    db.executemany("insert into stop values(?,?,?,?,?,?,?,?,?,?,?)", rows)

    used = "select distinct shape from pt where shape is not null"
    shapes = q(f"""select shape_id::int, list((shape_pt_lon::double, shape_pt_lat::double) order by shape_pt_sequence::int)
        from shapes where shape_id::int in ({used}) group by 1""")
    # DuckDB runs threads, so the workers must not be forked from this process.
    with multiprocessing.get_context("spawn").Pool() as pool:
        blobs = pool.map(encode_shape, [s[1] for s in shapes], chunksize=50)
    db.executemany("insert into shape values(?,?)", [(s[0], b) for s, b in zip(shapes, blobs)])

    valid_from, valid_to = q("select min(start_date), max(end_date) from calendar")[0]
    meta = {"schema": SCHEMA_VERSION, "built_at": built_at, "valid_from": valid_from, "valid_to": valid_to}
    db.executemany("insert into meta values(?,?)", [(k, str(v)) for k, v in meta.items()])
    db.executescript("""
        create index trip_pattern on trip(pattern, service);
        create index pattern_route on pattern(route);
        create index stop_code on stop(code);
        create index stop_parent on stop(parent);
        create index route_num on route(num);
        analyze;""")
    db.commit()
    db.execute("vacuum")
    counts = {t: db.execute(f"select count(*) from {t}").fetchone()[0]
              for t in ("stop", "route", "pattern", "trip", "shape")}
    db.close()
    return meta, counts


# A feed far below the usual size means a broken download, not a quiet day.
MINIMUM = {"stop": 25000, "route": 5000, "pattern": 5000, "trip": 150000, "shape": 4000}


def main(source, out, check=True):
    os.makedirs(out, exist_ok=True)
    built_at = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    with tempfile.TemporaryDirectory() as tmp:
        folder = source
        if os.path.isfile(source):
            with zipfile.ZipFile(source) as z:
                for name in FILES:
                    z.extract(name + ".txt", tmp)
            folder = tmp
        db_path = os.path.join(tmp, "transit.db")
        meta, counts = build(folder, db_path, built_at)
        if check:
            small = {k: counts[k] for k, v in MINIMUM.items() if counts[k] < v}
            if small:
                sys.exit(f"timetable looks incomplete, refusing to publish: {small}")
        target = os.path.join(out, "transit.db.z")
        with open(db_path, "rb") as src, open(target, "wb") as raw, \
                gzip.GzipFile(filename="", fileobj=raw, mode="wb", compresslevel=9, mtime=0) as dst:
            shutil.copyfileobj(src, dst)
        size = os.path.getsize(db_path)
    with open(target, "rb") as f:
        data = f.read()
    manifest = {**meta, "file": "transit.db.z", "bytes": len(data), "db_bytes": size,
                "sha256": hashlib.sha256(data).hexdigest(), "counts": counts}
    with open(os.path.join(out, "manifest.json"), "w") as f:
        json.dump(manifest, f, indent=1)
    print(json.dumps(manifest, indent=1))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
