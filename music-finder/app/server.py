"""브라우저 화면과 이어지는 로컬 서버. 내 PC(localhost)에서만 접속된다."""

import json
import os
import re
import secrets
import socket
import struct
import sys
import threading
import traceback
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from . import VERSION, catalog, net, youtube
from .assets import Assets
from .store import FEATURE_BYTES, Store

TYPES = {
    ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".mjs": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8", ".json": "application/json; charset=utf-8", ".svg": "image/svg+xml",
    ".png": "image/png", ".ico": "image/x-icon", ".woff2": "font/woff2", ".wasm": "application/wasm",
    ".onnx": "application/octet-stream", ".bin": "application/octet-stream", ".txt": "text/plain; charset=utf-8",
}

CSP = "; ".join([
    "default-src 'self'",
    "script-src 'self' 'wasm-unsafe-eval' https://www.youtube.com",
    "frame-src https://www.youtube.com https://www.youtube-nocookie.com",
    "img-src 'self' data: https:",
    "media-src 'self' blob:",
    "style-src 'self' 'unsafe-inline'",
    "connect-src 'self'",
    "worker-src 'self' blob:",
    "base-uri 'none'",
    "form-action 'none'",
    "frame-ancestors 'none'",
])


class Problem(Exception):
    """화면에 그대로 보여줄 오류."""

    def __init__(self, status, message, code="error"):
        super().__init__(message)
        self.status = status
        self.code = code


