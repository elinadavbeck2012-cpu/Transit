"""Tests for the timetable builder. The feed below is invented and is used only here
and, as mini.db, in the app's unit tests. It never reaches an APK."""
import gzip
import json
import os
import sqlite3
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import build_db as b

RESOURCES = os.path.join(os.path.dirname(__file__), "../../app/src/test/resources")

FEED = {
    "agency": "agency_id,agency_name\n1,בדיקה\n2,רכבת ישראל\n",
    "calendar": "service_id,sunday,monday,tuesday,wednesday,thursday,friday,saturday,start_date,end_date\n"
                "1,1,1,1,1,1,0,0,20270101,20270131\n2,0,0,0,0,0,0,1,20270101,20270131\n",
    "routes": "route_id,agency_id,route_short_name,route_long_name,route_desc,route_type,route_color\n"
              "10,1,5,אלף-דוגמה<->בית-דוגמה-1#,20005-1-#,3,\n"
              "11,1,5,בית-דוגמה<->אלף-דוגמה-2#,20005-2-#,3,\n"
              "12,1,5א,אלף-דוגמה<->רחוק-אחרת-1#,20006-1-#,3,\n"
              "13,1,5,רחוק-אחרת<->רחוק ב-אחרת-1#,30005-1-#,3,\n"
              "20,2,,תחנת צפון-דוגמה<->תחנת דרום-אחרת,,2,\n",
    "stops": "stop_id,stop_code,stop_name,stop_desc,stop_lat,stop_lon,location_type,parent_station,zone_id\n"
             "100,5001,אלף,רחוב: ראשי 1 עיר: דוגמה רציף:  קומה: ,32.0,34.8,0,,\n"
             "101,5002,בי''ס אמצע,רחוב: ראשי 9 עיר: דוגמה רציף:  קומה: ,32.004,34.8,0,,\n"
             "102,5003,בית,רחוב:   עיר: דוגמה רציף: 3  קומה: ,32.008,34.8,0,200,\n"
             "103,5004,רחוק,רחוב:   עיר: אחרת רציף:  קומה: ,32.5,35.0,0,,\n"
             "104,5005,נטושה,רחוב:   עיר: דוגמה רציף:  קומה: ,32.0,34.801,0,,\n"
             "105,5006,תחנת צפון,רחוב:   עיר: דוגמה רציף:  קומה: ,32.01,34.8,0,,\n"
             "106,5007,תחנת דרום,רחוב:   עיר: אחרת רציף:  קומה: ,31.5,34.7,0,,\n"
             "200,5100,מסוף בית,רחוב:   עיר: דוגמה רציף:  קומה: ,32.0081,34.8,1,,\n",
    "trips": "route_id,service_id,trip_id,trip_headsign,direction_id,shape_id,wheelchair_accessible\n"
             "10,1,a1,דוגמה_בית,0,7,1\n10,1,a2,דוגמה_בית,0,7,2\n11,1,b1,דוגמה_אלף,1,8,1\n"
             "12,2,c1,אחרת,0,9,1\n13,1,d1,אחרת,0,,1\n20,1,r1,101,,,\n",
    "stop_times": "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type,shape_dist_traveled\n"
                  "a1,08:00:00,08:00:00,100,1,0,1,0\na1,08:04:00,08:04:00,101,2,0,0,1\na1,08:09:30,08:09:30,102,3,1,0,2\n"
                  "a2,25:10:00,25:10:00,100,1,0,1,0\na2,25:14:00,25:14:00,101,2,0,0,1\na2,25:19:30,25:19:30,102,3,1,0,2\n"
                  "b1,09:00:00,09:00:00,102,1,0,1,0\nb1,09:05:00,09:05:00,101,2,0,0,1\nb1,09:10:00,09:10:00,100,3,1,0,2\n"
                  "c1,21:00:00,21:00:00,100,1,0,1,0\nc1,22:00:00,22:00:00,103,2,1,0,2\n"
                  "d1,10:00:00,10:00:00,103,1,0,1,0\nd1,10:30:00,10:30:00,106,2,1,0,2\n"
                  "r1,07:00:00,07:00:00,105,1,0,1,0\nr1,08:00:00,08:01:00,106,2,1,0,2\n",
    "shapes": "shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\n"
              "7,32.0,34.8,1\n7,32.004,34.80001,2\n7,32.008,34.8,3\n8,32.008,34.8,1\n8,32.004,34.805,2\n8,32.0,34.8,3\n"
              "9,32.0,34.8,1\n9,32.5,35.0,2\n",
}


