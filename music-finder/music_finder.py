"""비슷한 음악 찾기 — 시작점.

python music_finder.py [--port 8765] [--no-browser] [--data 폴더]
"""

import argparse
import json
import os
import sys
import threading
import time
import urllib.request
import webbrowser

if sys.version_info < (3, 8):
    sys.exit("Python 3.8 이상이 필요해요. 지금은 %s예요." % sys.version.split()[0])

ROOT = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ROOT)

from app import VERSION  # noqa: E402
from app.server import App, make_servers  # noqa: E402


def already_running(port):
    """같은 프로그램이 이미 켜져 있는지."""
    try:
        with urllib.request.urlopen("http://127.0.0.1:%d/api/ping" % port, timeout=1.5) as response:
            return json.loads(response.read().decode("utf-8")).get("app") == "music-finder"
    except (OSError, ValueError):
        return False


def main():
    parser = argparse.ArgumentParser(description="비슷한 음악 찾기")
    parser.add_argument("--port", type=int, default=8765, help="쓸 포트 (기본 8765)")
    parser.add_argument("--no-browser", action="store_true", help="브라우저를 자동으로 열지 않기")
    parser.add_argument("--data", default=os.path.join(ROOT, "data"), help="내 취향을 저장할 폴더")
    args = parser.parse_args()

    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")

    if already_running(args.port):
        print("  이미 켜져 있어요. 브라우저로 열게요.")
        if not args.no_browser:
            webbrowser.open("http://localhost:%d/" % args.port)
        return

    app = App(ROOT, args.data)
    servers = make_servers(app, args.port)
    address = "http://localhost:%d/" % app.port
    for server in servers:
        threading.Thread(target=server.serve_forever, daemon=True).start()
    app.assets.start()

    print()
    print("  비슷한 음악 찾기 v%s" % VERSION)
    print("  주소: %s" % address)
    print()
    print("  음악을 듣는 동안 이 창은 열어 두세요. 끝내려면 창을 닫거나 Ctrl+C를 누르세요.")
    print()
    if not args.no_browser:
        webbrowser.open(address)

    told = None
    try:
        while True:
            status = app.assets.status()
            if status["state"] == "downloading":
                percent = 100 * status["done"] // max(1, status["total"])
                print("\r  처음 한 번만: AI 모델 내려받는 중 %3d%%" % percent, end="", flush=True)
                told = "downloading"
            elif status["state"] != told:
                if told == "downloading":
                    print()
                if status["state"] == "ready":
                    print("  준비 끝!")
                elif status["state"] == "failed":
                    print("  " + status["error"])
                told = status["state"]
            time.sleep(0.5)
    except KeyboardInterrupt:
        print("\n  종료했어요.")
    finally:
        for server in servers:
            server.shutdown()
        app.store.close()


if __name__ == "__main__":
    main()
