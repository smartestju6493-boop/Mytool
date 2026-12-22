"""인터넷 요청 도우미. 표준 라이브러리만 쓴다."""

import collections
import json
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

USER_AGENT = "MusicFinder/1.0 (personal, non-commercial)"


class NetError(Exception):
    """인터넷 요청이 실패했을 때. status는 HTTP 상태 코드(연결 실패면 0)."""

    def __init__(self, message, status=0, body=b""):
        super().__init__(message)
        self.status = status
        self.body = body


class RateLimiter:
    """seconds초 동안 count번까지만 통과시킨다. 넘으면 자리가 날 때까지 기다린다.

    wait(limit)은 limit초 넘게 기다려야 하면 기다리지 않고 False를 돌려준다.
    """

    def __init__(self, count, seconds):
        self.count = count
        self.seconds = seconds
        self._times = collections.deque()
        self._lock = threading.Lock()

    def wait(self, limit=None):
        while True:
            with self._lock:
                now = time.monotonic()
                while self._times and now - self._times[0] >= self.seconds:
                    self._times.popleft()
                if len(self._times) < self.count:
                    self._times.append(now)
                    return True
                pause = self.seconds - (now - self._times[0])
            if limit is not None and pause > limit:
                return False
            time.sleep(pause + 0.01)


def with_query(url, params):
    params = {k: v for k, v in params.items() if v is not None}
    return url + ("&" if "?" in url else "?") + urllib.parse.urlencode(params) if params else url


def fetch(url, timeout=15, headers=None, limit=40 * 1024 * 1024):
    """(본문, 응답 헤더)를 돌려준다. 실패하면 NetError."""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, **(headers or {})})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read(limit + 1)
            if len(body) > limit:
                raise NetError("응답이 너무 커요: %s" % url)
            return body, response.headers
    except urllib.error.HTTPError as error:
        body = b""
        try:
            body = error.read(65536)
        except OSError:
            pass
        raise NetError("HTTP %d: %s" % (error.code, url.split("?")[0]), error.code, body)
    except (urllib.error.URLError, OSError, ValueError) as error:
        reason = getattr(error, "reason", error)
        raise NetError("연결 실패: %s (%s)" % (url.split("?")[0], reason))


def get_json(url, params=None, timeout=15):
    body, _ = fetch(with_query(url, params or {}), timeout=timeout)
    try:
        return json.loads(body.decode("utf-8"))
    except ValueError:
        raise NetError("응답을 읽지 못했어요: %s" % url.split("?")[0])