class App:
    def __init__(self, root, data, assets=None):
        self.root = root
        self.web = os.path.join(root, "web")
        self.token = secrets.token_urlsafe(24)
        self.store = Store(os.path.join(data, "music.db"))
        self.assets = assets or Assets(root)
        self.port = 0
        self._video_locks = {}
        self._lock = threading.Lock()

    # ── 화면이 부르는 기능들 ──
    def boot(self):
        return {
            "version": VERSION,
            "styles": self.store.styles(),
            "videos": self.store.videos(),
            "analyzed": self.store.count(),
            "youtube": bool(self.store.setting("youtubeKey")),
            "assets": self.assets.status(),
        }

    def find(self, query):
        query = (query or "").strip()[:300]
        if not query:
            raise Problem(400, "곡 제목이나 유튜브 링크를 넣어 주세요.")
        vid = youtube.video_id(query)
        if vid:
            info = youtube.video_info(vid)
            return {"video": info, "tracks": catalog.find_from_video(info["title"], info["channel"])}
        if re.match(r"^https?://", query, re.I):
            raise Problem(400, "유튜브 링크만 읽을 수 있어요. 다른 링크라면 곡 제목을 넣어 주세요.")
        return {"video": None, "tracks": catalog.find_tracks(query)}

    def gather(self, body):
        def texts(name, limit):
            values = body.get(name) or []
            if not isinstance(values, list):
                raise Problem(400, "잘못된 요청이에요.")
            return [str(v)[:120] for v in values[:limit] if str(v).strip()]

        limit = max(10, min(int(body.get("limit") or 200), 400))
        return catalog.gather(artist_ids=[v for v in texts("artistIds", 8) if v.isdigit()],
                              artist_names=texts("artistNames", 6), queries=texts("queries", 10),
                              own=[v for v in texts("own", 8) if v.isdigit()],
                              apple_ids=[v for v in texts("appleIds", 3) if v.isdigit()], limit=limit)

    def video(self, body):
        key = str(body.get("key") or "")
        title = str(body.get("title") or "")[:200]
        artist = str(body.get("artist") or "")[:200]
        if not key or not title:
            raise Problem(400, "곡 정보가 없어요.")
        link = youtube.search_link(title, artist)
        with self._lock:
            lock = self._video_locks.setdefault(key, threading.Lock())
        with lock:  # 같은 곡을 동시에 두 번 검색해 횟수를 낭비하지 않게
            if body.get("again"):
                self.store.forget_video(key)
            known = self.store.video(key)
            if known is not None:
                return {"video": known.get("id") and known, "search": link}
            api_key = self.store.setting("youtubeKey")
            if not api_key:
                return {"video": None, "search": link, "code": "no_key"}
            found = youtube.find_video(api_key, title, artist, int(body.get("duration") or 0))
            self.store.save_video(key, found or {"id": None})
            return {"video": found, "search": link}

    def settings(self, body):
        if "youtubeKey" in body:
            key = str(body["youtubeKey"] or "").strip()
            if key:
                youtube.check_key(key)
            self.store.set_setting("youtubeKey", key)
        return {"youtube": bool(self.store.setting("youtubeKey"))}

    def save_style(self, body):
        style_id = str(body.get("id") or "")
        if not re.match(r"^[\w-]{4,40}$", style_id):
            raise Problem(400, "잘못된 요청이에요.")
        self.store.save_style(body)
        return {"ok": True}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "MusicFinder/" + VERSION
    sys_version = ""
    app = None  # make_servers에서 넣는다

    def log_message(self, *args):
        pass

    # ── 보내기 ──
    def _send(self, status, body, kind, cache="no-store", extra=None):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "strict-origin-when-cross-origin")  # 유튜브 플레이어가 요구한다
        for name, value in (extra or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, data, status=200):
        self._send(status, json.dumps(data, ensure_ascii=False).encode("utf-8"), "application/json; charset=utf-8")

    def _fail(self, status, message, code="error"):
        self._json({"error": message, "code": code}, status)

    # ── 확인 ──
    def _host_ok(self):
        """다른 사이트가 주소를 속여 접속하는 것(DNS 리바인딩)을 막는다."""
        return (self.headers.get("Host") or "").lower() in {
            "%s:%d" % (h, self.app.port) for h in ("localhost", "127.0.0.1", "[::1]")}

    def _token_ok(self, query):
        given = self.headers.get("X-App-Token") or query.get("t", [""])[0]
        return secrets.compare_digest(given.encode("utf-8"), self.app.token.encode("utf-8"))

    def _body(self, limit=4 * 1024 * 1024):
        length = int(self.headers.get("Content-Length") or 0)
        if length > limit:
            self.close_connection = True
            raise Problem(413, "보낸 내용이 너무 커요.")
        return self.rfile.read(length)

    def _json_body(self):
        try:
            data = json.loads(self._body().decode("utf-8") or "{}")
        except ValueError:
            raise Problem(400, "잘못된 요청이에요.")
        if not isinstance(data, dict):
            raise Problem(400, "잘못된 요청이에요.")
        return data

    # ── 요청 처리 ──
    def do_GET(self):
        self._handle()

    do_HEAD = do_GET
    do_POST = do_GET

    def _handle(self):
        try:
            if not self._host_ok():
                self.close_connection = True
                return self._fail(403, "허용되지 않은 접속이에요.")
            parts = urllib.parse.urlsplit(self.path)
            path = urllib.parse.unquote(parts.path)
            query = urllib.parse.parse_qs(parts.query)
            if path == "/api/ping":
                return self._json({"app": "music-finder", "version": VERSION})
            if path.startswith("/api/"):
                if not self._token_ok(query):
                    self.close_connection = True
                    return self._fail(403, "페이지를 새로 고쳐 주세요.", "token")
                return self._api(self.command, path[5:], query)
            if self.command == "POST":
                self.close_connection = True
                return self._fail(405, "지원하지 않는 요청이에요.")
            return self._static(path)
        except Problem as error:
            self._fail(error.status, str(error), error.code)
        except youtube.YouTubeError as error:
            self._fail(502, str(error), error.code)
        except net.NetError as error:
            self._fail(502, "음악 정보를 가져오지 못했어요. 인터넷 연결을 확인하고 다시 해 주세요. (%s)" % error, "network")
        except (ConnectionError, socket.timeout):
            self.close_connection = True
        except Exception:  # 한 요청이 잘못돼도 프로그램은 계속 돌아야 한다
            traceback.print_exc(file=sys.stderr)
            try:
                self._fail(500, "프로그램 안에서 문제가 생겼어요. 검은 창에 적힌 내용을 알려 주세요.")
            except OSError:
                self.close_connection = True

    def _api(self, method, name, query):
        app = self.app
        if method == "POST":
            if name == "features":
                return self._save_features(self._body())
            body = self._json_body()
            if name == "gather":
                return self._json(app.gather(body))
            if name == "video":
                return self._json(app.video(body))
            if name == "style":
                return self._json(app.save_style(body))
            if name == "style/delete":
                app.store.delete_style(str(body.get("id") or ""))
                return self._json({"ok": True})
            if name == "settings":
                return self._json(app.settings(body))
            if name == "assets":
                app.assets.start()
                return self._json(app.assets.status())
        else:
            if name == "boot":
                return self._json(app.boot())
            if name == "assets":
                return self._json(app.assets.status())
            if name == "library":
                return self._send(200, app.store.library(), "application/octet-stream")
            if name == "find":
                return self._json(app.find(query.get("q", [""])[0]))
            if name.startswith("preview/"):
                return self._preview(name[8:])
        raise Problem(404, "없는 기능이에요.")

    def _preview(self, key):
        if not re.match(r"^(?:dz|it):\d{1,20}$", key):
            raise Problem(400, "잘못된 곡 번호예요.")
        audio, kind = catalog.preview_audio(key)
        if not audio:
            raise Problem(404, "이 곡은 미리듣기가 없어요.", "no_preview")
        extra = {"Accept-Ranges": "bytes"}
        # 재생 위치를 옮기면 브라우저가 필요한 부분만 달라고 한다
        wanted = re.match(r"^bytes=(\d+)-(\d*)$", self.headers.get("Range") or "")
        status = 200
        if wanted and int(wanted.group(1)) < len(audio):
            start = int(wanted.group(1))
            end = min(int(wanted.group(2) or len(audio) - 1), len(audio) - 1)
            extra["Content-Range"] = "bytes %d-%d/%d" % (start, end, len(audio))
            audio, status = audio[start:end + 1], 206
        # 소리는 저장하지 않는다. 방금 분석한 곡을 바로 틀 때만 브라우저가 잠깐 다시 쓴다
        self._send(status, audio, kind, cache="private, max-age=1200", extra=extra)

    def _save_features(self, body):
        """[곡 정보 JSON 길이 4바이트][JSON][분석 기록]"""
        if len(body) < 4:
            raise Problem(400, "잘못된 요청이에요.")
        size = struct.unpack_from("<I", body)[0]
        if 4 + size + FEATURE_BYTES != len(body):
            raise Problem(400, "분석 결과 크기가 맞지 않아요.")
        track = json.loads(body[4:4 + size].decode("utf-8"))
        if not re.match(r"^(?:dz|it):\d{1,20}$", str(track.get("key"))):
            raise Problem(400, "잘못된 곡 번호예요.")
        self.app.store.save_track(track, body[4 + size:])
        return self._json({"ok": True})

    def _static(self, path):
        if path in ("/", "/index.html"):
            with open(os.path.join(self.app.web, "index.html"), encoding="utf-8") as file:
                page = file.read().replace("__APP_TOKEN__", self.app.token)
            return self._send(200, page.encode("utf-8"), TYPES[".html"], extra={"Content-Security-Policy": CSP})
        base, relative = (self.app.root, path[1:]) if path.startswith("/models/") else (self.app.web, path[1:])
        kind = TYPES.get(os.path.splitext(relative)[1].lower())
        full = os.path.realpath(os.path.join(base, relative))
        allowed = os.path.realpath(os.path.join(base, "models") if base == self.app.root else base)
        if not kind or not full.startswith(allowed + os.sep) or not os.path.isfile(full):
            raise Problem(404, "없는 파일이에요.")
        info = os.stat(full)
        tag = '"%x-%x"' % (int(info.st_mtime), info.st_size)
        if self.headers.get("If-None-Match") == tag:
            self.send_response(304)
            self.send_header("ETag", tag)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return None
        with open(full, "rb") as file:
            return self._send(200, file.read(), kind, cache="no-cache", extra={"ETag": tag})


class _Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 64
    # Windows에서는 이 값이 켜져 있으면 두 프로그램이 같은 포트를 동시에 쓸 수 있어서 끈다
    allow_reuse_address = os.name != "nt"


class _Server6(_Server):
    address_family = socket.AF_INET6


def make_servers(app, port, tries=20):
    """localhost가 IPv4로도 IPv6로도 열리게 두 곳에서 기다린다."""
    handler = type("BoundHandler", (Handler,), {"app": app})
    last = None
    for number in range(port, port + tries):
        try:
            main = _Server(("127.0.0.1", number), handler)
        except OSError as error:
            last = error
            continue
        app.port = main.server_address[1]
        servers = [main]
        try:
            servers.append(_Server6(("::1", app.port), handler))
        except OSError:
            pass  # IPv6를 끈 PC
        return servers
    raise last or OSError("쓸 수 있는 포트가 없어요")
