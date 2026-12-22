"""곡 찾기와 추천 후보 모으기.

- Deezer 공개 API: 비슷한 가수, 가수 라디오, 이용자 재생목록, 30초 미리듣기 (열쇠 필요 없음)
- Apple iTunes Search API: 한글 제목으로 곡 찾기, 30초 미리듣기 (열쇠 필요 없음)
"""

import collections
import random
import re
import threading
import time
import unicodedata
from concurrent.futures import ThreadPoolExecutor

from . import net, text

DEEZER = "https://api.deezer.com"
ITUNES = "https://itunes.apple.com"

# Deezer는 5초에 50번, Apple은 1분에 약 20번까지 허용한다. 조금 여유를 둔다.
_deezer_limit = net.RateLimiter(40, 5)
_itunes_limit = net.RateLimiter(18, 60)

_pool = ThreadPoolExecutor(max_workers=8, thread_name_prefix="catalog")


class Previews:
    """곡 열쇠 → 미리듣기 주소. Deezer 주소는 잠깐만 살아 있어서 끝나는 시각을 함께 기억한다."""

    def __init__(self):
        self._urls = {}
        self._lock = threading.Lock()

    def put(self, key, url):
        if not url:
            return
        found = re.search(r"exp=(\d+)", url)
        expires = int(found.group(1)) - 60 if found else time.time() + 6 * 3600
        with self._lock:
            self._urls[key] = (url, expires)

    def get(self, key):
        with self._lock:
            url, expires = self._urls.get(key, (None, 0))
        return url if url and expires > time.time() else None


previews = Previews()


# ── 두 서비스의 곡 정보를 같은 모양으로 ───────────────────────


def _from_deezer(item):
    if not item or item.get("type", "track") != "track" or not item.get("preview"):
        return None
    artist = item.get("artist") or {}
    album = item.get("album") or {}
    key = "dz:%s" % item["id"]
    previews.put(key, item["preview"])
    return {
        "key": key,
        "title": item.get("title") or item.get("title_short") or "",
        "artist": artist.get("name") or "",
        "artistId": artist.get("id"),
        "album": album.get("title") or "",
        "cover": album.get("cover_medium") or "",
        "duration": item.get("duration") or 0,
        "rank": item.get("rank") or 0,
        "isrc": item.get("isrc") or "",
        "link": item.get("link") or "https://www.deezer.com/track/%s" % item["id"],
    }


def _from_itunes(item):
    if item.get("kind") != "song" or not item.get("previewUrl"):
        return None
    key = "it:%s" % item["trackId"]
    previews.put(key, item["previewUrl"])
    return {
        "key": key,
        "title": item.get("trackName") or "",
        "artist": item.get("artistName") or "",
        "artistId": None,
        "album": item.get("collectionName") or "",
        "cover": (item.get("artworkUrl100") or "").replace("100x100bb", "300x300bb"),
        "duration": round((item.get("trackTimeMillis") or 0) / 1000),
        "rank": None,
        "isrc": "",
        "link": item.get("trackViewUrl") or "",
        "appleArtistId": item.get("artistId"),
    }


def _deezer(path, **params):
    """Deezer 호출. 잠깐 너무 많이 불렀다는 답(4)이 오면 쉬었다가 다시 한다."""
    for attempt in range(4):
        _deezer_limit.wait()
        data = net.get_json(DEEZER + path, params)
        error = data.get("error") if isinstance(data, dict) else None
        if not error:
            return data
        if error.get("code") == 4:
            time.sleep(1.5 * (attempt + 1))
            continue
        if error.get("code") == 800:  # 없는 항목
            return {}
        raise net.NetError("Deezer: %s" % error.get("message", "알 수 없는 오류"))
    raise net.NetError("Deezer가 바빠요. 잠시 뒤에 다시 해 주세요.")


def _deezer_tracks(path, **params):
    data = _deezer(path, **params)
    return [t for t in map(_from_deezer, data.get("data") or []) if t]


def _itunes_tracks(query, limit=8, country="US"):
    if not _itunes_limit.wait(3):  # 짧은 시간에 너무 많이 찾았으면 이번에는 Deezer 결과만 쓴다
        return []
    data = net.get_json(
        ITUNES + "/search",
        {"term": query, "media": "music", "entity": "song", "limit": limit, "country": country},
    )
    return [t for t in map(_from_itunes, data.get("results") or []) if t]


def _attempt(function, *args, **kwargs):
    """(결과, 오류). 여러 곳에 한꺼번에 물을 때 한 곳이 실패해도 나머지는 쓴다."""
    try:
        return function(*args, **kwargs), None
    except net.NetError as error:
        return [], error


def _quiet(function, *args, **kwargs):
    return _attempt(function, *args, **kwargs)[0]


