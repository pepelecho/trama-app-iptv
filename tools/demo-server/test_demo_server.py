"""Pruebas del servidor de demostración: python -m unittest discover -s tools/demo-server"""
import hashlib
import json
import threading
import unittest
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

import demo_server


class DemoServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = demo_server.make_server(port=0)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.base = f"http://127.0.0.1:{cls.server.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def get(self, path, **headers):
        return urllib.request.urlopen(urllib.request.Request(self.base + path, headers=headers), timeout=10)

    def api(self, action="", extra=""):
        return json.load(self.get(f"/player_api.php?username=demo&password=demo&action={action}{extra}"))

    def test_login_only_with_the_demo_account(self):
        self.assertEqual(1, self.api()["user_info"]["auth"])
        bad = json.load(self.get("/player_api.php?username=x&password=y"))
        self.assertEqual(0, bad["user_info"]["auth"])

    def test_every_item_has_a_category_and_an_image(self):
        for kind, streams, image in (("live", "get_live_streams", "stream_icon"),
                                     ("vod", "get_vod_streams", "stream_icon"),
                                     ("series", "get_series", "cover")):
            categories = {c["category_id"] for c in self.api(f"get_{kind}_categories")}
            items = self.api(streams)
            self.assertTrue(items)
            for item in items:
                self.assertIn(item["category_id"], categories)
                self.assertTrue(item[image].startswith(self.base + "/img/"), item[image])

    def test_category_filter(self):
        first = self.api("get_vod_categories")[0]["category_id"]
        items = self.api("get_vod_streams", f"&category_id={first}")
        self.assertEqual({first}, {i["category_id"] for i in items})

    def test_movie_and_series_details(self):
        movie = self.api("get_vod_streams")[0]
        info = self.api("get_vod_info", f"&vod_id={movie['stream_id']}")
        self.assertTrue(info["info"]["plot"])
        self.assertTrue(info["info"]["backdrop_path"][0].startswith(self.base))
        series = self.api("get_series")[0]
        detail = self.api("get_series_info", f"&series_id={series['series_id']}")
        self.assertTrue(detail["episodes"]["1"][0]["id"])

    def test_guide_covers_every_channel(self):
        xml = ET.parse(self.get("/xmltv.php?username=demo&password=demo")).getroot()
        channels = {s["epg_channel_id"] for s in self.api("get_live_streams")}
        self.assertEqual(channels, {p.get("channel") for p in xml.findall("programme")})

    def test_video_accepts_ranges(self):
        movie = self.api("get_vod_streams")[0]
        response = self.get(f"/movie/demo/demo/{movie['stream_id']}.mp4", Range="bytes=0-99")
        self.assertEqual(206, response.status)
        self.assertEqual(100, len(response.read()))

    def test_featured_lists_match_the_catalog(self):
        feed = json.load(self.get("/tmdb/es_tmdb.json"))
        self.assertTrue(feed["enabled"])
        movies = {m["name"] for m in self.api("get_vod_streams")}
        series = {s["name"] for s in self.api("get_series")}
        self.assertEqual(10, len(feed["movies"]))
        self.assertTrue({m["title"] for m in feed["movies"]} <= movies)
        self.assertTrue({t["name"] for t in feed["tv"]} <= series)
        self.assertEqual(200, self.get("/img" + feed["movies"][0]["poster_path"]).status)

    def test_sports_index_events_and_channels(self):
        index = json.load(self.get("/sports/index.json"))
        hashes = {f["path"]: f["sha256"] for f in index["files"]}
        for path, digest in hashes.items():
            self.assertEqual(digest, hashlib.sha256(self.get(f"/sports/{path}").read()).hexdigest(), path)
        events = json.load(self.get("/sports/countries/ESP.json"))["events"]
        channels = {c["name"] for c in self.api("get_live_streams")}
        teams = {t["name"] for t in json.load(self.get("/sports/catalog/teams.json"))["teams"]}
        self.assertTrue(events)
        for event in events:
            self.assertTrue({c["name"] for c in event["broadcasts"]["ESP"]} <= channels)
            self.assertTrue({p["name"] for p in event["participants"]} <= teams)
        self.assertEqual(200, self.get("/img/crest0.png").status)

    def test_live_addresses_with_and_without_the_live_segment(self):
        for path in ("/live/demo/demo/1000.ts", "/demo/demo/1000.ts", "/demo/demo/1000"):
            request = urllib.request.Request(self.base + path, method="HEAD")
            self.assertEqual(200, urllib.request.urlopen(request, timeout=10).status, path)

    def test_no_files_outside_the_image_folder(self):
        with self.assertRaises(urllib.error.HTTPError) as caught:
            self.get("/img/..%2Fdemo_server.py")
        self.assertEqual(404, caught.exception.code)


if __name__ == "__main__":
    unittest.main()
