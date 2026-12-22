"""서버 쪽 테스트. 인터넷 없이 돈다:  python -m unittest discover tests"""

import json
import os
import struct
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from unittest import mock

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)

from app import assets, catalog, net, text, youtube  # noqa: E402
from app.server import App, make_servers  # noqa: E402
from app.store import FEATURE_BYTES, Store  # noqa: E402


class TextTest(unittest.TestCase):
    def test_video_titles(self):
        def first(title, channel=""):
            return text.video_queries(title, channel)[0]

        self.assertEqual(first("[MV] IU(아이유) _ Through the Night(밤편지)", "1theK"), "IU 아이유 Through the Night 밤편지")
        self.assertEqual(first("NewJeans (뉴진스) 'Ditto' Official MV (side A)", "HYBE LABELS"), "NewJeans 뉴진스 Ditto")
        self.assertEqual(first("Square (2017)", "Yerin Baek - Topic"), "Yerin Baek Square 2017")
        self.assertEqual(first("Don't Look Back In Anger", "Oasis"), "Oasis Don't Look Back In Anger")
        self.assertEqual(first("wave to earth - seasons (Official Lyric Video)", "wave to earth"), "wave to earth seasons")

    def test_same_song(self):
        self.assertEqual(text.song_id("Creep - 2011 Remaster", "Radiohead"), text.song_id("Creep", "Radiohead"))
        self.assertNotEqual(text.song_id("Creep", "Radiohead"), text.song_id("Creep", "TLC"))

    def test_derived(self):
        self.assertTrue(text.is_derived("Creep (Karaoke Version)"))
        self.assertTrue(text.is_derived("밤편지", "", "오르골로 듣는 가요"))
        self.assertFalse(text.is_derived("Discovery"))
        self.assertFalse(text.is_derived("Undercover Agent"))


class YouTubeTest(unittest.TestCase):
    def test_video_id(self):
        for link in ("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RD", "youtu.be/dQw4w9WgXcQ?si=x",
                     "https://music.youtube.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/shorts/dQw4w9WgXcQ"):
            self.assertEqual(youtube.video_id(link), "dQw4w9WgXcQ")
        for link in ("https://youtube.com.evil.com/watch?v=dQw4w9WgXcQ", "아이유 밤편지", "https://example.com/?v=dQw4w9WgXcQ"):
            self.assertIsNone(youtube.video_id(link))

    def test_picks_original_over_cover(self):
        found = {"items": [
            {"id": {"videoId": "cover000001"}, "snippet": {"title": "Seasons (Cover)", "channelTitle": "Someone"}},
            {"id": {"videoId": "topic000001"}, "snippet": {"title": "Seasons", "channelTitle": "wave to earth - Topic"}},
        ]}
        lengths = {"items": [{"id": "cover000001", "contentDetails": {"duration": "PT4M16S"}},
                             {"id": "topic000001", "contentDetails": {"duration": "PT4M16S"}}]}
        with mock.patch.object(net, "get_json", side_effect=[found, lengths]):
            self.assertEqual(youtube.find_video("key", "seasons", "wave to earth", 256)["id"], "topic000001")

    def test_quota_message(self):
        body = json.dumps({"error": {"message": "x", "errors": [{"reason": "quotaExceeded"}]}}).encode()
        with mock.patch.object(net, "get_json", side_effect=net.NetError("HTTP 403", 403, body)):
            with self.assertRaises(youtube.YouTubeError) as caught:
                youtube.find_video("key", "a", "b")
        self.assertEqual(caught.exception.code, "quota")


def deezer_track(number, artist="가수", title=None, **extra):
    return dict({"id": number, "type": "track", "title": title or "곡 %d" % number, "duration": 200, "rank": 1,
                 "preview": "https://cdnt-preview.dzcdn.net/%d.mp3?hdnea=exp=9999999999~x" % number,
                 "artist": {"id": number % 7, "name": artist}, "album": {"title": "앨범", "cover_medium": ""}}, **extra)


