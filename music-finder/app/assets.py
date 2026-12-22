"""AI 모델처럼 큰 파일을 확인하고, 없으면 한 번만 내려받는다.

파일마다 SHA-256을 확인해서 원본과 다르면 쓰지 않는다.
모델은 Music Technology Group(UPF)의 Essentia 모델이고 라이선스는 CC BY-NC-SA 4.0(비영리)이다.
"""

import hashlib
import os
import threading
import urllib.error
import urllib.request

from . import net

_UPF = "https://essentia.upf.edu/models/"
_GITHUB = "https://github.com/"
_ORT = "onnxruntime-web@1.31.1/dist/"


def _mood(name, size, sha):
    file = "%s-discogs-effnet-1.onnx" % name
    return {
        "path": "models/" + file, "size": size, "sha256": sha, "label": "분위기 모델",
        "urls": [_UPF + "classification-heads/%s/%s" % (name, file),
                 _GITHUB + "MeshDigital/Orbit-pure/releases/download/models-2026-11-30/" + file],
    }


ASSETS = [
    {
        "path": "web/vendor/ort/ort-wasm-simd-threaded.wasm", "size": 14848852,
        "sha256": "4b884c203b0fa48d057be3332c65513ff85aa3c5bddd6946acc0fab7ecda001d", "label": "AI 실행기",
        "urls": ["https://cdn.jsdelivr.net/npm/" + _ORT + "ort-wasm-simd-threaded.wasm",
                 "https://unpkg.com/" + _ORT + "ort-wasm-simd-threaded.wasm"],
    },
    {
        "path": "models/discogs-effnet-bsdynamic-1.onnx", "size": 18027718,
        "sha256": "a280825b334797cf677939db8cd5762c0392aedd0ca6415dbc1cd083f045e43c", "label": "음악 모델",
        "urls": [_UPF + "feature-extractors/discogs-effnet/discogs-effnet-bsdynamic-1.onnx",
                 _GITHUB + "IrosTheBeggar/mStream/releases/download/discovery-models-1/discogs-effnet-bsdynamic-1.onnx"],
    },
    {
        "path": "models/mtg_jamendo_moodtheme-discogs-effnet-1.onnx", "size": 2739322,
        "sha256": "7d6270acaa5f4bba4b115a0d6849aca05ed6bd153dcb6d9da4f6ab9f99ef10ff", "label": "분위기 모델",
        "urls": [_UPF + "classification-heads/mtg_jamendo_moodtheme/mtg_jamendo_moodtheme-discogs-effnet-1.onnx",
                 _GITHUB + "Axfff/Vibe-Player/releases/download/photo-models-v4/mtg_jamendo_moodtheme-discogs-effnet-1.onnx"],
    },
    _mood("mood_happy", 514097, "0ca322819ef137b4b87e9866bffe7370a630e6f1165184ec106326cef6f81e06"),
    _mood("mood_sad", 514093, "1a50d11c23181bdfdeabc7d6032a2dad829dfc19c3776d2ee57ef1724cb08805"),
    _mood("mood_relaxed", 514101, "8ba6515a1e5943a72b3b475e3a25fc7a2ff04142c3eaa6aa0716fca371efdfff"),
    _mood("mood_aggressive", 514107, "de36550b5d1660791ad732ed6de6ebfdc3e65dcf50b928b2578ddf103dbfb400"),
    _mood("mood_party", 514097, "c50ac2106ec2f209dd04ad48756582df0e3f3512235310d1a4a3fcc453745f04"),
    {   # 없어도 나머지는 돌아간다. 이 모델이 있어야 '보컬 / 연주곡' 구분이 된다.
        "path": "models/voice_instrumental-discogs-effnet-1.onnx", "size": 514114,
        "sha256": "20155e4c439714b0c45c08644b73c8e12d9dccb173bd4ab9934bf1e5aee837ca", "label": "보컬 구분 모델",
        "optional": True,
        "urls": [_UPF + "classification-heads/voice_instrumental/voice_instrumental-discogs-effnet-1.onnx"],
    },
]