def _raise_if_all_failed(answers):
    """모두 실패했으면 인터넷이 끊긴 것이니, '결과 없음'으로 보이지 않게 오류로 알린다."""
    errors = [error for _, error in answers]
    if errors and all(errors):
        raise errors[0]


# ── 제목으로 곡 찾기 ──────────────────────────────────────


def _match_score(track, reference, position):
    """찾은 곡이 원래 제목과 얼마나 맞는지. 언어가 달라 글자가 안 겹치면 검색 순서를 믿는다."""
    ref_plain = text.plain(reference)
    ref_words = set(text.words(reference))
    title = re.sub(r"[\(\[].*?[\)\]]", " ", track["title"])
    title_words = text.words(title)
    title_plain = text.plain(title)
    if title_plain and title_plain in ref_plain:
        title_hit = 1.0
    else:
        title_hit = sum(w in ref_words for w in title_words) / max(1, len(title_words))
    artist_plain = text.plain(track["artist"])
    artist_hit = 1.0 if artist_plain and artist_plain in ref_plain else 0.0
    score = 1.6 * title_hit + 1.2 * artist_hit + max(0.0, 0.7 - 0.12 * position)
    if text.is_derived(track["title"], track["artist"], track["album"]) and not text.is_derived(reference):
        score -= 1.5
    if text.is_instrumental_version(track["title"]) and not text.is_instrumental_version(reference):
        score -= 1.0
    return score


def _dedupe(tracks):
    seen, out = set(), []
    for track in tracks:
        name = text.song_id(track["title"], track["artist"])
        if track["key"] in seen or name in seen:
            continue
        seen.update((track["key"], name))
        out.append(track)
    return out


def find_tracks(query, reference=None, limit=8):
    """제목·가수로 곡을 찾는다. Deezer와 Apple을 함께 찾아 잘 맞는 순서로 돌려준다."""
    reference = reference or query
    deezer = _pool.submit(_attempt, _deezer_tracks, "/search", q=query, limit=10)
    apple = _pool.submit(_attempt, _itunes_tracks, query, 8)
    answers = [apple.result(), deezer.result()]
    _raise_if_all_failed(answers)
    groups = [tracks for tracks, _ in answers]
    if not any(groups):
        groups.append(_quiet(_itunes_tracks, query, 8, "JP"))
    scored = []
    for group in groups:
        for position, track in enumerate(group):
            scored.append((_match_score(track, reference, position), track))
    scored.sort(key=lambda pair: -pair[0])
    found = []
    for score, track in scored:
        found.append(dict(track, match=round(score, 2)))
    return _dedupe(found)[:limit]


def find_from_video(title, channel):
    """유튜브 영상 제목에 맞는 곡들을 찾는다."""
    reference = "%s %s" % (title, text.clean_channel(channel))
    best = []
    for query in text.video_queries(title, channel):
        best = _dedupe(sorted(best + find_tracks(query, reference), key=lambda t: -t["match"]))
        if best and best[0]["match"] >= 1.9:
            break
    return best[:8]


# ── 추천 후보 모으기 ──────────────────────────────────────


def find_artist_id(name):
    """Deezer에서 가수 번호를 찾는다. 이름이 같은 가수 중 팬이 많은 쪽을 고른다."""

    def flat(value):  # 'i///u'가 'IU'로 잡히지 않게 기호는 남긴다
        return re.sub(r"\s+", " ", unicodedata.normalize("NFKC", value or "")).strip().lower()

    data = _deezer("/search/artist", q=name, limit=10)
    same = [a for a in data.get("data") or [] if flat(a.get("name")) == flat(name)]
    if not same:
        return None
    return max(same, key=lambda a: a.get("nb_fan") or 0)["id"]


def _spread(tracks, per_artist, rng):
    """한 가수의 곡이 몰리지 않게 섞는다."""
    tracks = tracks[:]
    rng.shuffle(tracks)
    counts, first, rest = {}, [], []
    for track in tracks:
        name = text.plain(track["artist"])
        counts[name] = counts.get(name, 0) + 1
        (first if counts[name] <= per_artist else rest).append(track)
    return first, rest


def _artist_radio(artist_id):
    return _deezer_tracks("/artist/%s/radio" % artist_id, limit=100)


def _artist_top(artist_id):
    return _deezer_tracks("/artist/%s/top" % artist_id, limit=30)


def _apple_artist(artist_id):
    """Apple에만 있는 가수의 곡들."""
    if not _itunes_limit.wait(3):
        return []
    data = net.get_json(ITUNES + "/lookup", {"id": artist_id, "entity": "song", "limit": 25, "country": "US"})
    return [t for t in map(_from_itunes, data.get("results") or []) if t]


