"""유튜브 연결.

- 링크 → 영상 제목: 공식 oEmbed 주소 (열쇠 필요 없음)
- 곡 → 영상: 공식 YouTube Data API v3 (내 API 키 필요, 무료, 하루 검색 100번)
영상이나 소리를 내려받지 않는다.
"""

import json
import re
import urllib.parse

from . import net, text

API = "https://www.googleapis.com/youtube/v3"
_ID = re.compile(r"^[\w-]{11}$")


class YouTubeError(Exception):
    """화면에 그대로 보여줄 수 있는 유튜브 오류. code: no_key, bad_key, quota, network, other"""

    def __init__(self, code, message):
        super().__init__(message)
        self.code = code


def video_id(link):
    """유튜브 주소에서 영상 번호를 꺼낸다. 유튜브 주소가 아니면 None."""
    link = (link or "").strip()
    if not re.match(r"^https?://", link, re.I):
        if not re.match(r"^(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be)/", link, re.I):
            return None
        link = "https://" + link
    parts = urllib.parse.urlsplit(link)
    host = (parts.hostname or "").lower()
    found = None
    if host == "youtu.be":
        found = parts.path.strip("/").split("/")[0]
    elif host in ("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "www.youtube-nocookie.com"):
        found = urllib.parse.parse_qs(parts.query).get("v", [None])[0]
        if not found:
            path = re.match(r"^/(?:shorts|embed|live|v)/([\w-]{11})", parts.path)
            found = path.group(1) if path else None
    return found if found and _ID.match(found) else None


def video_info(vid):
    """영상 제목과 채널 이름."""
    url = net.with_query("https://www.youtube.com/oembed",
                         {"url": "https://www.youtube.com/watch?v=" + vid, "format": "json"})
    try:
        data = json.loads(net.fetch(url)[0].decode("utf-8"))
    except net.NetError as error:
        if error.status in (400, 401, 403, 404):
            raise YouTubeError("other", "이 영상은 비공개이거나 외부 사용을 막아 둬서 제목을 읽지 못했어요.")
        raise YouTubeError("network", "유튜브에 연결하지 못했어요. 인터넷 연결을 확인해 주세요.")
    return {"id": vid, "title": data.get("title") or "", "channel": data.get("author_name") or ""}


def search_link(title, artist):
    return "https://www.youtube.com/results?" + urllib.parse.urlencode({"search_query": "%s %s" % (artist, title)})


def _api(path, key, **params):
    try:
        return net.get_json(API + path, dict(params, key=key))
    except net.NetError as error:
        reason = ""
        message = ""
        try:
            detail = json.loads(error.body.decode("utf-8"))["error"]
            message = detail.get("message", "")
            reason = (detail.get("errors") or [{}])[0].get("reason", "")
        except (ValueError, KeyError, IndexError, TypeError, UnicodeDecodeError):
            pass
        if reason in ("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded") or error.status == 429:
            raise YouTubeError("quota", "오늘 쓸 수 있는 유튜브 검색 횟수를 다 썼어요. "
                                        "한국 시간으로 오후 4~5시쯤 다시 채워져요.")
        if error.status == 400 and ("API key" in message or reason in ("keyInvalid", "badRequest")):
            raise YouTubeError("bad_key", "API 키가 맞지 않아요. 복사한 키를 다시 확인해 주세요.")
        if error.status == 403:
            raise YouTubeError("bad_key", "이 키로는 YouTube Data API를 쓸 수 없어요. "
                                          "Google Cloud에서 'YouTube Data API v3'를 '사용'으로 켰는지 확인해 주세요.")
        if error.status == 0:
            raise YouTubeError("network", "유튜브에 연결하지 못했어요. 인터넷 연결을 확인해 주세요.")
        raise YouTubeError("other", "유튜브 오류 (HTTP %d)" % error.status)


def check_key(key):
    """키가 되는지 가장 싼 호출(1점, 검색 횟수는 안 씀)로 확인한다."""
    if not re.match(r"^[\w-]{30,60}$", key or ""):
        raise YouTubeError("bad_key", "API 키 모양이 아니에요. 보통 AIza로 시작하는 39글자예요.")
    _api("/videos", key, part="id", id="dQw4w9WgXcQ")


def seconds(iso):
    """PT3M33S → 213"""
    found = re.match(r"^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$", iso or "")
    if not found:
        return 0
    d, h, m, s = (int(x or 0) for x in found.groups())
    return ((d * 24 + h) * 60 + m) * 60 + s


_UNWANTED = re.compile(
    r"cover|커버|karaoke|노래방|reaction|리액션|직캠|fancam|1\s*hour|1시간|한시간|10\s*hours|sped\s*up|slowed|nightcore|"
    r"\b8d\b|remix|리믹스|teaser|티저|\binst\b|instrumental|\bmr\b|tutorial|강좌|playlist|플레이리스트|모음|full\s*album|"
    r"piano\s*ver|live|라이브|concert|콘서트|dance\s*practice|안무|교차편집", re.I)


def _score(item, title, artist, duration):
    """검색 결과가 찾는 곡과 얼마나 맞는지."""
    name = item["title"]
    channel = item["channel"]
    everything = text.plain(name + " " + channel)
    base = re.sub(r"[\(\[].*?[\)\]]", " ", title)
    score = 0.0
    if text.plain(base) and text.plain(base) in everything:
        score += 2
    else:
        wanted = text.words(base)
        score += 1.5 * sum(text.plain(w) in everything for w in wanted) / max(1, len(wanted))
    if text.plain(artist) and text.plain(artist) in everything:
        score += 1.2
    if re.search(r"-\s*topic$", channel, re.I):
        score += 1.0  # 음반사가 올린 음원
    if re.search(r"official|오피셜|공식", name, re.I):
        score += 0.4
    for word in set(w.lower() for w in _UNWANTED.findall(name)):
        if word not in title.lower():
            score -= 1.4
    if duration and item.get("duration"):
        gap = abs(item["duration"] - duration)
        score += 1.5 if gap <= 3 else 0.8 if gap <= 10 else 0 if gap <= 45 else -1.0 if gap <= 120 else -2.5
    return score


def find_video(key, title, artist, duration=0):
    """곡에 맞는 유튜브 영상 하나를 고른다. 못 찾으면 None. 검색 횟수 1번을 쓴다."""
    data = _api("/search", key, part="snippet", type="video", maxResults=8, videoEmbeddable="true",
                q="%s %s" % (artist, title))
    items = []
    for item in data.get("items") or []:
        vid = (item.get("id") or {}).get("videoId")
        snippet = item.get("snippet") or {}
        if vid and _ID.match(vid):
            items.append({"id": vid, "title": _unescape(snippet.get("title")), "channel": _unescape(snippet.get("channelTitle"))})
    if not items:
        return None
    details = _api("/videos", key, part="contentDetails", id=",".join(i["id"] for i in items))
    lengths = {d["id"]: seconds((d.get("contentDetails") or {}).get("duration")) for d in details.get("items") or []}
    for item in items:
        item["duration"] = lengths.get(item["id"], 0)
    ranked = sorted(enumerate(items), key=lambda p: -(_score(p[1], title, artist, duration) - 0.08 * p[0]))
    best = ranked[0][1]
    if _score(best, title, artist, duration) < 0.8:
        return None
    return best


def _unescape(value):
    import html

    return html.unescape(value or "")