def write_feed(path):
    with zipfile.ZipFile(path, "w") as z:
        for name, text in FEED.items():
            z.writestr(name + ".txt", "\ufeff" + text.replace("\n", "\r\n"))


class Units(unittest.TestCase):
    def test_varint_bytes(self):
        out = bytearray()
        for n in (0, -1, 1, 300, -70000):
            b.varint(out, n)
        self.assertEqual(out.hex(), "000102d804dfc508")

    def test_normalize_vectors(self):
        with open(os.path.join(RESOURCES, "normalize.json"), encoding="utf-8") as f:
            for source, expected in json.load(f):
                self.assertEqual(b.normalize(source), expected)

    def test_route_names(self):
        self.assertEqual(b.parse_route("א-עיר<->ב-עיר-1#", "10451-1-#"), ("א-עיר", "ב-עיר", 10451, "1"))
        self.assertEqual(b.parse_route("א-עיר<->ב-עיר-20", "16385-2-0"), ("א-עיר", "ב-עיר", 16385, "2"))
        self.assertEqual(b.parse_route("א-עיר<->ב-עיר", ""), ("א-עיר", "ב-עיר", None, ""))

    def test_simplify_keeps_corners(self):
        straight = [(34.8, 32.0), (34.8, 32.01), (34.8, 32.02)]
        corner = [(34.8, 32.0), (34.81, 32.01), (34.8, 32.02)]
        self.assertEqual(len(b.simplify(straight)), 2)
        self.assertEqual(b.simplify(corner), corner)


class Build(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory()
        feed = os.path.join(cls.dir.name, "feed.zip")
        write_feed(feed)
        b.main(feed, cls.dir.name, check=False)
        cls.path = os.path.join(cls.dir.name, "mini.db")
        with gzip.open(os.path.join(cls.dir.name, "transit.db.z")) as z, open(cls.path, "wb") as out:
            out.write(z.read())
        cls.db = sqlite3.connect(cls.path)

    @classmethod
    def tearDownClass(cls):
        cls.db.close()
        cls.dir.cleanup()

    def rows(self, sql):
        return self.db.execute(sql).fetchall()

    def test_same_times_share_a_pattern(self):
        self.assertEqual(self.rows("select start, service, wheelchair from trip t join pattern p on p.id=t.pattern where route=10 order by 1"),
                         [(28800, 1, 1), (90600, 1, 2)])
        self.assertEqual(self.rows("select count(*) from pattern where route=10"), [(1,)])

    def test_station_replaces_platforms(self):
        self.assertEqual(self.rows("select kind, parent from stop where id in (102, 200) order by id"), [(3, 200), (3, None)])

    def test_unserved_stop_is_marked(self):
        self.assertEqual(self.rows("select kind from stop where id=104"), [(-1,)])

    def test_rail(self):
        self.assertEqual(self.rows("select kind from stop where id=105"), [(2,)])
        self.assertEqual(self.rows("select num, line from route where id=20"), [("", None)])
        self.assertEqual(self.rows("select shape from pattern where route=20"), [(None,)])

    def test_service_days(self):
        self.assertEqual(self.rows("select days from service order by id"), [(0b0011111,), (0b1000000,)])

    def test_refuses_incomplete_feed(self):
        with tempfile.TemporaryDirectory() as out, self.assertRaises(SystemExit):
            b.main(os.path.join(self.dir.name, "feed.zip"), out)
        self.assertFalse(os.path.exists(os.path.join(out, "manifest.json")))


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--write":
        # Recreates app/src/test/resources/mini.db
        with tempfile.TemporaryDirectory() as tmp:
            write_feed(tmp + "/feed.zip")
            b.main(tmp + "/feed.zip", tmp, check=False)
            with gzip.open(tmp + "/transit.db.z") as z, open(sys.argv[2], "wb") as out:
                out.write(z.read())
    else:
        unittest.main()