def _playlist_tracks(query, rng, playlists=3, per_playlist=40):
    """검색어에 맞는 이용자 재생목록 몇 개를 골라 곡을 뽑는다."""
    data = _deezer("/search/playlist", q=query, limit=25)
    found = [p for p in data.get("data") or [] if 12 <= (p.get("nb_tracks") or 0) <= 600]
    titles, unique = set(), []
    for item in found:
        name = (text.plain(item.get("title")), item.get("nb_tracks"))
        if name not in titles:
            titles.add(name)
            unique.append(item)
    chosen = unique[:2] + rng.sample(unique[2:], min(max(0, playlists - 2), len(unique[2:])))
    out = []
    for item in chosen[:playlists]:
        total = item.get("nb_tracks") or 0
        start = rng.randrange(0, max(1, total - 100 + 1)) if total > 100 else 0
        tracks = _quiet(_deezer_tracks, "/playlist/%s/tracks" % item["id"], limit=100, index=start)
        first, _ = _spread(tracks, 2, rng)
        out.extend(first[:per_playlist])
    return out


def gather(artist_ids=(), artist_names=(), queries=(), own=(), apple_ids=(), limit=200, seed=None):
    """추천 후보를 모은다. 커버·노래방 반주처럼 원곡이 아닌 곡은 뺀다.

    artist_ids / artist_names: 이 가수들의 라디오(본인 + 비슷한 가수 곡)
    own / apple_ids: 이 가수들 본인의 곡 (Deezer 번호 / Apple 번호)
    queries: 이용자 재생목록 검색어
    """
    rng = random.Random(seed)
    ids = list(dict.fromkeys(str(i) for i in artist_ids if i))
    for found in _pool.map(lambda n: _quiet(find_artist_id, n), list(dict.fromkeys(artist_names))[:6]):
        if found and str(found) not in ids:
            ids.append(str(found))

    jobs = [("radio", _pool.submit(_attempt, _artist_radio, i)) for i in ids[:8]]
    jobs += [("own", _pool.submit(_attempt, _artist_top, i)) for i in list(own)[:8]]
    jobs += [("own", _pool.submit(_attempt, _apple_artist, i)) for i in list(apple_ids)[:3]]
    jobs += [("list", _pool.submit(_attempt, _playlist_tracks, q, rng)) for q in list(queries)[:10]]
    answers = [job.result() for _, job in jobs]
    _raise_if_all_failed(answers)

    groups = []
    leftovers = []
    for (kind, _), (found, _) in zip(jobs, answers):
        tracks = [t for t in found if not text.is_derived(t["title"], t["artist"], t["album"])]
        for track in tracks:
            track["from"] = kind
        first, rest = _spread(tracks, 2 if kind != "own" else 6, rng)
        groups.append(first)
        leftovers.extend(rest)

    # 여러 출처에서 한 곡씩 번갈아 뽑아 한쪽으로 쏠리지 않게 한다
    mixed = []
    for i in range(max(map(len, groups), default=0)):
        mixed.extend(group[i] for group in groups if i < len(group))
    return {"tracks": _dedupe(mixed + leftovers)[:limit], "expanded": ids}


# ── 미리듣기 ─────────────────────────────────────────────

_AUDIO_HOSTS = re.compile(r"^https://[\w.-]+\.(?:dzcdn\.net|deezer\.com|apple\.com|mzstatic\.com)/", re.I)


def preview_url(key):
    """미리듣기 주소. 기간이 지났으면 새로 받아 온다."""
    url = previews.get(key)
    if url:
        return url
    source, _, number = key.partition(":")
    if not number.isdigit():
        return None
    if source == "dz":
        track = _from_deezer(_deezer("/track/%s" % number))
    elif source == "it":
        if not _itunes_limit.wait(8):
            raise net.NetError("Apple에 너무 자주 물었어요. 잠시 뒤에 다시 해 주세요")
        data = net.get_json(ITUNES + "/lookup", {"id": number, "country": "US"})
        track = next(filter(None, map(_from_itunes, data.get("results") or [])), None)
    else:
        return None
    return previews.get(key) if track else None


_recent = collections.OrderedDict()  # 방금 받은 미리듣기 몇 개. 재생 위치를 옮길 때 다시 받지 않으려고 메모리에만 둔다
_recent_lock = threading.Lock()


def preview_audio(key):
    """(소리 바이트, 형식). 없으면 (None, None)."""
    with _recent_lock:
        if key in _recent:
            _recent.move_to_end(key)
            return _recent[key]
    url = preview_url(key)
    if not url or not _AUDIO_HOSTS.match(url):
        return None, None
    body, _ = net.fetch(url, timeout=20, limit=6 * 1024 * 1024)
    kind = "audio/mp4" if ".m4a" in url.split("?")[0] else "audio/mpeg"
    with _recent_lock:
        _recent[key] = (body, kind)
        while len(_recent) > 16:
            _recent.popitem(last=False)
    return body, kind