class CatalogTest(unittest.TestCase):
    def test_gather_mixes_and_filters(self):
        def answer(url, params=None, timeout=15):
            if "/radio" in url:
                return {"data": [deezer_track(i, "가수 %d" % (i % 5)) for i in range(1, 31)]
                        + [deezer_track(90, title="곡 1 (Karaoke Version)"), deezer_track(91, preview="")]}
            if "/search/playlist" in url:
                return {"data": [{"id": 5, "title": "목록", "nb_tracks": 40}, {"id": 6, "title": "너무 작음", "nb_tracks": 3}]}
            if "/playlist/5/" in url:
                return {"data": [deezer_track(i, "다른 가수 %d" % i) for i in range(50, 70)]}
            raise net.NetError("모르는 주소")

        with mock.patch.object(net, "get_json", side_effect=answer):
            result = catalog.gather(artist_ids=["7"], queries=["인디"], limit=40, seed=1)
        keys = [t["key"] for t in result["tracks"]]
        self.assertEqual(len(keys), len(set(keys)))
        self.assertEqual(len(keys), 40)
        self.assertNotIn("dz:90", keys)
        self.assertNotIn("dz:91", keys)
        self.assertTrue(any(t["from"] == "list" for t in result["tracks"][:4]))
        self.assertEqual(result["expanded"], ["7"])

    def test_one_failure_does_not_stop_the_rest(self):
        def answer(url, params=None, timeout=15):
            if "/artist/1/" in url:
                raise net.NetError("HTTP 500", 500)
            return {"data": [deezer_track(3)]}

        with mock.patch.object(net, "get_json", side_effect=answer):
            self.assertEqual(len(catalog.gather(artist_ids=["1", "2"], seed=1)["tracks"]), 1)

    def test_offline_is_an_error_not_an_empty_result(self):
        with mock.patch.object(net, "get_json", side_effect=net.NetError("연결 실패")):
            with self.assertRaises(net.NetError):
                catalog.find_tracks("아이유 밤편지")
            with self.assertRaises(net.NetError):
                catalog.gather(queries=["인디"], seed=1)

    def test_similar_symbols_are_not_the_same_artist(self):
        with mock.patch.object(net, "get_json", return_value={"data": [{"id": 9, "name": "i///u", "nb_fan": 3}]}):
            self.assertIsNone(catalog.find_artist_id("IU"))

    def test_expired_preview_is_renewed(self):
        catalog.previews.put("dz:555", "https://cdnt-preview.dzcdn.net/old.mp3?hdnea=exp=1000~x")
        with mock.patch.object(net, "get_json", return_value=deezer_track(555)):
            self.assertIn("/555.mp3", catalog.preview_url("dz:555"))

    def test_audio_only_from_known_hosts(self):
        catalog.previews.put("dz:556", "https://evil.example/a.mp3")
        with mock.patch.object(net, "fetch", side_effect=AssertionError("불러오면 안 된다")):
            self.assertEqual(catalog.preview_audio("dz:556"), (None, None))

    def test_recent_previews_are_reused(self):
        catalog.previews.put("dz:557", "https://cdnt-preview.dzcdn.net/557.mp3?hdnea=exp=9999999999~x")
        with mock.patch.object(net, "fetch", return_value=(b"abc", {})) as fetch:
            self.assertEqual(catalog.preview_audio("dz:557"), (b"abc", "audio/mpeg"))
            catalog.preview_audio("dz:557")
        self.assertEqual(fetch.call_count, 1)


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.app = App(ROOT, self.folder.name, assets.Assets(ROOT, []))
        self.servers = make_servers(self.app, 18765)
        for server in self.servers:
            threading.Thread(target=server.serve_forever, daemon=True).start()

    def tearDown(self):
        for server in self.servers:
            server.shutdown()
            server.server_close()
        self.app.store.close()
        self.folder.cleanup()

    def call(self, path, body=None, token=True, host=None):
        request = urllib.request.Request("http://127.0.0.1:%d%s" % (self.app.port, path), data=body)
        if token:
            request.add_header("X-App-Token", self.app.token)
        if host:
            request.add_header("Host", host)
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as error:
            return error.code, error.read()

    def test_needs_token_and_localhost(self):
        self.assertEqual(self.call("/api/boot")[0], 200)
        self.assertEqual(self.call("/api/boot", token=False)[0], 403)
        self.assertEqual(self.call("/api/boot", host="evil.example")[0], 403)
        self.assertIn(self.app.token.encode(), self.call("/")[1])

    def test_no_files_outside_web(self):
        for path in ("/../music_finder.py", "/%2e%2e/app/server.py", "/models/../app/server.py", "/data/../../README.md"):
            self.assertEqual(self.call(path)[0], 404, path)

    def test_features_round_trip(self):
        track = json.dumps({"key": "dz:1", "title": "제목", "artist": "가수"}, ensure_ascii=False).encode()
        record = bytes(range(256)) * 7
        record = record[:FEATURE_BYTES].ljust(FEATURE_BYTES, b"\0")
        self.assertEqual(self.call("/api/features", struct.pack("<I", len(track)) + track + record)[0], 200)
        status, blob = self.call("/api/library")
        size = struct.unpack_from("<I", blob)[0]
        self.assertEqual(json.loads(blob[4:4 + size])[0]["title"], "제목")
        self.assertEqual(size % 4, 0)
        self.assertEqual(blob[4 + size:], record)
        self.assertEqual(self.call("/api/features", struct.pack("<I", len(track)) + track + record[:-1])[0], 400)

    def test_preview_ranges(self):
        with mock.patch.object(catalog, "preview_audio", return_value=(b"0123456789", "audio/mpeg")):
            request = urllib.request.Request("http://127.0.0.1:%d/api/preview/dz:1?t=%s" % (self.app.port, self.app.token),
                                             headers={"Range": "bytes=4-"})
            with urllib.request.urlopen(request, timeout=5) as response:
                self.assertEqual((response.status, response.read()), (206, b"456789"))
                self.assertEqual(response.headers["Content-Range"], "bytes 4-9/10")
            self.assertEqual(self.call("/api/preview/dz:1")[1], b"0123456789")
            self.assertEqual(self.call("/api/preview/../boot")[0], 400)

    def test_video_without_key_gives_search_link(self):
        body = json.dumps({"key": "dz:1", "title": "밤편지", "artist": "아이유"}).encode()
        answer = json.loads(self.call("/api/video", body)[1])
        self.assertEqual(answer["code"], "no_key")
        self.assertIn("youtube.com/results?search_query=", answer["search"])

    def test_styles_are_kept(self):
        style = {"id": "s-abcd", "name": "새벽", "seeds": []}
        self.assertEqual(self.call("/api/style", json.dumps(style).encode())[0], 200)
        self.assertEqual(json.loads(self.call("/api/boot")[1])["styles"], [style])
        self.call("/api/style/delete", json.dumps({"id": "s-abcd"}).encode())
        self.assertEqual(json.loads(self.call("/api/boot")[1])["styles"], [])


