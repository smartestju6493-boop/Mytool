"""곡 제목·가수 이름을 다듬고 비교하는 함수들."""

import re
import unicodedata

HANGUL = re.compile(r"[\uac00-\ud7a3\u3131-\u318e]")
LATIN = re.compile(r"[A-Za-z]")

# 유튜브 제목에 붙는, 곡 이름이 아닌 말들
_NOISE_WORDS = (
    r"official|officially|music|video|audio|lyrics?|lyric|visuali[sz]er|performance|clip|teaser|"
    r"m\s*/\s*v|mv|m-v|pv|hd|hq|uhd|4k|8k|60fps|full|live|ver|version|color\s*coded|eng|kor|rom|han|sub|subs|"
    r"dance|practice|special|stage|highlight|medley|track|title|prod|"
    r"오피셜|공식|뮤직비디오|뮤비|비디오|오디오|가사|자막|라이브|클립|티저|음원|고음질|듣기|"
    r"풀버전|풀버젼|버전|버젼|무대|방송|교차편집|발음|해석|한글"
)
_NOISE_ONLY = re.compile(r"^[\s\W_]*(?:(?:%s)[\s\W_\d]*)+$" % _NOISE_WORDS, re.I)
_BRACKET = re.compile(r"[\[\(\{【〔「『<〈《]([^\[\]\(\)\{\}【】〔〕「」『』<>〈〉《》]*)[\]\)\}】〕」』>〉》]")
_OFFICIAL = re.compile(
    r"\b(?:official\s+)?(?:music|lyrics?|performance|concept)\s+(?:video|film|clip)\b|"
    r"\bofficial\s+(?:video|audio|mv|m\s*/\s*v|visuali[sz]er|clip|live)\b|\bm\s*/\s*v\b", re.I)
_QUOTED = re.compile(r"(?:^|[\s\)\]_-])[\"'“‘「『]([^\"“”‘「」『』]{1,60}?)[\"'”’」』](?=$|[\s\(\[_,-])")
_TAIL_NOISE = re.compile(r"(?:[\s\-|_·:]+(?:%s)\.?)+\s*$" % _NOISE_WORDS, re.I)

# 원곡이 아닐 가능성이 큰 곡들
_DERIVED = re.compile(
    r"karaoke|노래방|반주|\bmr\b|sped\s*up|speed\s*up|slowed|nightcore|\b8d\b|tribute|\bcover(?:ed)?\b|커버|"
    r"made\s+famous|originally\s+performed|in\s+the\s+style\s+of|music\s*box|오르골|lullab(?:y|ies)|자장가|"
    r"ringtone|벨소리|1\s*hour|한\s*시간|backing\s+track|instrumental\s+version\s+of",
    re.I,
)
_INSTRUMENTAL = re.compile(r"\binst(?:rumental)?\b\.?", re.I)


def plain(text):
    """비교용: 소문자, 괄호 속 설명과 기호를 없앤 글자만."""
    text = unicodedata.normalize("NFKC", text or "").lower()
    text = re.sub(r"\((?:feat|ft|with|prod)[^)]*\)|\[(?:feat|ft|with|prod)[^\]]*\]", " ", text)
    text = re.sub(r"\b(?:feat|ft)\.?\s.*$", " ", text)
    return re.sub(r"[\W_]+", "", text)


def song_id(title, artist):
    """같은 노래의 다른 음반판을 하나로 묶는 이름표."""
    title = unicodedata.normalize("NFKC", title or "")
    base = re.sub(r"[\(\[].*?[\)\]]", " ", title)
    base = re.sub(r"\s-\s.*?(remaster|version|ver\.?|edit|mix|live|mono|stereo).*$", " ", base, flags=re.I)
    return plain(base) or plain(title), plain(artist)


def words(text):
    text = unicodedata.normalize("NFKC", text or "").lower()
    return [w for w in re.split(r"[\W_]+", text) if w]


def is_derived(title, artist="", album=""):
    return bool(_DERIVED.search(title or "") or _DERIVED.search(album or "") or re.search(
        r"karaoke|tribute|노래방|커버|cover\s+(?:band|version)|lullab|music\s*box", artist or "", re.I))


def is_instrumental_version(title):
    return bool(_INSTRUMENTAL.search(title or ""))


def clean_video_title(title):
    """유튜브 제목에서 [MV], (Official Video) 같은 말을 걷어낸다."""
    title = unicodedata.normalize("NFKC", title or "")

    def bracket(match):
        inner = match.group(1).strip()
        return " " if not inner or _NOISE_ONLY.match(inner) else " %s " % inner

    for _ in range(2):  # 겹친 괄호
        title = _BRACKET.sub(bracket, title)
    title = re.sub(r"[\"“”]", " ", title)
    title = re.sub(r"(?<!\w)['‘’`´]|['‘’`´](?!\w)", " ", title)  # I'm, Don't 같은 말은 그대로 둔다
    title = re.sub(r"#\S+", " ", title)
    title = _OFFICIAL.sub(" ", title)
    title = _TAIL_NOISE.sub(" ", title)
    title = re.sub(r"\s*[_|｜│/／~]+\s*", " - ", title)
    title = re.sub(r"\s+", " ", title)
    return re.sub(r"(?:\s*-\s*)+$|^(?:\s*-\s*)+", "", title).strip()


def clean_channel(channel):
    channel = re.sub(r"\s*-\s*topic$", "", channel or "", flags=re.I)
    channel = re.sub(r"vevo$", "", channel, flags=re.I)
    channel = re.sub(r"\b(official|channel|music|tv|entertainment|ent)\b\.?|공식\s*채널?|오피셜", " ", channel, flags=re.I)
    return re.sub(r"\s+", " ", channel).strip()


def video_queries(title, channel):
    """유튜브 영상 제목으로 곡을 찾을 때 시도할 검색어 목록 (앞에 있을수록 먼저)."""
    cleaned = clean_video_title(title)
    name = clean_channel(channel)
    flat = re.sub(r"\s+-\s+", " ", cleaned)
    out = []

    def add(text):
        text = re.sub(r"\s+", " ", text or "").strip(" -")
        if len(text) >= 2 and text.lower() not in [t.lower() for t in out]:
            out.append(text)

    is_topic = bool(re.search(r"-\s*topic$", channel or "", re.I))
    if is_topic and name:
        add("%s %s" % (name, flat))
    # 가수 '곡 제목' Official MV 꼴이면 따옴표 앞뒤만 쓴다
    raw = unicodedata.normalize("NFKC", title or "")
    quoted = _QUOTED.search(raw)
    if quoted:
        before = clean_video_title(raw[: quoted.start(1) - 1])
        add("%s %s" % (re.sub(r"\s+-\s+", " ", before) or name, clean_video_title(quoted.group(1))))
    has_artist = " - " in cleaned or bool(quoted) or not name or plain(name) in plain(flat)
    if not has_artist:
        add("%s %s" % (name, flat))
    add(flat)
    parts = flat.split(" ")
    hangul = [p for p in parts if HANGUL.search(p)]
    latin = [p for p in parts if LATIN.search(p) and not HANGUL.search(p)]
    if len(hangul) > 1 and latin:
        add(" ".join(hangul))
    if len(latin) > 1 and hangul:
        add(" ".join(latin))
    if len(parts) > 5:  # 뒤에 군말이 길게 붙은 제목
        add(" ".join(parts[:4]))
    return out[:5]