def _digest(path):
    sha = hashlib.sha256()
    with open(path, "rb") as file:
        for block in iter(lambda: file.read(1 << 20), b""):
            sha.update(block)
    return sha.hexdigest()


class Assets:
    """state: checking → downloading → ready / failed"""

    def __init__(self, root, assets=None):
        self.root = root
        self.assets = ASSETS if assets is None else assets
        self.state = "checking"
        self.error = ""
        self.done = 0
        self.total = 0
        self.label = ""
        self._lock = threading.Lock()
        self._running = False

    def path(self, asset):
        return os.path.join(self.root, *asset["path"].split("/"))

    def missing(self):
        """크기로 빠르게 확인한다. 내용은 내려받을 때 SHA-256으로 확인한다."""
        out = []
        for asset in self.assets:
            path = self.path(asset)
            if not os.path.isfile(path) or os.path.getsize(path) != asset["size"]:
                out.append(asset)
        return out

    def status(self):
        with self._lock:
            return {"state": self.state, "error": self.error, "done": self.done, "total": self.total,
                    "label": self.label, "voice": self.has("voice_instrumental")}

    def has(self, name):
        return any(name in a["path"] and os.path.isfile(self.path(a)) for a in self.assets)

    def start(self):
        """빠진 파일이 있으면 뒤에서 내려받기 시작한다."""
        with self._lock:
            if self._running:
                return
            self._running = True
            self.state, self.error = "checking", ""
        threading.Thread(target=self._run, name="assets", daemon=True).start()

    def _run(self):
        try:
            todo = self.missing()
            with self._lock:
                self.done, self.total = 0, sum(a["size"] for a in todo)
                if todo:
                    self.state = "downloading"
            for asset in sorted(todo, key=lambda a: bool(a.get("optional"))):
                try:
                    self._get(asset)
                except net.NetError:
                    if not asset.get("optional"):
                        raise
            with self._lock:
                self.state = "ready"
        except net.NetError as error:
            with self._lock:
                self.state, self.error = "failed", str(error)
        except OSError as error:
            with self._lock:
                self.state, self.error = "failed", "파일을 저장하지 못했어요: %s" % error
        finally:
            with self._lock:
                self._running = False

    def _get(self, asset):
        path = self.path(asset)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        part = path + ".part"
        reasons = []
        with self._lock:
            before = self.done
            self.label = asset["label"]
        for url in asset["urls"]:
            try:
                self._download(url, part, asset["size"], before, 12 if asset.get("optional") else 30)
                if os.path.getsize(part) != asset["size"] or _digest(part) != asset["sha256"]:
                    raise net.NetError("받은 파일이 원본과 달라요")
                os.replace(part, path)
                return
            except net.NetError as error:
                reasons.append(str(error))
            finally:
                if os.path.exists(part):
                    os.remove(part)
        with self._lock:
            self.done = before
        raise net.NetError("%s을(를) 내려받지 못했어요. 인터넷 연결을 확인해 주세요. (%s)" % (asset["label"], reasons[-1]))

    def _download(self, url, part, size, before, timeout):
        request = urllib.request.Request(url, headers={"User-Agent": net.USER_AGENT})
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response, open(part, "wb") as file:
                got = 0
                while True:
                    block = response.read(1 << 16)
                    if not block:
                        break
                    file.write(block)
                    got += len(block)
                    if got > size:
                        raise net.NetError("받은 파일이 원본보다 커요")
                    with self._lock:
                        self.done = before + got
        except urllib.error.HTTPError as error:
            raise net.NetError("HTTP %d" % error.code, error.code)
        except (urllib.error.URLError, OSError, ValueError) as error:
            raise net.NetError("연결 실패: %s" % getattr(error, "reason", error))