class StoreTest(unittest.TestCase):
    def test_old_videos_are_forgotten(self):
        store = Store(":memory:")
        store.save_video("dz:1", {"id": "a"})
        self.assertEqual(store.video("dz:1"), {"id": "a"})
        store._write("UPDATE videos SET fetched=0")
        self.assertIsNone(store.video("dz:1"))
        store.close()


class AssetsTest(unittest.TestCase):
    def test_wrong_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            good = {"path": "models/a.onnx", "size": 3, "sha256": "0" * 64, "label": "모델", "urls": ["https://x/a", "https://y/a"]}
            box = assets.Assets(folder, [good])

            def save(url, part, size, before, timeout):
                with open(part, "wb") as file:
                    file.write(b"abc")

            with mock.patch.object(box, "_download", side_effect=save):
                box._run()
            self.assertEqual(box.status()["state"], "failed")
            self.assertEqual(os.listdir(os.path.join(folder, "models")), [])


    def test_optional_file_may_fail(self):
        with tempfile.TemporaryDirectory() as folder:
            extra = {"path": "models/v.onnx", "size": 3, "sha256": "0" * 64, "label": "모델", "optional": True, "urls": ["https://x/v"]}
            box = assets.Assets(folder, [extra])
            with mock.patch.object(box, "_download", side_effect=net.NetError("연결 실패")):
                box._run()
            self.assertEqual(box.status()["state"], "ready")
            self.assertFalse(box.has("v.onnx"))


if __name__ == "__main__":
    unittest.main()
