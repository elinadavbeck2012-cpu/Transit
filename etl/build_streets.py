"""Builds the street list the app searches while the user types.

Usage: python build_streets.py app/src/main/assets/transit.db.z app/src/main/assets/streets.bin

Reads the latest Overture Maps release (roads and city borders, made from
OpenStreetMap, ODbL). A few cities, Hadera for one, have no border there; their
streets take the city of the nearest stop in the timetable. Streets rarely change, so the result is kept in git and
this is run by hand. It holds no house numbers: the source has none for Israel.

The file is gzipped UTF-8 text. "=city" opens a city, and every following line
is "name<TAB>lat<TAB>lon" in units of 1e-5 degrees.
"""
import collections
import gzip
import os
import re
import sqlite3
import sys
import tempfile

import pyarrow.compute as pc
import pyarrow.dataset as ds
import pyarrow.fs as fs
import shapely

BUCKET = "overturemaps-us-west-2"
WEST, SOUTH, EAST, NORTH = 34.15, 29.4, 35.95, 33.45
# Classes that carry addresses. Trails and motorways do not.
CLASSES = {"residential", "living_street", "unclassified", "tertiary", "secondary", "primary", "trunk", "pedestrian", "service", "footway", "steps"}
STOP_DEGREES = 0.006  # about 600 m
HEBREW = re.compile("[\u05d0-\u05ea]")
ROAD_NUMBER = re.compile(r"^(כביש|דרך|מחלף|צומת)? ?[\d/ ]+$")


def hebrew_name(names):
    if not names:
        return None
    common = dict(names.get("common") or [])
    for name in (common.get("he"), names.get("primary")):
        if name and HEBREW.search(name) and not ROAD_NUMBER.match(name):
            return re.sub(r"\s+", " ", name).strip()
    return None


def letters(name):
    return re.sub("[^\u05d0-\u05ea]", "", name)


def city_name(name):
    """One spelling per city, the one the timetable uses."""
    name = re.sub(r"^(מערב|מזרח) ירושלים$", "ירושלים", name)
    return re.sub(r"^קריית ", "קרית ", name)


def pick_point(points):
    """The segment closest to the middle of the street, so that the point is on the street itself."""
    lat = sum(p[0] for p in points) / len(points)
    lon = sum(p[1] for p in points) / len(points)
    return min(points, key=lambda p: (p[0] - lat) ** 2 + ((p[1] - lon) * 0.85) ** 2)


def group_streets(segments, cities, stops=()):
    """segments: [(name, lat, lon)]; cities: [(name, polygon)]; stops: [(city, lat, lon)]. Returns {city: {street: (lat, lon)}}."""
    tree = shapely.STRtree([polygon for _, polygon in cities])
    area = [polygon.area for _, polygon in cities]
    points = shapely.points([(lon, lat) for _, lat, lon in segments])
    city_of = {}
    # The largest, because the quarters of Haifa are listed as cities inside it.
    for segment, city in zip(*tree.query(points, predicate="within")):
        if segment not in city_of or area[city] > area[city_of[segment]]:
            city_of[segment] = city
    city_of = {segment: cities[city][0] for segment, city in city_of.items()}
    rest = [i for i in range(len(segments)) if i not in city_of]
    if stops and rest:
        spelling = {letters(name): name for name, _ in cities}
        near = shapely.STRtree(shapely.points([(lon, lat) for _, lat, lon in stops]))
        for i, stop in zip(*near.query_nearest(points[rest], max_distance=STOP_DEGREES, all_matches=False)):
            city = stops[stop][0]
            city_of[rest[i]] = spelling.get(letters(city), city)
    found = collections.defaultdict(lambda: collections.defaultdict(list))
    for i, (name, lat, lon) in enumerate(segments):
        # A street far from every city and stop has no city to show, so it is left out.
        if i in city_of:
            found[city_name(city_of[i])][name].append((lat, lon))
    return {city: {name: pick_point(points) for name, points in streets.items()} for city, streets in found.items()}


def write(streets, path):
    lines = []
    for city in sorted(streets):
        lines.append("=" + city)
        lines += [f"{name}\t{round(lat * 1e5)}\t{round(lon * 1e5)}" for name, (lat, lon) in sorted(streets[city].items())]
    with open(path, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0, filename="") as out:
        out.write("\n".join(lines).encode())


def read_theme(s3, release, theme, columns, extra=None):
    box = lambda key: pc.field("bbox", key)
    where = (box("xmin") < EAST) & (box("xmax") > WEST) & (box("ymin") < NORTH) & (box("ymax") > SOUTH)
    data = ds.dataset(f"{release}/theme={theme}", filesystem=s3, format="parquet")
    return data.to_table(columns=columns, filter=where if extra is None else where & extra).to_pylist()


def read_stops(path):
    with tempfile.NamedTemporaryFile(suffix=".db") as file:
        file.write(gzip.open(path).read())
        file.flush()
        db = sqlite3.connect(file.name)
        rows = db.execute("select city, lat, lon from stop where city != ''").fetchall()
        db.close()
    return [(city, lat / 1e6, lon / 1e6) for city, lat, lon in rows]


def main(timetable, path):
    options = {"proxy_options": os.environ["HTTPS_PROXY"]} if os.environ.get("HTTPS_PROXY") else {}
    s3 = fs.S3FileSystem(anonymous=True, region="us-west-2", **options)
    release = max(x.path for x in s3.get_file_info(fs.FileSelector(f"{BUCKET}/release")) if x.type == fs.FileType.Directory)
    cities = [
        (name, shapely.from_wkb(x["geometry"]))
        for x in read_theme(s3, release, "divisions/type=division_area", ["names", "geometry"], pc.field("subtype") == "locality")
        # A regional council is not a city: its villages have their own borders.
        if (name := hebrew_name(x["names"])) and not name.startswith("מועצה")
    ]
    roads = read_theme(s3, release, "transportation/type=segment", ["names", "class", "bbox"], pc.field("subtype") == "road")
    segments = [
        (name, (b["ymin"] + b["ymax"]) / 2, (b["xmin"] + b["xmax"]) / 2)
        for x in roads
        if x["class"] in CLASSES and (name := hebrew_name(x["names"])) and (b := x["bbox"])
    ]
    streets = group_streets(segments, cities, read_stops(timetable))
    write(streets, path)
    total = sum(map(len, streets.values()))
    print(f"{release}: {len(segments)} segments, {len(cities)} cities, {total} streets in {len(streets)} cities, {os.path.getsize(path)} bytes")
    if total < 30000:
        sys.exit("too few streets: the source is not complete")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
