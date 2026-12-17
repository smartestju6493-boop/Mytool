#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
디스크 정리 도우미 v1.0
크고 오래 안 쓴 폴더(최하위 폴더 기준)와 큰 파일을 찾아 브라우저에서 보기 좋게 보여줍니다.

* 이 프로그램은 어떤 파일도 지우거나 바꾸지 않습니다. 크기와 날짜만 읽습니다.
* 실행: 같은 폴더의 start.bat 더블클릭  (또는  python disk_cleanup_helper.py)

명령줄 옵션 (선택):
  python disk_cleanup_helper.py D:\\ "E:\\자료"   특정 위치만 스캔
  --min-folder-mb 10   리포트에 넣을 최소 폴더 크기 (기본 10MB)
  --min-file-mb 50     '큰 파일' 목록에 넣을 최소 크기 (기본 50MB)
  --no-browser         브라우저를 자동으로 열지 않기
  --no-server          '폴더 열기' 기능 없이 리포트 파일만 저장
"""
import os
import sys

if sys.version_info < (3, 8):
    print("Python 3.8 이상이 필요해요. 지금 버전:", sys.version.split()[0])
    try:
        input("Enter를 누르면 닫힙니다...")
    except Exception:
        pass
    sys.exit(1)

import argparse
import heapq
import json
import re
import secrets
import shutil
import subprocess
import tempfile
import time
import unicodedata
import webbrowser
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

VERSION = "1.0"
IS_WIN = os.name == "nt"
IS_MAC = sys.platform == "darwin"
MB = 1024 ** 2
GB = 1024 ** 3

# Windows 파일 속성
FA_REPARSE = 0x400
FA_CLOUD = 0x1000 | 0x40000 | 0x400000      # OFFLINE | RECALL_ON_OPEN | RECALL_ON_DATA_ACCESS (OneDrive 온라인 전용 등)
NAME_SURROGATE = 0x20000000                  # 정션/심볼릭 링크 (따라가면 중복·무한루프)
LONG = "\\\\?\\"                             # 260자 넘는 경로용 접두사

HOME = os.path.expanduser("~")
USERPROFILE = os.environ.get("USERPROFILE", HOME)
LOCALAPPDATA = os.environ.get("LOCALAPPDATA", os.path.join(USERPROFILE, "AppData", "Local"))
SYSTEMDRIVE = os.environ.get("SystemDrive", "C:")

APPARENT = False   # POSIX에서 실제 차지 용량 대신 파일 크기 사용 (테스트용)

SYS_ROOT_FILES = {"pagefile.sys", "hiberfil.sys", "swapfile.sys", "dumpstack.log", "dumpstack.log.tmp"}
VM_EXT = {"vhdx", "vhd", "avhdx", "vdi", "vmdk", "qcow2"}
MODEL_EXT = {"safetensors", "gguf", "ckpt", "pth", "onnx"}

# ---------------------------------------------------------------- 분류 규칙
GAME_STRONG = {"steamapps", "steamlibrary", "epic games", "riot games", "xboxgames", "ea games",
               "gog games", "gog galaxy", "ubisoft game launcher", "battle.net", "blizzard", "nexon",
               "netmarble", "kakaogames", "smilegate", "wemade", "pubg", "hoyoplay", "genshin impact"}
GAME_WEAK = {"games", "saved games", "my games"}
VM_SEGS = {"virtualbox vms", ".virtualbox", ".ld9virtualbox", "ldplayer", "ldplayer9", "ldplayer4",
           "bluestacks", "bluestacks_nxt", "bluestacksx", "vmware", "virtual machines", "hyper-v",
           "docker", "wsl", "nox", "noxplayer", "memu", "memu vms", "avd", ".avd"}
DEV_SEGS = {"node_modules", ".venv", "venv", "site-packages", ".gradle", ".m2", ".nuget", ".cargo",
            ".rustup", ".npm", ".pnpm-store", ".yarn", ".conda", "miniconda3", "anaconda3", "miniforge3",
            "mambaforge", ".mamba", "envs", "pkgs", ".tox", ".mypy_cache", ".pytest_cache", "__pycache__",
            ".wdm", ".android", "gradle", ".dotnet", "nuget", ".vscode-server"}
CACHE_SEGS = {"cache", "caches", ".cache", "cache2", "_cacache", "temp", "tmp", "gpucache", "code cache",
              "shadercache", "dxcache", "glcache", "grshadercache", "d3dscache", "crashdumps", "crashpad",
              "crash reports", "logs", "log", "inetcache", "webcache", "service worker", "cachestorage",
              "thumbnails", ".thumbnails", "npm-cache", "squirreltemp", "packages_cache", "downloadcache"}
MODEL_SUBSTR = ("/.ollama/", "/.cache/huggingface", "/.cache/torch", "/.keras/", "/.paddlex", "/.paddleocr",
                "/.lmstudio", "/.u2net", "/.insightface", "/.deepface", "/comfyui/models",
                "/stable-diffusion-webui/models", "/.cache/whisper", "/.cache/lm-studio")
CLOUD_SEGS = {"dropbox", "google drive", "googledrive", "my drive", "내 드라이브", "icloud drive",
              "iclouddrive", "mybox", "naver mybox"}


def _norm_slash(p):
    return p.replace("\\", "/").lower().rstrip("/")


_HOME_N = _norm_slash(USERPROFILE)


def _sub_class(p, segs, in_app):
    pp = p + "/"
    if any(m in pp for m in MODEL_SUBSTR):
        return "model"
    if segs & VM_SEGS or any(s.startswith(("canonicalgroup", "microsoft.windowssubsystem")) for s in segs):
        return "vm"
    if segs & DEV_SEGS or "/android/sdk" in pp or "/go/pkg/mod" in pp:
        return "dev"
    if segs & GAME_WEAK:
        return "game"
    if segs & CACHE_SEGS:
        return "cache"
    return "app" if in_app else None


def classify(path):
    """경로로 분류 코드를 정합니다 (화면에 '다운로드', '캐시·임시' 등으로 표시)."""
    p = _norm_slash(path)
    parts = [x for x in p.split("/") if x]
    segs = set(parts)
    if segs & GAME_STRONG:
        return "game"
    if segs & {"virtualbox vms", ".ld9virtualbox", "ldplayer", "ldplayer9", "bluestacks_nxt", "bluestacks",
               "memu vms", "noxplayer"}:
        return "vm"
    rel = []
    if len(p) >= 2 and p[1] == ":":                      # Windows 경로
        top = parts[1] if len(parts) > 1 else ""
        if top in ("program files", "program files (x86)"):
            return "prog"
        if top == "programdata":
            return "dev" if segs & {"miniconda3", "anaconda3", "miniforge3"} else "prog"
        if top in ("windows", "perflogs", "recovery", "system volume information", "$winreagent",
                   "$sysreset", "config.msi", "$getcurrent", "boot", "efi", "msocache"):
            return "sys"
        if top == "users" and len(parts) > 2:
            rel = parts[3:]
    elif p == _HOME_N or p.startswith(_HOME_N + "/"):
        rel = [x for x in p[len(_HOME_N):].split("/") if x]
    first = rel[0] if rel else ""
    under_home = bool(rel) or p == _HOME_N
    if first == "appdata" or (IS_MAC and first == "library"):
        return _sub_class(p, segs, True)
    if any(s.startswith("onedrive") for s in parts) or segs & CLOUD_SEGS:
        return "cloud"
    r = _sub_class(p, segs, False)
    if r:
        return r
    if under_home and first:
        if first == "downloads":
            return "dl"
        if first.startswith("."):
            return "app"
        return "me"
    return "etc"


def file_cat(dir_cat, name, root_sys):
    if root_sys:
        return "sys"
    if dir_cat in ("cloud", "sys", "prog"):
        return dir_cat
    dot = name.rfind(".")
    ext = name[dot + 1:].lower() if dot > 0 else ""
    if ext in VM_EXT:
        return "vm"
    if ext in MODEL_EXT:
        return "model"
    return dir_cat


# ---------------------------------------------------------------- 경로/표시 도우미
def clean(p):
    return p[4:] if IS_WIN and p.startswith(LONG) else p


def scan_form(p):
    if IS_WIN:
        p = os.path.abspath(p)
        if not p.startswith("\\\\"):
            return LONG + p
    return p


def key(p):
    p = clean(p)
    if IS_WIN:
        return p.replace("/", "\\").rstrip("\\").lower()
    return p.rstrip("/") or "/"


def under(k, root_k):
    sep = "\\" if IS_WIN else "/"
    if root_k in ("/", ""):
        return True
    return k == root_k or k.startswith(root_k.rstrip(sep) + sep)


def fmt_size(n):
    if n is None:
        return "-"
    for unit, div in (("TB", 1024 ** 4), ("GB", GB), ("MB", MB), ("KB", 1024)):
        if n >= div:
            v = n / div
            return f"{v:.1f} {unit}" if v < 100 else f"{v:.0f} {unit}"
    return f"{n} B"


def fmt_dur(s):
    s = int(s)
    if s < 60:
        return f"{s}초"
    m, s = divmod(s, 60)
    if m < 60:
        return f"{m}분 {s}초"
    h, m = divmod(m, 60)
    return f"{h}시간 {m}분"


def _cw(c):
    return 2 if unicodedata.east_asian_width(c) in "WF" else 1


def dwidth(s):
    return sum(_cw(c) for c in s)


def fit_tail(s, w):
    if dwidth(s) <= w:
        return s
    out, total = [], 3
    for c in reversed(s):
        cw = _cw(c)
        if total + cw > w:
            break
        out.append(c)
        total += cw
    return "..." + "".join(reversed(out))


def file_size(st):
    if IS_WIN or APPARENT:
        return st.st_size
    blocks = getattr(st, "st_blocks", None)
    return blocks * 512 if blocks is not None else st.st_size


# ---------------------------------------------------------------- 드라이브·시스템 정보
def fixed_drives():
    if not IS_WIN:
        return []
    out = []
    try:
        import ctypes
        k32 = ctypes.windll.kernel32
        mask = k32.GetLogicalDrives()
        for i in range(26):
            if mask & (1 << i):
                root = f"{chr(65 + i)}:\\"
                if k32.GetDriveTypeW(ctypes.c_wchar_p(root)) == 3:   # DRIVE_FIXED
                    out.append(root)
    except Exception:
        out = [SYSTEMDRIVE + "\\"]
    return out


def drive_usage(root):
    try:
        u = shutil.disk_usage(root)
        return {"root": root, "total": u.total, "used": u.used, "free": u.free}
    except OSError:
        return None


def lastaccess_disabled():
    """Windows의 '마지막 접근 시간' 기록이 꺼져 있으면 True."""
    if not IS_WIN:
        return None
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"SYSTEM\CurrentControlSet\Control\FileSystem") as k:
            v, _ = winreg.QueryValueEx(k, "NtfsDisableLastAccessUpdate")
        return bool(int(v) & 1)
    except Exception:
        return None


def console_setup():
    if not IS_WIN:
        return
    try:
        import ctypes
        ctypes.windll.kernel32.SetConsoleTitleW("디스크 정리 도우미")
    except Exception:
        pass


def disable_quickedit():
    """창을 클릭했을 때 스캔이 멈추는 Windows 콘솔 '빠른 편집' 기능을 끕니다."""
    if not IS_WIN:
        return
    try:
        import ctypes
        k32 = ctypes.windll.kernel32
        h = k32.GetStdHandle(-10)
        mode = ctypes.c_uint32()
        if k32.GetConsoleMode(h, ctypes.byref(mode)):
            k32.SetConsoleMode(h, (mode.value | 0x80) & ~0x40)
    except Exception:
        pass


# ---------------------------------------------------------------- 특별 정리 대상
def build_specials(drives):
    out, seen = [], set()

    def add(path, title, action, measure=False):
        if not path:
            return
        try:
            if not os.path.isdir(path):
                return
        except OSError:
            return
        k = key(path)
        if k in seen:
            return
        seen.add(k)
        out.append({"path": os.path.abspath(path), "title": title, "action": action, "measure": measure,
                    "bytes": 0, "files": 0, "m": 0, "a": 0})

    U, L = USERPROFILE, LOCALAPPDATA
    if IS_WIN:
        storage = "설정 > 시스템 > 저장소(저장 공간) > 임시 파일"
        for d in drives:
            add(d + "$Recycle.Bin", f"휴지통 ({d[:2]})",
                "바탕화면의 휴지통 아이콘을 오른쪽 클릭 → '휴지통 비우기'. 비워야 공간이 실제로 늘어나요.", True)
        sd = SYSTEMDRIVE + "\\"
        add(sd + "Windows.old", "이전 Windows 설치 파일", f"{storage}에서 '이전 Windows 설치'를 체크하고 제거", True)
        add(sd + "$Windows.~BT", "Windows 업그레이드 임시 파일", f"{storage}에서 정리", True)
        add(sd + "$Windows.~WS", "Windows 업그레이드 임시 파일 (WS)", f"{storage}에서 정리", True)
        add(os.path.join(L, "Temp"), "임시 파일 (Temp)",
            "Win+R → %temp% 입력 → 전부 선택 후 삭제 (사용 중이라 안 지워지는 건 '건너뛰기'). "
            f"또는 {storage}")
        add(os.path.join(L, "CrashDumps"), "프로그램 오류 덤프", "폴더 안 파일은 지워도 돼요.")
        add(os.path.join(L, "pip", "cache"), "pip 캐시", "명령 프롬프트에서 `pip cache purge`")
        add(os.path.join(L, "npm-cache"), "npm 캐시", "명령 프롬프트에서 `npm cache clean --force`")
        add(os.path.join(L, "Yarn", "Cache"), "Yarn 캐시", "명령 프롬프트에서 `yarn cache clean`")
        add(os.path.join(L, "uv", "cache"), "uv 캐시", "명령 프롬프트에서 `uv cache clean`")
        add(os.path.join(L, "Docker"), "Docker 데이터",
            "Docker Desktop에서 안 쓰는 이미지·컨테이너를 지우거나 `docker system prune -a`")
        add(os.path.join(L, "NVIDIA", "DXCache"), "NVIDIA 셰이더 캐시", "지워도 게임이 다시 만들어요 (게임을 끄고 정리).")
        conda_roots = [os.path.join(U, n) for n in ("miniconda3", "anaconda3", "miniforge3", "mambaforge")]
        conda_roots += [os.path.join(os.environ.get("ProgramData", r"C:\ProgramData"), n)
                        for n in ("miniconda3", "anaconda3", "Miniconda3", "Anaconda3")]
    else:
        add(os.path.join(HOME, ".Trash") if IS_MAC else os.path.join(HOME, ".local", "share", "Trash"),
            "휴지통", "휴지통 비우기", True)
        add(os.path.join(HOME, ".cache", "pip") if not IS_MAC else os.path.join(HOME, "Library", "Caches", "pip"),
            "pip 캐시", "`pip cache purge`")
        add(os.path.join(HOME, ".npm", "_cacache"), "npm 캐시", "`npm cache clean --force`")
        conda_roots = [os.path.join(U, n) for n in ("miniconda3", "anaconda3", "miniforge3", "mambaforge")]

    ce = os.environ.get("CONDA_EXE")
    if ce:
        conda_roots.insert(0, os.path.dirname(os.path.dirname(ce)))
    for r in conda_roots:
        add(os.path.join(r, "pkgs"), "conda 패키지 캐시",
            "시작 메뉴에서 'Anaconda Prompt'를 열고 `conda clean --all` (설치된 환경은 그대로 남아요)")
        add(os.path.join(r, "envs"), "conda 가상환경",
            "`conda env list`로 목록 확인 → 안 쓰는 환경만 `conda env remove -n 환경이름`")
    add(os.path.join(U, ".conda", "pkgs"), "conda 패키지 캐시 (.conda)", "Anaconda Prompt에서 `conda clean --all`")
    add(os.path.join(U, ".conda", "envs"), "conda 가상환경 (.conda)",
        "`conda env list`로 확인 → 안 쓰는 환경만 `conda env remove -n 환경이름`")
    add(os.path.join(U, ".cache", "huggingface"), "Hugging Face 모델 캐시",
        "안 쓰는 모델 폴더(hub 안의 models--이름)를 통째로 지우면 돼요. 필요하면 다시 내려받아요.")
    add(os.path.join(U, ".ollama", "models"), "Ollama 모델",
        "명령 프롬프트에서 `ollama list`로 확인 → `ollama rm 모델이름` (안의 파일을 직접 지우지 마세요)")
    add(os.path.join(U, ".cache", "torch"), "PyTorch 모델 캐시", "안 쓰는 모델 파일은 지워도 돼요. 필요하면 다시 내려받아요.")
    add(os.path.join(U, ".gradle", "caches"), "Gradle 캐시", "지워도 다음 빌드 때 다시 받아요.")
    add(os.path.join(U, "Downloads"), "다운로드 폴더", "오래된 설치 파일(.exe, .msi)과 압축 파일부터 정리해 보세요.")
    return out


def build_skips(roots, drives):
    s = set()
    if IS_WIN:
        letters = {d[:2] for d in drives}
        for r in roots:
            dr = os.path.splitdrive(clean(os.path.abspath(r)))[0]
            if dr:
                letters.add(dr)
        for dr in letters:
            for name in ("Windows", "System Volume Information", "$WinREAgent", "Recovery", "Config.Msi",
                         "$SysReset", "$GetCurrent", "Documents and Settings"):
                s.add(key(dr + "\\" + name))
        s.add(key(os.path.join(LOCALAPPDATA, "Microsoft", "WindowsApps")))
    else:
        for p in ("/proc", "/sys", "/dev", "/run", "/System", "/Volumes", "/private/var/vm", "/cores",
                  "/snap", "/mnt/wsl", "/mnt/wslg"):
            s.add(p)
    return s


# ---------------------------------------------------------------- 스캐너
class Scanner:
    def __init__(self, roots, min_folder, min_file, specials, skips, max_folders=25000, max_files=5000):
        self.roots = roots
        self.min_folder = min_folder
        self.min_file = min_file
        self.specials = specials
        self.smap = {key(s["path"]): i for i, s in enumerate(specials)}
        self.skips = skips
        self.max_folders = max_folders
        self.max_files = max_files
        self.folders, self.files = [], []
        self.seq = 0
        self.n_dirs = self.n_files = self.n_bytes = 0
        self.errors = 0
        self.error_samples = []
        self.cloud_files = self.cloud_bytes = 0
        self.cur = ""
        self.partial = False
        self.seen_ino = set()
        self.progress = None
        self._last = 0.0
        self.folders_dropped = 0
        self.files_dropped = 0

    def _err(self, path, ex):
        self.errors += 1
        if len(self.error_samples) < 30:
            self.error_samples.append([clean(path), type(ex).__name__])

    def _push(self, heap, cap, rec, size, kind):
        self.seq += 1
        item = (size, self.seq, rec)
        if len(heap) < cap:
            heapq.heappush(heap, item)
        else:
            if kind == "f":
                self.folders_dropped += 1
            else:
                self.files_dropped += 1
            if size > heap[0][0]:
                heapq.heapreplace(heap, item)

    def _tick(self):
        t = time.monotonic()
        if t - self._last >= 0.25:
            self._last = t
            if self.progress:
                self.progress(self)

    def run(self):
        specials, smap, skips = self.specials, self.smap, self.skips
        min_folder, min_file = self.min_folder, self.min_file
        now = int(time.time())
        stack = [(scan_form(r), smap.get(key(r), -1)) for r in reversed(self.roots)]
        try:
            while stack:
                path, sp = stack.pop()
                self.cur = path
                spec = specials[sp] if sp >= 0 else None
                measure = bool(spec and spec["measure"])
                try:
                    it = os.scandir(path)
                except OSError as ex:
                    self._err(path, ex)
                    continue
                self.n_dirs += 1
                cpath = clean(path)
                is_drive_root = IS_WIN and len(cpath) <= 3
                subdirs = []
                has_sub = False
                nbytes = nfiles = mx_m = mx_a = 0
                exts, top = {}, []
                dir_cat = None
                with it:
                    while True:
                        try:
                            e = next(it)
                        except StopIteration:
                            break
                        except OSError as ex:
                            self._err(path, ex)
                            break
                        try:
                            if e.is_dir(follow_symlinks=False):
                                has_sub = True
                                if IS_WIN:
                                    st = e.stat(follow_symlinks=False)
                                    if (st.st_file_attributes & FA_REPARSE) and \
                                            (getattr(st, "st_reparse_tag", NAME_SURROGATE) & NAME_SURROGATE):
                                        continue
                                subdirs.append(e.path)
                                continue
                            if not e.is_file(follow_symlinks=False):
                                if e.is_symlink():
                                    try:
                                        if e.is_dir():
                                            has_sub = True
                                    except OSError:
                                        pass
                                continue
                            st = e.stat(follow_symlinks=False)
                        except OSError as ex:
                            self._err(e.path, ex)
                            continue
                        if IS_WIN:
                            if st.st_file_attributes & FA_CLOUD:
                                self.cloud_files += 1
                                self.cloud_bytes += st.st_size
                                continue
                        elif st.st_nlink > 1:
                            ino = (st.st_dev, st.st_ino)
                            if ino in self.seen_ino:
                                continue
                            self.seen_ino.add(ino)
                        size = file_size(st)
                        m = min(max(int(st.st_mtime), 0), now)
                        a = min(max(int(st.st_atime), 0), now)
                        self.n_files += 1
                        self.n_bytes += size
                        if spec is not None:
                            spec["bytes"] += size
                            spec["files"] += 1
                            if m > spec["m"]:
                                spec["m"] = m
                            if a > spec["a"]:
                                spec["a"] = a
                        name = e.name
                        root_sys = is_drive_root and name.lower() in SYS_ROOT_FILES
                        if size >= min_file and not measure:
                            if dir_cat is None:
                                dir_cat = classify(cpath)
                            self._push(self.files, self.max_files,
                                       [clean(e.path), size, m, a, file_cat(dir_cat, name, root_sys), sp], size, "b")
                        if (self.n_files & 1023) == 0:
                            self._tick()
                        if root_sys:
                            continue
                        nbytes += size
                        nfiles += 1
                        if m > mx_m:
                            mx_m = m
                        if a > mx_a:
                            mx_a = a
                        dot = name.rfind(".")
                        ext = name[dot + 1:].lower() if 0 < dot < len(name) - 1 and len(name) - dot <= 10 else ""
                        exts[ext] = exts.get(ext, 0) + size
                        if len(top) < 5:
                            heapq.heappush(top, (size, name, m))
                        elif size > top[0][0]:
                            heapq.heapreplace(top, (size, name, m))
                if not measure and nfiles and nbytes >= min_folder:
                    if dir_cat is None:
                        dir_cat = classify(cpath)
                    ex_top = sorted(exts.items(), key=lambda kv: -kv[1])[:4]
                    tops = sorted(top, reverse=True)
                    rec = [cpath, 1 if has_sub else 0, nbytes, nfiles, mx_m, mx_a, dir_cat, sp,
                           [[k, v] for k, v in ex_top], [[n, s, mm] for s, n, mm in tops]]
                    self._push(self.folders, self.max_folders, rec, nbytes, "f")
                for child in reversed(subdirs):
                    k = key(child)
                    if k in skips:
                        continue
                    stack.append((child, smap.get(k, sp)))
                self._tick()
        except KeyboardInterrupt:
            self.partial = True


# ---------------------------------------------------------------- 리포트 데이터
def build_data(sc, roots, t0, t1, drive_infos, la_disabled):
    folders = [rec for _, _, rec in sorted(sc.folders, key=lambda x: (-x[0], x[1]))]
    files = [rec for _, _, rec in sorted(sc.files, key=lambda x: (-x[0], x[1]))]
    specials = [[s["path"], s["title"], s["action"], s["bytes"], s["files"], s["m"], s["a"], 1 if s["measure"] else 0]
                for s in sc.specials]
    try:
        host = os.environ.get("COMPUTERNAME") or os.uname().nodename
    except Exception:
        host = ""
    meta = {
        "version": VERSION, "scanned_at": int(t1), "started_at": int(t0), "duration": round(t1 - t0, 1),
        "roots": [clean(r) for r in roots], "dirs": sc.n_dirs, "files": sc.n_files, "bytes": sc.n_bytes,
        "errors": sc.errors, "error_samples": sc.error_samples, "cloud_files": sc.cloud_files,
        "cloud_bytes": sc.cloud_bytes, "partial": sc.partial, "lastaccess_disabled": la_disabled,
        "min_folder": sc.min_folder, "min_file": sc.min_file,
        "folders_dropped": sc.folders_dropped, "files_dropped": sc.files_dropped,
        "drives": drive_infos, "sep": "\\" if IS_WIN else "/",
        "platform": "win" if IS_WIN else ("mac" if IS_MAC else "linux"), "host": host,
    }
    return {"meta": meta, "folders": folders, "files": files, "specials": specials}


HTML_TEMPLATE = r"""<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>디스크 정리 리포트</title>
<link rel="icon" href="data:,">
<style>
:root{
  color-scheme: light;
  --page:#f6f6f4; --surface:#ffffff; --surface-2:#f1f1ef; --hover:rgba(11,11,11,0.04);
  --ink:#191919; --ink-2:#666666; --ink-3:#8b8b8b;
  --grid:#e7e7e7; --axis:#c2c2c2; --border:rgba(11,11,11,0.10);
  --accent:#257de0; --accent-ink:#1b64be; --accent-wash:rgba(37,125,224,0.09);
  --cand:#f47230; --used:#c9c9c9; --free:#ececea; --sizebar:#c4c4c4;
  --good:#0aac23; --good-ink:#006c10; --warn:#fbb315; --serious:#f18a59; --crit:#dc3c3d;
  --a0:#84b9f3; --a1:#519ced; --a2:#2370cd; --a3:#1757ac; --a4:#0e3d7e;
  --shadow:0 1px 2px rgba(0,0,0,0.04), 0 4px 16px rgba(0,0,0,0.04);
}
@media (prefers-color-scheme: dark){
  :root{
    color-scheme: dark;
    --page:#0b0b0b; --surface:#191919; --surface-2:#222222; --hover:rgba(255,255,255,0.05);
    --ink:#efefef; --ink-2:#9c9c9c; --ink-3:#7a7a7a;
    --grid:#303030; --axis:#474747; --border:rgba(255,255,255,0.10);
    --accent:#338ced; --accent-ink:#84b9f3; --accent-wash:rgba(51,140,237,0.14);
    --cand:#e76624; --used:#4a4a4a; --free:#2a2a2a; --sizebar:#4f4f4f;
    --good:#0aac23; --good-ink:#53c556;
    --a0:#1757ac; --a1:#2370cd; --a2:#338ced; --a3:#6aabf1; --a4:#b6d5f8;
    --shadow:none;
  }
}
*{box-sizing:border-box}
[hidden]{display:none !important}
html,body{margin:0;padding:0}
body{background:var(--page);color:var(--ink);font:14px/1.5 system-ui,-apple-system,"Segoe UI","Malgun Gothic","Apple SD Gothic Neo",sans-serif;-webkit-font-smoothing:antialiased}
button,input,select{font:inherit;color:inherit}
.wrap{max-width:1320px;margin:0 auto;padding:28px 28px 120px}
h1{font-size:24px;line-height:1.25;margin:0;font-weight:700;letter-spacing:-0.01em}
h2{font-size:16px;margin:0;font-weight:650}
.hint{color:var(--ink-2);font-weight:400;font-size:13px}
.muted{color:var(--ink-2)}
.num{font-variant-numeric:tabular-nums}
code{font-family:ui-monospace,Consolas,"D2Coding",monospace;font-size:12.5px;background:var(--surface-2);border:1px solid var(--border);border-radius:5px;padding:1px 5px}

/* header */
.top{display:flex;justify-content:space-between;align-items:flex-start;gap:24px;flex-wrap:wrap}
.top .sub{color:var(--ink-2);margin-top:6px;font-size:13px}
.status-box{display:flex;flex-direction:column;align-items:flex-end;gap:8px}
.live{display:inline-flex;align-items:center;gap:8px;font-size:13px;color:var(--ink-2);background:var(--surface);border:1px solid var(--border);border-radius:999px;padding:5px 12px}
.live .dot{width:8px;height:8px;border-radius:50%;background:var(--ink-3)}
.live.on .dot{background:var(--good)}
.freed{font-size:13px;color:var(--ink-2);text-align:right}
.freed b{color:var(--good-ink);font-size:15px}
.btn{display:inline-flex;align-items:center;gap:6px;border:1px solid var(--border);background:var(--surface);border-radius:8px;padding:5px 11px;cursor:pointer;font-size:13px;white-space:nowrap}
.btn:hover{background:var(--surface-2)}
.btn.primary{background:var(--accent);border-color:var(--accent);color:#fff}
.btn.primary:hover{filter:brightness(1.07)}
.btn.ghost{border-color:transparent;background:transparent}
.btn.ghost:hover{background:var(--hover)}
.btn svg{width:15px;height:15px;flex:none}
.notes{margin:16px 0 0;padding:0;list-style:none;display:flex;flex-direction:column;gap:4px;font-size:13px;color:var(--ink-2)}
.notes li::before{content:"·";margin-right:6px}

/* drives */
.drives{display:grid;grid-template-columns:repeat(auto-fill,minmax(360px,1fr));gap:12px;margin-top:22px}
.drive{background:var(--surface);border:1px solid var(--border);border-radius:12px;padding:14px 16px;box-shadow:var(--shadow)}
.drive-h{display:flex;justify-content:space-between;align-items:baseline;gap:8px}
.drive-h b{font-size:15px}
.drive-h .muted{font-size:12.5px;white-space:nowrap}
.dbar{display:flex;gap:2px;height:8px;margin:10px 0 8px}
.dbar span{display:block;height:100%;border-radius:4px;min-width:0}
.dleg{display:flex;flex-wrap:wrap;gap:4px 14px;font-size:12.5px;color:var(--ink-2)}
.dleg i{display:inline-block;width:10px;height:10px;border-radius:3px;margin-right:5px;vertical-align:-1px}

/* quick */
section.block{margin-top:30px}
.block-h{display:flex;align-items:baseline;gap:10px;margin-bottom:12px;flex-wrap:wrap}
.quick{display:grid;grid-template-columns:repeat(auto-fill,minmax(270px,1fr));gap:12px}
.qcard{background:var(--surface);border:1px solid var(--border);border-radius:12px;padding:14px 16px;display:flex;flex-direction:column;gap:6px;box-shadow:var(--shadow)}
.qcard .qt{font-weight:600}
.qcard .qv{font-size:26px;font-weight:650;line-height:1.15;letter-spacing:-0.01em}
.qcard .qs{font-size:12.5px;color:var(--ink-2)}
.qcard .qa{font-size:13px;line-height:1.55;flex:1}
.qcard .qa code{cursor:pointer}
.qcard .qf{display:flex;gap:6px;justify-content:flex-end;margin-top:4px}
.qcard.gone{opacity:.55}

/* filters */
.filters{position:sticky;top:0;z-index:20;background:var(--page);margin:30px -28px 0;padding:12px 28px 12px;border-bottom:1px solid var(--border)}
.frow{display:flex;flex-wrap:wrap;align-items:center;gap:10px 18px}
.frow + .frow{margin-top:10px}
.fgroup{display:flex;align-items:center;gap:8px}
.flabel{font-size:12.5px;color:var(--ink-2);white-space:nowrap}
.seg{display:inline-flex;background:var(--surface-2);border-radius:9px;padding:3px;gap:2px;flex-wrap:wrap}
.seg button{border:0;background:transparent;border-radius:7px;padding:4px 10px;cursor:pointer;font-size:13px;color:var(--ink-2);white-space:nowrap}
.seg button:hover{color:var(--ink)}
.seg button.on{background:var(--surface);color:var(--ink);font-weight:600;box-shadow:0 1px 2px rgba(0,0,0,0.08)}
.tabs .seg button{font-size:14px;padding:5px 14px}
.tabs .seg button .c{font-weight:400;color:var(--ink-2);margin-left:4px;font-size:12.5px}
select.sel{border:1px solid var(--border);background:var(--surface);border-radius:8px;padding:5px 8px;font-size:13px}
.search{position:relative;flex:1;min-width:200px;max-width:360px}
.search input{width:100%;border:1px solid var(--border);background:var(--surface);border-radius:8px;padding:6px 10px 6px 32px;font-size:13px}
.search svg{position:absolute;left:10px;top:50%;transform:translateY(-50%);width:15px;height:15px;color:var(--ink-3)}
.chips{display:flex;flex-wrap:wrap;gap:6px}
.chip{display:inline-flex;align-items:center;gap:6px;border:1px solid var(--border);background:var(--surface);border-radius:999px;padding:3px 10px 3px 8px;cursor:pointer;font-size:12.5px;color:var(--ink-2);user-select:none}
.chip .ri{font-size:11px;width:14px;text-align:center;font-weight:700}
.chip .cs{color:var(--ink-3)}
.chip.on{color:var(--ink);border-color:var(--accent);background:var(--accent-wash)}
.chip.off .ri{opacity:.5}
.chip.empty{opacity:.45}
label.chk{display:inline-flex;align-items:center;gap:6px;font-size:12.5px;color:var(--ink-2);cursor:pointer}
.ri.ok{color:var(--good)} .ri.look{color:var(--ink-3)} .ri.care{color:#c98a00} .ri.danger{color:var(--crit)}
@media (prefers-color-scheme: dark){ .ri.care{color:var(--warn)} }

/* summary row */
.sumrow{display:grid;grid-template-columns:minmax(240px,1fr) 2.2fr;gap:12px;margin-top:18px}
.card{background:var(--surface);border:1px solid var(--border);border-radius:12px;padding:16px 18px;box-shadow:var(--shadow);min-width:0}
.card-h{display:flex;align-items:baseline;justify-content:space-between;gap:10px;flex-wrap:wrap;margin-bottom:10px}
.card-h h2{font-size:15px}
.hero .lbl{font-size:13px;color:var(--ink-2)}
.hero .val{font-size:52px;font-weight:650;line-height:1.05;letter-spacing:-0.02em;margin:8px 0 6px}
.hero .s1{font-size:13.5px}
.hero .s2{font-size:12.5px;color:var(--ink-2);margin-top:10px;line-height:1.6}
#ageChart{display:block;width:100%;height:210px;overflow:visible}
#ageChart .slot{cursor:pointer}
#ageChart .slot:hover .hl{fill:var(--hover)}
#ageChart text{font-size:11.5px;fill:var(--ink-2)}
#ageChart text.v{fill:var(--ink);font-weight:600;font-size:12px}

/* treemap */
.treemap{position:relative;width:100%;height:420px;border-radius:8px;overflow:hidden}
.tile{position:absolute;border-radius:4px;overflow:hidden;cursor:pointer;padding:6px 7px;line-height:1.25;transition:filter .12s}
.tile:hover{filter:brightness(1.1) saturate(1.05)}
.tile .tn{font-size:12px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.tile .ts{font-size:11.5px;opacity:.9;white-space:nowrap}
.tile.rest{background:var(--surface-2);color:var(--ink-2);cursor:default}
.tile.rest:hover{filter:none}
.legend{display:flex;align-items:center;gap:10px;margin-top:12px;font-size:12px;color:var(--ink-2);flex-wrap:wrap}
.legend .ramp{display:flex;gap:2px}
.legend .ramp span{width:58px;height:10px;border-radius:3px}
.legend .ramp-l{display:flex;gap:2px}
.legend .ramp-l span{width:58px;font-size:11px;text-align:center;white-space:nowrap}
.empty-state{padding:48px 16px;text-align:center;color:var(--ink-2)}

/* list */
.list-wrap{overflow-x:auto}
table.list{width:100%;border-collapse:collapse;font-size:13.5px}
table.list th{font-weight:500;color:var(--ink-2);font-size:12.5px;text-align:left;padding:8px 10px;border-bottom:1px solid var(--grid);white-space:nowrap;user-select:none}
table.list th.sort{cursor:pointer}
table.list th.sort:hover{color:var(--ink)}
table.list th .ar{font-size:10px;margin-left:3px}
table.list td{padding:9px 10px;border-bottom:1px solid var(--grid);vertical-align:middle}
table.list tr.row{cursor:pointer}
table.list tr.row:hover td{background:var(--hover)}
table.list tr.row.sel td{background:var(--accent-wash)}
table.list tr.row.flash td{animation:flash 1.6s ease}
@keyframes flash{0%,40%{background:var(--accent-wash)}100%{background:transparent}}
.c-chk{width:34px}
.c-size{width:170px}
.c-n{width:80px;text-align:right}
.c-age{width:170px}
.c-ext{width:130px}
.c-cat{width:150px}
.c-act{width:118px;text-align:right;white-space:nowrap}
td.c-n{color:var(--ink-2)}
.nm{font-weight:600;overflow-wrap:anywhere}
.nm .kind{font-weight:400;color:var(--ink-2);font-size:12px;margin-left:6px}
.pp{color:var(--ink-2);font-size:12px;overflow-wrap:anywhere;margin-top:1px}
.sptag{display:inline-block;font-size:11px;color:var(--accent-ink);background:var(--accent-wash);border-radius:4px;padding:0 6px;margin-left:6px;font-weight:500;vertical-align:1px}
.sz{display:flex;flex-direction:column;gap:5px}
.sz b{font-weight:600}
.szbar{height:6px;border-radius:0 3px 3px 0;background:var(--sizebar);min-width:2px}
.agecell{display:flex;align-items:center;gap:8px}
.agedot{width:10px;height:10px;border-radius:3px;flex:none}
.agecell .d{color:var(--ink-2);font-size:12px}
.ext{color:var(--ink-2);font-size:12.5px}
.catchip{display:inline-flex;align-items:center;gap:5px;font-size:12.5px;white-space:nowrap}
.catchip .ri{font-weight:700;font-size:11px;width:12px;text-align:center}
.gonechip{display:inline-flex;align-items:center;gap:4px;font-size:12px;color:var(--good-ink);font-weight:600;margin-left:6px}
tr.row.gone td{opacity:.5}
tr.row.gone .nm{text-decoration:line-through}
tr.detail td{background:var(--surface-2);padding:0}
.det{padding:14px 16px 16px 44px;display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:14px 28px}
.det h4{margin:0 0 6px;font-size:12px;color:var(--ink-2);font-weight:500}
.det .full{grid-column:1/-1}
.det .full code{word-break:break-all;user-select:all;display:inline-block;padding:3px 7px}
.det p{margin:0;font-size:13px;line-height:1.55}
.det table{border-collapse:collapse;width:100%;font-size:12.5px}
.det table td{padding:3px 0;border:0;background:transparent}
.det table td.r{text-align:right;white-space:nowrap;padding-left:12px}
.det .seg2{display:flex;gap:2px;height:8px;margin:4px 0 8px}
.det .seg2 span{height:100%;border-radius:4px;background:var(--sizebar)}
.det .seg2 span:first-child{background:var(--ink-3)}
.more-row{display:flex;justify-content:center;padding:16px 0 4px;gap:10px;align-items:center;color:var(--ink-2);font-size:13px}
input[type=checkbox]{width:16px;height:16px;accent-color:var(--accent);cursor:pointer;margin:0;vertical-align:middle}

/* selection bar, tooltip, toast */
.selbar{position:fixed;left:50%;bottom:20px;transform:translateX(-50%);z-index:40;background:var(--ink);color:var(--surface);border-radius:12px;padding:10px 12px 10px 18px;display:flex;align-items:center;gap:14px;box-shadow:0 8px 30px rgba(0,0,0,0.25);font-size:14px;max-width:calc(100% - 32px);flex-wrap:wrap}
.selbar b{font-size:16px}
.selbar .btn{background:transparent;color:inherit;border-color:rgba(255,255,255,0.25)}
@media (prefers-color-scheme: dark){ .selbar .btn{border-color:rgba(0,0,0,0.25)} }
.selbar .btn:hover{background:rgba(127,127,127,0.18)}
.tip{position:fixed;z-index:60;pointer-events:none;background:var(--surface);color:var(--ink);border:1px solid var(--border);border-radius:10px;padding:10px 12px;font-size:12.5px;box-shadow:0 6px 24px rgba(0,0,0,0.16);max-width:380px;display:none;line-height:1.5}
.tip .tv{font-size:16px;font-weight:650}
.tip .tp{color:var(--ink-2);word-break:break-all;margin-top:2px}
.tip .tr{display:flex;align-items:center;gap:6px;margin-top:4px}
.toast{position:fixed;left:50%;top:18px;transform:translateX(-50%) translateY(-20px);opacity:0;z-index:70;background:var(--ink);color:var(--surface);padding:9px 16px;border-radius:10px;font-size:13.5px;transition:all .2s;pointer-events:none;max-width:90vw;text-align:center}
.toast.show{opacity:1;transform:translateX(-50%) translateY(0)}
.foot{margin-top:28px;font-size:12.5px;color:var(--ink-2);line-height:1.7}

@media (max-width:980px), (max-height:700px){
  .filters{position:static}
}
@media (max-width:980px){
  .sumrow{grid-template-columns:1fr}
  .c-n,.c-ext{display:none}
  .wrap{padding:20px 16px 120px}
  .filters{margin:24px -16px 0;padding:10px 16px}
}
</style>
</head>
<body>
<div class="wrap">
  <header class="top">
    <div>
      <h1>디스크 정리 리포트</h1>
      <div class="sub" id="metaLine"></div>
    </div>
    <div class="status-box">
      <div class="live" id="live"><span class="dot"></span><span id="liveText">오프라인 보기</span></div>
      <div class="freed" id="freed" hidden></div>
    </div>
  </header>
  <ul class="notes" id="notes"></ul>

  <div class="drives" id="drives"></div>

  <section class="block" id="quickSec">
    <div class="block-h"><h2>빠른 정리</h2><span class="hint">정해진 방법으로 비우면 되는 곳이에요. 명령어는 누르면 복사돼요.</span></div>
    <div class="quick" id="quick"></div>
  </section>

  <section class="filters" id="filters">
    <div class="frow">
      <div class="tabs"><div class="seg" id="tabSeg"></div></div>
      <div class="fgroup"><span class="flabel">안 쓴 기간</span><div class="seg" id="ageSeg"></div></div>
      <div class="fgroup"><span class="flabel">크기</span><div class="seg" id="sizeSeg"></div></div>
    </div>
    <div class="frow">
      <div class="fgroup"><span class="flabel">기준</span>
        <select class="sel" id="basis" title="폴더의 '마지막 사용'을 어떤 날짜로 볼지">
          <option value="r">최근 사용일 (수정·접근 중 늦은 날)</option>
          <option value="m">마지막 수정일</option>
          <option value="a">마지막 접근일</option>
        </select>
      </div>
      <div class="search"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg><input id="q" type="search" placeholder="경로·이름 검색 (예: mp4, 카톡, steam)"></div>
      <label class="chk" id="looseWrap"><input type="checkbox" id="loose"> 하위 폴더가 있는 폴더의 낱개 파일도 보기</label>
      <div class="fgroup" id="driveWrap" hidden><span class="flabel">드라이브</span><div class="chips" id="driveChips"></div></div>
    </div>
    <div class="frow">
      <div class="chips" id="catChips"></div>
    </div>
  </section>

  <div class="sumrow">
    <div class="card hero">
      <div class="lbl">조건에 맞는 정리 후보</div>
      <div class="val num" id="heroVal">-</div>
      <div class="s1" id="heroS1"></div>
      <div class="s2" id="heroS2"></div>
    </div>
    <div class="card">
      <div class="card-h"><h2>마지막 사용 시점별 용량</h2><span class="hint">막대를 누르면 그 기간 이상만 보여줘요</span></div>
      <svg id="ageChart" role="img" aria-label="마지막 사용 시점별 용량"></svg>
    </div>
  </div>

  <section class="card" style="margin-top:12px">
    <div class="card-h"><h2>한눈에 보기</h2><span class="hint" id="tmHint">네모 크기 = 용량, 진할수록 오래 안 씀 · 누르면 목록에서 찾아가요</span></div>
    <div class="treemap" id="treemap"></div>
    <div class="legend" id="legend"></div>
  </section>

  <section class="card" style="margin-top:12px">
    <div class="card-h"><h2 id="listTitle">목록</h2><span class="hint">줄을 누르면 자세히 · [열기]는 탐색기에서 해당 위치를 열어요 (지우기는 탐색기에서 직접)</span></div>
    <div class="list-wrap">
      <table class="list">
        <thead><tr id="thead"></tr></thead>
        <tbody id="tbody"></tbody>
      </table>
    </div>
    <div class="more-row" id="moreRow"></div>
  </section>

  <div class="foot" id="foot"></div>
</div>

<div class="selbar" id="selbar" hidden></div>
<div class="tip" id="tip"></div>
<div class="toast" id="toast"></div>

<script>window.__DATA__=/*__DATA__*/null;window.__TOKEN__="%%TOKEN%%";window.__LIVE__=%%LIVE%%;</script>
<script>
(function(){
'use strict';
const D = window.__DATA__;
const TOKEN = window.__TOKEN__;
const LIVE0 = window.__LIVE__ === true;
let live = LIVE0;
const M = D.meta;
const NOW = M.scanned_at;
const DAY = 86400, MB = 1048576, GB = 1073741824;
const SEP = M.sep || '\\';
const $ = id => document.getElementById(id);

const CATS = {
  dl:   {label:'다운로드', risk:'ok', rl:'대체로 안전', tip:'설치 파일·압축 파일이 쌓이기 쉬운 곳이에요. 오래된 건 대부분 지워도 돼요.'},
  cache:{label:'캐시·임시', risk:'ok', rl:'대체로 안전', tip:'앱이 필요하면 다시 만드는 파일이에요. 해당 앱을 끄고 지우면 대체로 안전해요.'},
  me:   {label:'개인 파일', risk:'look', rl:'내용 확인', tip:'직접 만든 사진·문서·프로젝트일 수 있어요. 내용과 백업 여부를 확인하고 정리하세요.'},
  etc:  {label:'일반', risk:'look', rl:'내용 확인', tip:'어떤 파일인지 확인하고 정리하세요.'},
  dev:  {label:'개발 환경', risk:'look', rl:'내용 확인', tip:'패키지·가상환경 같은 개발 도구 파일이에요. 지워도 다시 설치하면 되지만, 쓰는 중인 프로젝트는 주의하세요.'},
  model:{label:'AI 모델', risk:'look', rl:'내용 확인', tip:'내려받은 AI 모델이에요. 지우면 다음에 쓸 때 다시 내려받아요. Ollama 모델은 ollama rm 명령으로 지우세요.'},
  game: {label:'게임', risk:'care', rl:'신중히', tip:'게임은 Steam 같은 런처에서 제거하는 게 안전해요. 세이브 파일은 지우면 복구가 안 될 수 있어요.'},
  vm:   {label:'가상머신·에뮬레이터', risk:'care', rl:'신중히', tip:'가상 디스크를 지우면 그 안의 앱·데이터가 모두 사라져요. 해당 프로그램(LDPlayer, WSL, Docker 등) 안에서 지우는 게 안전해요.'},
  app:  {label:'앱 데이터', risk:'care', rl:'신중히', tip:'프로그램의 설정·저장 데이터일 수 있어요. 어떤 앱 것인지 확인하고, 안 쓰는 앱 것만 정리하세요.'},
  cloud:{label:'클라우드 동기화', risk:'danger', rl:'클라우드에서도 삭제됨', tip:'OneDrive 같은 클라우드와 동기화되는 폴더예요. 여기서 지우면 클라우드에서도 지워져요! PC 공간만 비우려면 오른쪽 클릭 → "공간 확보"를 쓰세요.'},
  prog: {label:'설치된 프로그램', risk:'danger', rl:'앱 제거로 정리', tip:'폴더째 지우지 말고 설정 > 앱 > 설치된 앱에서 제거하세요.'},
  sys:  {label:'시스템', risk:'danger', rl:'지우지 마세요', tip:'Windows가 쓰는 파일이에요. 지우지 마세요.'},
};
const CAT_ORDER = ['dl','cache','me','etc','dev','model','game','vm','app','cloud','prog','sys'];
const RISK_ICON = {ok:'✓', look:'•', care:'!', danger:'✕'};
const BUCKETS = [
  {min:0, max:180, label:'6개월 이내', s:'~6개월'}, {min:180, max:365, label:'6개월–1년', s:'6–12개월'},
  {min:365, max:730, label:'1–2년', s:'1–2년'}, {min:730, max:1095, label:'2–3년', s:'2–3년'},
  {min:1095, max:Infinity, label:'3년 이상', s:'3년+'}
];
const AGE_OPTS = [[0,'전체'],[90,'3개월+'],[180,'6개월+'],[365,'1년+'],[730,'2년+'],[1095,'3년+'],[1825,'5년+']];
function ageOptLabel(v){ const o = AGE_OPTS.find(x => x[0]===v); return o ? o[1] : ''; }
const SIZE_OPTS = [[10*MB,'10MB+'],[50*MB,'50MB+'],[100*MB,'100MB+'],[500*MB,'500MB+'],[GB,'1GB+'],[5*GB,'5GB+']];
const EXT_TYPE = {};
[['동영상','mp4 mkv avi mov wmv flv webm m4v ts mts m2ts 3gp mpg mpeg'],['사진','jpg jpeg png gif bmp heic heif webp tif tiff raw cr2 cr3 nef arw dng psd'],
 ['음악','mp3 wav flac aac m4a ogg wma opus'],['압축','zip rar 7z tar gz tgz bz2 xz egg alz'],['설치 파일','exe msi msix appx apk dmg pkg'],
 ['디스크 이미지','iso img vhd vhdx vdi vmdk qcow2 wim esd'],['문서','pdf doc docx xls xlsx ppt pptx hwp hwpx txt csv'],
 ['AI 모델','safetensors gguf ckpt pth pt onnx h5'],['데이터','db sqlite npy npz parquet pkl json'],['로그','log dmp etl']]
 .forEach(([t,list]) => list.split(' ').forEach(e => EXT_TYPE[e] = t));

/* ---------------- formatting ---------------- */
function fmtSize(n){
  if (n == null) return '-';
  const u = [['TB',1099511627776],['GB',GB],['MB',MB],['KB',1024]];
  for (const [l,d] of u){ if (n >= d){ const v = n/d; return (v < 100 ? v.toFixed(1) : Math.round(v)) + ' ' + l; } }
  return n + ' B';
}
function fmtInt(n){ return (n||0).toLocaleString('ko-KR'); }
function fmtDate(ts){ if (!ts) return '알 수 없음'; const d = new Date(ts*1000); return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0'); }
function rel(days){
  if (days >= 99999) return '알 수 없음';
  if (days < 1) return '오늘';
  if (days < 31) return Math.floor(days)+'일 전';
  const mo = Math.max(1, Math.floor(days/30.44));
  if (mo < 12) return mo+'개월 전';
  const y = Math.floor(mo/12), r = mo%12;
  return r ? `${y}년 ${r}개월 전` : `${y}년 전`;
}
function fmtDur(s){ s = Math.round(s); if (s < 60) return s+'초'; const m = Math.floor(s/60); if (m < 60) return m+'분 '+(s%60)+'초'; return Math.floor(m/60)+'시간 '+(m%60)+'분'; }
function esc(s){ return String(s).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c])); }
function bucketOf(days){ let b = 0; for (let i=0;i<BUCKETS.length;i++) if (days >= BUCKETS[i].min) b = i; return b; }
function extLabel(e){ return e ? e.toUpperCase() : '(확장자 없음)'; }

/* ---------------- items ---------------- */
function splitPath(p){
  let s = p;
  if (s.length > 3 && s.endsWith(SEP)) s = s.slice(0,-1);
  const i = s.lastIndexOf(SEP);
  if (i < 0) return {name:s, parent:''};
  if (SEP === '\\' && i === 2 && s.length === 3) return {name:s, parent:''};
  return {name: s.slice(i+1) || s, parent: s.slice(0, i+1)};
}
const driveRoots = (M.drives||[]).map(d => d.root);
function driveOf(p){
  if (SEP === '\\') return p.slice(0,2).toUpperCase();
  let best = driveRoots[0] || '/';
  for (const r of driveRoots) if (p.startsWith(r) && r.length > best.length) best = r;
  return best;
}
function driveKey(root){ return SEP === '\\' ? root.slice(0,2).toUpperCase() : root; }
const SPECIALS = (D.specials||[]).map((r,i) => ({id:'s'+i, path:r[0], title:r[1], action:r[2], bytes:r[3], n:r[4], m:r[5], a:r[6], measure:!!r[7]}));
const items = [];
(D.folders||[]).forEach((r,i) => { const sp = splitPath(r[0]); items.push({id:'f'+i, type:'folder', path:r[0], kind:r[1], bytes:r[2], n:r[3], m:r[4], a:r[5], cat:r[6], sp:r[7], exts:r[8]||[], top:r[9]||[], name:sp.name, parent:sp.parent, lp:r[0].toLowerCase(), drive:driveOf(r[0])}); });
(D.files||[]).forEach((r,i) => { const sp = splitPath(r[0]); const dot = sp.name.lastIndexOf('.'); items.push({id:'b'+i, type:'file', path:r[0], bytes:r[1], m:r[2], a:r[3], cat:r[4], sp:r[5], n:1, name:sp.name, parent:sp.parent, ext: dot>0 ? sp.name.slice(dot+1).toLowerCase() : '', lp:r[0].toLowerCase(), drive:driveOf(r[0])}); });
const byId = new Map(items.map(it => [it.id, it]));
SPECIALS.forEach(s => byId.set(s.id, s));
const allDrives = [...new Set(items.map(it => it.drive))].sort();
const folderPathSet = new Map(); items.forEach(it => { if (it.type==='folder') folderPathSet.set(it.path.endsWith(SEP)?it.path:it.path+SEP, it.id); });

/* ---------------- state ---------------- */
const S = {
  tab:'folder', age:180, minSize:100*MB, basis:'r', q:'', terms:[],
  cats:new Set(CAT_ORDER.filter(c => c!=='sys' && c!=='prog')), drives:new Set(allDrives), loose:false,
  sort:'bytes', dir:-1, limit:100, expanded:new Set(), selected:new Set(), opened:new Set(), status:{}, drivesNow:null
};
function lastTs(it){ return S.basis==='m' ? it.m : S.basis==='a' ? it.a : Math.max(it.m, it.a); }
function ageDays(it){ const t = lastTs(it); return t > 0 ? Math.max(0, (NOW - t)/DAY) : 99999; }

function pass(it, type, ignore){
  if (it.type !== type) return false;
  if (type === 'folder' && it.kind === 1 && !S.loose) return false;
  if (it.bytes < S.minSize) return false;
  if (ignore !== 'cat' && !S.cats.has(it.cat)) return false;
  if (allDrives.length > 1 && !S.drives.has(it.drive)) return false;
  if (S.terms.length){ for (const t of S.terms) if (!it.lp.includes(t)) return false; }
  if (ignore !== 'age' && ageDays(it) < S.age) return false;
  return true;
}

/* ---------------- tooltip & toast ---------------- */
const tip = $('tip');
function showTip(e, nodes){
  tip.textContent = '';
  nodes.forEach(n => tip.appendChild(n));
  tip.style.display = 'block';
  moveTip(e);
}
function moveTip(e){
  const pad = 14, r = tip.getBoundingClientRect();
  let x = e.clientX + pad, y = e.clientY + pad;
  if (x + r.width > innerWidth - 8) x = e.clientX - r.width - pad;
  if (y + r.height > innerHeight - 8) y = e.clientY - r.height - pad;
  tip.style.left = Math.max(8,x)+'px'; tip.style.top = Math.max(8,y)+'px';
}
function hideTip(){ tip.style.display = 'none'; }
function el(tag, cls, text){ const n = document.createElement(tag); if (cls) n.className = cls; if (text != null) n.textContent = text; return n; }
let toastT;
function toast(msg){ const t = $('toast'); t.textContent = msg; t.classList.add('show'); clearTimeout(toastT); toastT = setTimeout(()=>t.classList.remove('show'), 2600); }
async function copyText(t){
  try { await navigator.clipboard.writeText(t); return true; }
  catch(e){
    const ta = document.createElement('textarea'); ta.value = t; ta.style.position='fixed'; ta.style.opacity='0'; document.body.appendChild(ta); ta.select();
    let ok = false; try { ok = document.execCommand('copy'); } catch(_){}
    ta.remove(); return ok;
  }
}

/* ---------------- server bridge ---------------- */
function setLive(on){
  live = on;
  $('live').classList.toggle('on', on);
  $('liveText').textContent = on ? '연결됨 · [열기]로 탐색기에서 바로 열려요' : '오프라인 보기 · [열기]는 경로 복사로 동작';
}
async function api(path){
  const r = await fetch(path + (path.includes('?') ? '&' : '?') + 't=' + encodeURIComponent(TOKEN), {cache:'no-store'});
  return r.json();
}
async function openItem(id){
  const it = byId.get(id); if (!it) return;
  if (live){
    try {
      const j = await api('/api/open?id=' + encodeURIComponent(id));
      if (j.ok){ S.opened.add(id); toast(it.type==='file' ? '탐색기에서 파일 위치를 열었어요' : '탐색기에서 폴더를 열었어요'); return; }
      if (j.gone){ S.status[id] = {e:false, b:0}; renderAll(); }
      toast(j.error || '열지 못했어요'); return;
    } catch(e){ setLive(false); }
  }
  await copyText(it.path);
  toast('경로를 복사했어요. 탐색기 주소창에 붙여넣으세요');
}
let refreshing = false;
async function refreshStatus(){
  if (!live || refreshing) return;
  refreshing = true;
  try {
    const ids = [...new Set([...S.opened, ...S.selected])].filter(id => !id.startsWith('s')).slice(0, 600);
    if (ids.length){
      const j = await api('/api/status?ids=' + ids.join(','));
      if (j.ok) Object.assign(S.status, j.items);
    }
    const d = await api('/api/drives');
    if (d.ok) S.drivesNow = d.drives;
    for (const id of [...S.selected]){ const it = byId.get(id); if (it && itemState(it)?.gone) S.selected.delete(id); }
    renderAll(true);
  } catch(e){ setLive(false); }
  refreshing = false;
}
function itemState(it){
  const st = S.status[it.id];
  if (!st) return null;
  if (st.e === false) return {gone:true, freed:it.bytes};
  if (st.b != null && st.b < it.bytes * 0.97) return {partial:true, freed:it.bytes - st.b};
  return null;
}

/* ---------------- header / notes / drives / quick ---------------- */
function renderHeader(){
  const d = new Date(NOW*1000);
  const when = `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')} ${String(d.getHours()).padStart(2,'0')}:${String(d.getMinutes()).padStart(2,'0')}`;
  $('metaLine').textContent = `${when} 스캔 · ${M.roots.join(', ')} · 파일 ${fmtInt(M.files)}개 · ${fmtSize(M.bytes)} · ${fmtDur(M.duration)} 걸림` + (M.host ? ` · ${M.host}` : '');
  const notes = [];
  if (M.partial) notes.push('스캔을 중간에 멈춰서 일부만 들어 있어요.');
  if (M.errors) notes.push(`접근 권한이 없어 건너뛴 곳 ${fmtInt(M.errors)}개 (대부분 시스템 폴더예요).`);
  if (M.cloud_files) notes.push(`OneDrive 같은 클라우드의 '온라인 전용' 파일 ${fmtInt(M.cloud_files)}개(${fmtSize(M.cloud_bytes)})는 PC 용량을 차지하지 않아서 뺐어요.`);
  if (M.lastaccess_disabled === true) notes.push("이 PC는 '마지막 접근 시간' 기록이 꺼져 있어서 접근일은 정확하지 않아요. 기준은 '최근 사용일'이나 '마지막 수정일'을 쓰세요.");
  if (M.platform === 'win') notes.push("Windows 폴더는 스캔하지 않았어요. 시스템 파일 정리는 시작 메뉴에서 '디스크 정리'를 실행하세요.");
  if (M.folders_dropped) notes.push(`폴더가 너무 많아 큰 것부터 ${fmtInt(D.folders.length)}개만 담았어요.`);
  const ul = $('notes'); ul.textContent = '';
  notes.forEach(n => ul.appendChild(el('li', null, n)));
}
function renderDrives(list){
  const wrap = $('drives'); wrap.textContent = '';
  const candBy = {};
  list.forEach(it => { if (!itemState(it)?.gone) candBy[it.drive] = (candBy[it.drive]||0) + it.bytes; });
  (M.drives||[]).forEach(d0 => {
    const now = (S.drivesNow||[]).find(x => x.root === d0.root) || d0;
    const k = driveKey(d0.root);
    const cand = Math.min(candBy[k]||0, now.used);
    const card = el('div','drive');
    const h = el('div','drive-h');
    h.appendChild(el('b', null, d0.root));
    h.appendChild(el('span','muted num', `전체 ${fmtSize(now.total)} · ${fmtSize(now.used)} 사용 중`));
    card.appendChild(h);
    const bar = el('div','dbar');
    [[cand,'var(--cand)','정리 후보'],[now.used-cand,'var(--used)','그 외 사용'],[now.free,'var(--free)','남은 공간']].forEach(([v,c,l]) => {
      if (v <= 0) return; const s = el('span'); s.style.flex = v + ' 0 0'; s.style.background = c; s.title = l + ' ' + fmtSize(v); bar.appendChild(s);
    });
    card.appendChild(bar);
    const lg = el('div','dleg');
    [[cand,'var(--cand)','정리 후보 (현재 조건)'],[now.used-cand,'var(--used)','그 외 사용'],[now.free,'var(--free)','남은 공간']].forEach(([v,c,l]) => {
      const s = el('span'); const i = el('i'); i.style.background = c; if (c==='var(--free)') i.style.boxShadow='inset 0 0 0 1px var(--border)'; s.appendChild(i); s.appendChild(document.createTextNode(`${l} ${fmtSize(Math.max(0,v))}`)); lg.appendChild(s);
    });
    card.appendChild(lg);
    wrap.appendChild(card);
  });
  // freed space since scan
  const fr = $('freed');
  if (S.drivesNow){
    let delta = 0;
    (M.drives||[]).forEach(d0 => { const n = S.drivesNow.find(x => x.root === d0.root); if (n) delta += n.free - d0.free; });
    let marked = 0; items.forEach(it => { const st = itemState(it); if (st && (it.type==='folder' || !folderPathSet.has(it.parent))) marked += st.freed; });
    fr.textContent = '';
    fr.hidden = !(delta >= 100*MB || marked > 0);
    if (delta >= 100*MB){ const l1 = el('div'); l1.appendChild(document.createTextNode('스캔 이후 늘어난 여유 공간 ')); l1.appendChild(el('b','num', '+' + fmtSize(delta))); fr.appendChild(l1); }
    if (marked > 0){
      fr.appendChild(el('div', null, `정리됨으로 확인된 항목 ${fmtSize(marked)}`));
      if (delta < marked * 0.5) fr.appendChild(el('div', null, '지운 파일은 휴지통에 있어요. 휴지통을 비워야 공간이 실제로 늘어나요.'));
    }
  }
}
function actionNodes(text){
  const frag = document.createDocumentFragment();
  text.split(/(`[^`]+`)/).forEach(part => {
    if (part.startsWith('`') && part.endsWith('`') && part.length > 2){
      const c = el('code', null, part.slice(1,-1)); c.title = '눌러서 복사';
      c.addEventListener('click', async ev => { ev.stopPropagation(); await copyText(part.slice(1,-1)); toast('명령어를 복사했어요: ' + part.slice(1,-1)); });
      frag.appendChild(c);
    } else frag.appendChild(document.createTextNode(part));
  });
  return frag;
}
function renderQuick(){
  const list = SPECIALS.filter(s => s.bytes >= 20*MB).sort((a,b) => b.bytes - a.bytes);
  $('quickSec').hidden = !list.length;
  const wrap = $('quick'); wrap.textContent = '';
  list.forEach(s => {
    const c = el('div','qcard');
    c.appendChild(el('div','qt', s.title));
    c.appendChild(el('div','qv num', fmtSize(s.bytes)));
    const last = Math.max(s.m, s.a);
    c.appendChild(el('div','qs', `파일 ${fmtInt(s.n)}개` + (last ? ` · 마지막 사용 ${rel((NOW-last)/DAY)}` : '')));
    const a = el('div','qa'); a.appendChild(actionNodes(s.action)); c.appendChild(a);
    const f = el('div','qf');
    const ob = el('button','btn', '열기'); ob.addEventListener('click', () => openItem(s.id));
    const cb = el('button','btn ghost', '경로 복사'); cb.addEventListener('click', async () => { await copyText(s.path); toast('경로를 복사했어요'); });
    f.appendChild(cb); f.appendChild(ob); c.appendChild(f);
    c.title = s.path;
    wrap.appendChild(c);
  });
}

/* ---------------- filters ---------------- */
function segButtons(container, opts, current, onPick){
  container.textContent = '';
  opts.forEach(([v,l]) => { const b = el('button', v===current ? 'on' : '', l); b.addEventListener('click', () => onPick(v)); container.appendChild(b); });
}
function renderFilters(counts){
  const tabSeg = $('tabSeg'); tabSeg.textContent = '';
  [['folder','폴더'],['file','큰 파일']].forEach(([v,l]) => {
    const b = el('button', S.tab===v ? 'on' : '', l); b.appendChild(el('span','c', fmtInt(counts[v])));
    b.addEventListener('click', () => { S.tab = v; S.limit = 100; if (v==='file' && S.minSize < 50*MB) S.minSize = 50*MB; renderAll(); });
    tabSeg.appendChild(b);
  });
  segButtons($('ageSeg'), AGE_OPTS, S.age, v => { S.age = v; S.limit = 100; renderAll(); });
  segButtons($('sizeSeg'), SIZE_OPTS, S.minSize, v => { S.minSize = v; S.limit = 100; renderAll(); });
  $('looseWrap').hidden = S.tab !== 'folder';
}
function renderCatChips(){
  const sums = {}, cnt = {};
  items.forEach(it => { if (pass(it, S.tab, 'cat')){ sums[it.cat] = (sums[it.cat]||0) + it.bytes; cnt[it.cat] = (cnt[it.cat]||0) + 1; } });
  const wrap = $('catChips'); wrap.textContent = '';
  wrap.appendChild(el('span','flabel','분류'));
  CAT_ORDER.forEach(c => {
    const meta = CATS[c]; const on = S.cats.has(c);
    const chip = el('span', 'chip ' + (on ? 'on' : 'off') + (cnt[c] ? '' : ' empty'));
    chip.appendChild(el('span', 'ri ' + meta.risk, RISK_ICON[meta.risk]));
    chip.appendChild(document.createTextNode(meta.label));
    if (cnt[c]) chip.appendChild(el('span','cs num', fmtSize(sums[c])));
    chip.title = meta.rl + ' — ' + meta.tip;
    chip.addEventListener('click', () => { on ? S.cats.delete(c) : S.cats.add(c); S.limit = 100; renderAll(); });
    wrap.appendChild(chip);
  });
  const all = el('button','btn ghost', S.cats.size === CAT_ORDER.length ? '기본값' : '전체 보기');
  all.style.padding = '2px 8px';
  all.addEventListener('click', () => { if (S.cats.size === CAT_ORDER.length) S.cats = new Set(CAT_ORDER.filter(c => c!=='sys' && c!=='prog')); else S.cats = new Set(CAT_ORDER); renderAll(); });
  wrap.appendChild(all);
}
function renderDriveChips(){
  if (allDrives.length < 2) return;
  $('driveWrap').hidden = false;
  const wrap = $('driveChips'); wrap.textContent = '';
  allDrives.forEach(d => {
    const on = S.drives.has(d);
    const chip = el('span', 'chip ' + (on ? 'on' : 'off'), d);
    chip.addEventListener('click', () => { on ? S.drives.delete(d) : S.drives.add(d); if (!S.drives.size) S.drives.add(d); renderAll(); });
    wrap.appendChild(chip);
  });
}

/* ---------------- hero & age chart ---------------- */
function renderHero(list){
  const total = list.reduce((a,it) => a + it.bytes, 0);
  $('heroVal').textContent = fmtSize(total);
  const used = (M.drives||[]).reduce((a,d) => a + d.used, 0);
  const pct = used ? (total/used*100) : 0;
  $('heroS1').textContent = `${S.tab==='folder' ? '폴더' : '파일'} ${fmtInt(list.length)}개` + (used && pct <= 100 ? ` · 사용 중인 공간의 ${pct < 1 && pct > 0 ? pct.toFixed(1) : Math.round(pct)}%` : '');
  const ageTxt = AGE_OPTS.find(o => o[0]===S.age)?.[1] || '';
  const basisTxt = {r:'최근 사용일', m:'수정일', a:'접근일'}[S.basis];
  $('heroS2').textContent = `조건: ${S.age ? basisTxt + ' 기준 ' + ageTxt.replace('+',' 넘게') + ' 안 씀' : '기간 무관'} · ${fmtSize(S.minSize)} 이상 · 분류 ${S.cats.size}개 선택`;
}
function cssVar(n){ return getComputedStyle(document.documentElement).getPropertyValue(n).trim(); }
function lum(hex){
  const m = hex.replace('#',''); if (m.length !== 6) return 0.5;
  const c = [0,2,4].map(i => parseInt(m.slice(i,i+2),16)/255).map(v => v <= 0.03928 ? v/12.92 : Math.pow((v+0.055)/1.055, 2.4));
  return 0.2126*c[0] + 0.7152*c[1] + 0.0722*c[2];
}
function inkOn(hex){ const L = lum(hex); const cw = 1.05/(L+0.05), cb = (L+0.05)/(lum('#0b0b0b')+0.05); return cw >= cb ? '#ffffff' : '#0b0b0b'; }
function ageColors(){ return BUCKETS.map((_,i) => cssVar('--a'+i)); }

function renderAgeChart(baseList){
  const svg = $('ageChart');
  const W = svg.clientWidth || 600, H = 210;
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
  const sums = BUCKETS.map(() => 0), cnts = BUCKETS.map(() => 0);
  baseList.forEach(it => { const b = bucketOf(ageDays(it)); sums[b] += it.bytes; cnts[b]++; });
  const max = Math.max(...sums, 1);
  const top = 24, bottom = 30, left = 4, right = 4;
  const slot = (W - left - right) / BUCKETS.length;
  const bw = Math.min(24, slot * 0.5);
  const ph = H - top - bottom;
  const cols = ageColors();
  const ns = 'http://www.w3.org/2000/svg';
  svg.textContent = '';
  const mk = (t, a) => { const n = document.createElementNS(ns, t); for (const k in a) n.setAttribute(k, a[k]); return n; };
  svg.appendChild(mk('line', {x1:left, x2:W-right, y1:top+ph+0.5, y2:top+ph+0.5, stroke:cssVar('--axis'), 'stroke-width':1}));
  BUCKETS.forEach((b, i) => {
    const g = mk('g', {class:'slot', tabindex:0});
    const x0 = left + i*slot;
    g.appendChild(mk('rect', {class:'hl', x:x0+2, y:0, width:slot-4, height:H, rx:6, fill:'transparent'}));
    const v = sums[i];
    const dim = b.max <= S.age;
    if (v > 0){
      const h = Math.max(2, v/max * ph);
      const x = x0 + (slot - bw)/2, y = top + ph - h, r = Math.min(4, h/2, bw/2);
      const d = `M${x},${top+ph} L${x},${y+r} Q${x},${y} ${x+r},${y} L${x+bw-r},${y} Q${x+bw},${y} ${x+bw},${y+r} L${x+bw},${top+ph} Z`;
      g.appendChild(mk('path', {d, fill:cols[i], opacity: dim ? 0.28 : 1}));
      const t = mk('text', {x:x0+slot/2, y:y-7, 'text-anchor':'middle', class:'v num', opacity: dim ? 0.5 : 1}); t.textContent = fmtSize(v).replace(' ', ''); g.appendChild(t);
    }
    const lt = mk('text', {x:x0+slot/2, y:H-10, 'text-anchor':'middle'}); lt.textContent = slot < 70 ? b.s : b.label; g.appendChild(lt);
    const tipNodes = () => {
      const a = el('div','tv num', fmtSize(v)); const bb = el('div', null, `마지막 사용이 ${b.min ? b.label+' 전' : '최근 6개월 이내'} · ${S.tab==='folder'?'폴더':'파일'} ${fmtInt(cnts[i])}개`);
      const c = el('div','tp', b.min ? `누르면 '${ageOptLabel(b.min)}'만 보기` : `누르면 기간 조건 없이 보기`); return [a,bb,c];
    };
    g.addEventListener('pointerenter', e => showTip(e, tipNodes()));
    g.addEventListener('pointermove', moveTip);
    g.addEventListener('pointerleave', hideTip);
    g.addEventListener('focus', () => { const r = g.getBoundingClientRect(); showTip({clientX:r.left+r.width/2, clientY:r.top+20}, tipNodes()); });
    g.addEventListener('blur', hideTip);
    const pick = () => { S.age = b.min; S.limit = 100; hideTip(); renderAll(); };
    g.addEventListener('click', pick);
    g.addEventListener('keydown', e => { if (e.key==='Enter' || e.key===' '){ e.preventDefault(); pick(); } });
    svg.appendChild(g);
  });
}

/* ---------------- treemap ---------------- */
function worst(row, side){ let s = 0, mx = -Infinity, mn = Infinity; for (const a of row){ s += a; if (a > mx) mx = a; if (a < mn) mn = a; } const s2 = s*s, w2 = side*side; return Math.max(w2*mx/s2, s2/(w2*mn)); }
function squarify(values, x, y, w, h){
  const out = []; const total = values.reduce((a,b) => a+b, 0); if (!total) return out;
  const areas = values.map(v => v * (w*h) / total);
  let i = 0;
  while (i < areas.length){
    const side = Math.min(w, h);
    let row = [areas[i]], j = i + 1, best = worst(row, side);
    while (j < areas.length){ const nr = row.concat(areas[j]); const wv = worst(nr, side); if (wv > best) break; row = nr; best = wv; j++; }
    const sum = row.reduce((a,b) => a+b, 0);
    if (w >= h){ const cw = sum / h; let cy = y; for (const a of row){ const rh = a / cw; out.push([x, cy, cw, rh]); cy += rh; } x += cw; w -= cw; }
    else { const rh = sum / w; let cx = x; for (const a of row){ const cw = a / rh; out.push([cx, y, cw, rh]); cx += cw; } y += rh; h -= rh; }
    i = j;
  }
  return out;
}
function renderTreemap(list){
  const box = $('treemap'); box.textContent = '';
  const W = box.clientWidth || 900;
  const H = Math.round(Math.min(480, Math.max(260, W * 0.42)));
  box.style.height = H + 'px';
  const shown = list.filter(it => !itemState(it)?.gone).sort((a,b) => b.bytes - a.bytes);
  if (!shown.length){ box.style.height = 'auto'; box.appendChild(el('div','empty-state','조건에 맞는 항목이 없어요. 위에서 기간이나 크기 조건을 낮춰 보세요.')); $('legend').textContent=''; return; }
  const N = 150;
  const head = shown.slice(0, N);
  const restN = shown.length - head.length;
  const restB = shown.slice(N).reduce((a,it) => a + it.bytes, 0);
  const vals = head.map(it => it.bytes); if (restN) vals.push(restB);
  const rects = squarify(vals, 0, 0, W, H);
  const cols = ageColors();
  rects.forEach((r, idx) => {
    const [x,y,w,h] = r;
    const t = el('div','tile');
    t.style.left = (x+1)+'px'; t.style.top = (y+1)+'px'; t.style.width = Math.max(0,w-2)+'px'; t.style.height = Math.max(0,h-2)+'px';
    if (idx >= head.length){
      t.classList.add('rest');
      if (w > 70 && h > 34){ t.appendChild(el('div','tn', `그 외 ${fmtInt(restN)}개`)); t.appendChild(el('div','ts num', fmtSize(restB))); }
      t.addEventListener('pointerenter', e => showTip(e, [el('div','tv num', fmtSize(restB)), el('div', null, `작은 항목 ${fmtInt(restN)}개 — 목록에서 볼 수 있어요`)]));
      t.addEventListener('pointermove', moveTip); t.addEventListener('pointerleave', hideTip);
      box.appendChild(t); return;
    }
    const it = head[idx];
    const days = ageDays(it), b = bucketOf(days), bg = cols[b];
    t.style.background = bg; t.style.color = inkOn(bg);
    t.dataset.id = it.id;
    if (w > 54 && h > 20){
      const label = it.type==='folder' && it.kind===1 ? it.name + ' (낱개)' : it.name;
      t.appendChild(el('div','tn', label));
      if (h > 36 && w > 54) t.appendChild(el('div','ts num', fmtSize(it.bytes)));
    }
    t.addEventListener('pointerenter', e => showTip(e, tipFor(it)));
    t.addEventListener('pointermove', moveTip);
    t.addEventListener('pointerleave', hideTip);
    t.addEventListener('click', () => { hideTip(); focusItem(it.id); });
    box.appendChild(t);
  });
  // legend
  const lg = $('legend'); lg.textContent = '';
  lg.appendChild(el('span', null, '마지막 사용'));
  const ramp = el('div','ramp'), labs = el('div');
  labs.style.display = 'flex'; labs.style.flexDirection = 'column'; labs.style.gap = '3px';
  BUCKETS.forEach((bk, i) => { const s = el('span'); s.style.background = cols[i]; s.title = bk.label; ramp.appendChild(s); });
  const rl = el('div','ramp-l'); BUCKETS.forEach(bk => rl.appendChild(el('span', null, bk.s)));
  labs.appendChild(ramp); labs.appendChild(rl); lg.appendChild(labs);
  lg.appendChild(el('span', null, `· 큰 순서로 ${fmtInt(head.length)}개` + (restN ? `, 나머지 ${fmtInt(restN)}개는 회색 칸` : '')));
}
function tipFor(it){
  const out = [el('div','tv num', fmtSize(it.bytes))];
  const nm = el('div', null, (it.type==='folder' && it.kind===1) ? it.name + ' — 하위 폴더를 뺀 낱개 파일들' : it.name); nm.style.fontWeight = '600'; out.push(nm);
  out.push(el('div','tp', it.path));
  const r1 = el('div','tr'); const dot = el('span','agedot'); dot.style.background = ageColors()[bucketOf(ageDays(it))]; r1.appendChild(dot);
  r1.appendChild(document.createTextNode(`마지막 사용 ${rel(ageDays(it))} (${fmtDate(lastTs(it))})`)); out.push(r1);
  const cm = CATS[it.cat] || CATS.etc;
  const r2 = el('div','tr'); r2.appendChild(el('span','ri '+cm.risk, RISK_ICON[cm.risk])); r2.appendChild(document.createTextNode(`${cm.label} · ${cm.rl}`)); out.push(r2);
  if (it.type==='folder') out.push(el('div','tp', `파일 ${fmtInt(it.n)}개`));
  return out;
}

/* ---------------- list ---------------- */
const COLS = [
  {k:'chk', cls:'c-chk', label:''},
  {k:'name', cls:'', label:'이름 · 위치', sort:'name'},
  {k:'size', cls:'c-size', label:'크기', sort:'bytes'},
  {k:'n', cls:'c-n', label:'파일 수', sort:'n'},
  {k:'age', cls:'c-age', label:'마지막 사용', sort:'age'},
  {k:'ext', cls:'c-ext', label:'주요 형식'},
  {k:'cat', cls:'c-cat', label:'분류'},
  {k:'act', cls:'c-act', label:''},
];
function sortList(list){
  const d = S.dir;
  const f = {
    bytes: (a,b) => (a.bytes - b.bytes)*d,
    n: (a,b) => (a.n - b.n)*d || b.bytes - a.bytes,
    age: (a,b) => (ageDays(a) - ageDays(b))*d || b.bytes - a.bytes,
    name: (a,b) => a.name.localeCompare(b.name, 'ko')*d,
  }[S.sort];
  return list.slice().sort(f);
}
function renderHead(){
  const tr = $('thead'); tr.textContent = '';
  COLS.forEach(c => {
    if (c.k==='n' && S.tab==='file') return;
    const th = el('th', c.cls + (c.sort ? ' sort' : ''), c.k==='age' && S.basis!=='r' ? (S.basis==='m' ? '마지막 수정' : '마지막 접근') : c.label);
    if (c.k==='ext' && S.tab==='file') th.textContent = '형식';
    if (c.sort){
      if (S.sort === c.sort) th.appendChild(el('span','ar', S.dir < 0 ? '▼' : '▲'));
      th.addEventListener('click', () => { if (S.sort === c.sort) S.dir = -S.dir; else { S.sort = c.sort; S.dir = c.sort==='name' ? 1 : -1; } renderAll(); });
      if (c.sort==='age') th.title = '누르면 오래된 순 / 최근 순';
    }
    tr.appendChild(th);
  });
}
function extCell(it){
  if (it.type === 'file') return `<span class="ext">${esc(extLabel(it.ext))}</span>`;
  const tot = it.bytes || 1;
  return '<span class="ext">' + it.exts.slice(0,2).map(([e,b]) => `${esc(extLabel(e))} <span class="num">${Math.round(b/tot*100)}%</span>`).join(' · ') + '</span>';
}
function rowHtml(it, maxB){
  const cm = CATS[it.cat] || CATS.etc;
  const st = itemState(it);
  const days = ageDays(it), b = bucketOf(days);
  const sp = it.sp >= 0 && SPECIALS[it.sp] ? `<span class="sptag">${esc(SPECIALS[it.sp].title)}</span>` : '';
  const kind = it.type==='folder' && it.kind===1 ? '<span class="kind">· 이 폴더의 낱개 파일만</span>' : '';
  const gone = st ? (st.gone ? `<span class="gonechip">✓ 정리됨</span>` : `<span class="gonechip">✓ ${esc(fmtSize(st.freed))} 줄어듦</span>`) : '';
  const sel = S.selected.has(it.id);
  const w = Math.max(1, Math.round(it.bytes / maxB * 100));
  let h = `<tr class="row${sel?' sel':''}${st&&st.gone?' gone':''}" data-id="${it.id}">`;
  h += `<td class="c-chk"><input type="checkbox" data-act="sel" ${sel?'checked':''} ${st&&st.gone?'disabled':''} aria-label="선택"></td>`;
  h += `<td><div class="nm">${esc(it.name)}${kind}${gone}</div><div class="pp">${esc(it.parent).replace(/[\\/]/g, '$&<wbr>')}${sp}</div></td>`;
  h += `<td class="c-size"><div class="sz"><b class="num">${esc(fmtSize(it.bytes))}</b><div class="szbar" style="width:${w}%"></div></div></td>`;
  if (S.tab==='folder') h += `<td class="c-n num">${fmtInt(it.n)}</td>`;
  h += `<td class="c-age"><div class="agecell"><span class="agedot" style="background:var(--a${b})"></span><div><div>${esc(rel(days))}</div><div class="d num">${esc(fmtDate(lastTs(it)))}</div></div></div></td>`;
  h += `<td class="c-ext">${extCell(it)}</td>`;
  h += `<td class="c-cat"><span class="catchip" title="${esc(cm.rl+' — '+cm.tip)}"><span class="ri ${cm.risk}">${RISK_ICON[cm.risk]}</span>${esc(cm.label)}</span></td>`;
  h += `<td class="c-act"><button class="btn ghost" data-act="copy" title="경로 복사"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/></svg></button><button class="btn" data-act="open" title="${it.type==='file'?'탐색기에서 파일 위치 열기':'탐색기에서 폴더 열기'}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/></svg>열기</button></td>`;
  h += '</tr>';
  if (S.expanded.has(it.id)) h += detailHtml(it, cm);
  return h;
}
function detailHtml(it, cm){
  const ncol = S.tab==='folder' ? 8 : 7;
  let h = `<tr class="detail" data-for="${it.id}"><td colspan="${ncol}"><div class="det">`;
  h += `<div class="full"><h4>전체 경로</h4><code>${esc(it.path)}</code></div>`;
  h += `<div><h4>분류</h4><p><span class="catchip"><span class="ri ${cm.risk}">${RISK_ICON[cm.risk]}</span><b>${esc(cm.label)}</b>&nbsp;· ${esc(cm.rl)}</span></p><p class="muted" style="margin-top:4px">${esc(cm.tip)}</p>`;
  if (it.sp >= 0 && SPECIALS[it.sp]) h += `<p style="margin-top:8px"><b>${esc(SPECIALS[it.sp].title)}</b>에 속해요 — ${esc(SPECIALS[it.sp].action).replace(/`([^`]+)`/g,'<code>$1</code>')}</p>`;
  if (it.type==='folder' && it.kind===1) h += `<p class="muted" style="margin-top:8px">하위 폴더가 있는 폴더라서, 하위 폴더를 뺀 이 폴더에 바로 들어 있는 파일들만 묶었어요.</p>`;
  h += `</div>`;
  h += `<div><h4>날짜</h4><p>마지막 수정 <b class="num">${esc(fmtDate(it.m))}</b> (${esc(rel(it.m ? (NOW-it.m)/DAY : 99999))})<br>마지막 접근 <b class="num">${esc(fmtDate(it.a))}</b> (${esc(rel(it.a ? (NOW-it.a)/DAY : 99999))})</p>`;
  if (it.type==='folder') h += `<p class="muted" style="margin-top:4px">폴더 안 파일 중 가장 최근 날짜예요.</p>`;
  h += `</div>`;
  if (it.type==='folder'){
    const tot = it.bytes || 1;
    h += `<div><h4>파일 형식</h4><div class="seg2">` + it.exts.map(([e,b]) => `<span style="flex:${b} 0 0" title="${esc(extLabel(e))} ${esc(fmtSize(b))}"></span>`).join('') + (it.bytes - it.exts.reduce((a,x)=>a+x[1],0) > 0 ? `<span style="flex:${it.bytes - it.exts.reduce((a,x)=>a+x[1],0)} 0 0;opacity:.4" title="기타"></span>` : '') + `</div><table>`;
    it.exts.forEach(([e,b]) => { h += `<tr><td>${esc(extLabel(e))} <span class="muted">${esc(EXT_TYPE[e]||'')}</span></td><td class="r num">${esc(fmtSize(b))}</td><td class="r num muted">${Math.round(b/tot*100)}%</td></tr>`; });
    h += `</table></div>`;
    h += `<div><h4>가장 큰 파일</h4><table>`;
    it.top.forEach(([n,b,m]) => { h += `<tr><td style="word-break:break-all">${esc(n)}</td><td class="r num">${esc(fmtSize(b))}</td><td class="r num muted">${esc(fmtDate(m))}</td></tr>`; });
    h += `</table></div>`;
  } else {
    h += `<div><h4>형식</h4><p>${esc(extLabel(it.ext))} ${EXT_TYPE[it.ext] ? '· '+esc(EXT_TYPE[it.ext]) : ''}</p></div>`;
  }
  h += `</div></td></tr>`;
  return h;
}
let currentList = [];
function renderList(list){
  $('listTitle').textContent = S.tab==='folder' ? '폴더 목록' : '큰 파일 목록';
  renderHead();
  const sorted = sortList(list);
  currentList = sorted;
  const tb = $('tbody');
  if (!sorted.length){
    tb.innerHTML = `<tr><td colspan="8"><div class="empty-state">조건에 맞는 항목이 없어요. 위에서 기간이나 크기 조건을 낮춰 보세요.</div></td></tr>`;
    $('moreRow').textContent = ''; return;
  }
  const maxB = Math.max(...sorted.map(it => it.bytes));
  const shown = sorted.slice(0, S.limit);
  tb.innerHTML = shown.map(it => rowHtml(it, maxB)).join('');
  const mr = $('moreRow'); mr.textContent = '';
  mr.appendChild(el('span', null, `${fmtInt(sorted.length)}개 중 ${fmtInt(shown.length)}개 표시`));
  if (shown.length < sorted.length){
    const b = el('button','btn', '100개 더 보기'); b.addEventListener('click', () => { S.limit += 100; renderList(currentListRaw); }); mr.appendChild(b);
    const b2 = el('button','btn ghost', '전부 보기'); b2.addEventListener('click', () => { S.limit = sorted.length; renderList(currentListRaw); }); mr.appendChild(b2);
  }
}
let currentListRaw = [];
$('tbody').addEventListener('click', async e => {
  const tr = e.target.closest('tr.row'); if (!tr) return;
  const id = tr.dataset.id; const act = e.target.closest('[data-act]')?.dataset.act;
  if (act === 'sel'){ e.target.checked ? S.selected.add(id) : S.selected.delete(id); tr.classList.toggle('sel', e.target.checked); renderSelbar(); return; }
  if (act === 'open'){ e.stopPropagation(); openItem(id); return; }
  if (act === 'copy'){ e.stopPropagation(); await copyText(byId.get(id).path); toast('경로를 복사했어요'); return; }
  if (e.target.closest('code')) return;
  S.expanded.has(id) ? S.expanded.delete(id) : S.expanded.add(id);
  renderList(currentListRaw);
});
function focusItem(id){
  const idx = currentList.findIndex(it => it.id === id);
  if (idx < 0) return;
  if (idx >= S.limit) S.limit = idx + 20;
  S.expanded.add(id);
  renderList(currentListRaw);
  const tr = document.querySelector(`tr.row[data-id="${id}"]`);
  if (tr){ tr.scrollIntoView({behavior:'smooth', block:'center'}); tr.classList.remove('flash'); void tr.offsetWidth; tr.classList.add('flash'); }
}

/* ---------------- selection bar ---------------- */
function renderSelbar(){
  const bar = $('selbar');
  const ids = [...S.selected].filter(id => byId.has(id));
  if (!ids.length){ bar.hidden = true; return; }
  const selFolders = new Set(ids.map(id => byId.get(id)).filter(it => it.type==='folder').map(it => it.path.endsWith(SEP) ? it.path : it.path + SEP));
  let total = 0;
  ids.forEach(id => { const it = byId.get(id); if (it.type==='file' && selFolders.has(it.parent)) return; total += it.bytes; });
  bar.hidden = false; bar.textContent = '';
  const t = el('span'); t.appendChild(document.createTextNode(`선택 ${fmtInt(ids.length)}개 · `)); t.appendChild(el('b','num', fmtSize(total))); bar.appendChild(t);
  const c = el('button','btn', '경로 목록 복사');
  c.addEventListener('click', async () => { await copyText(ids.map(id => byId.get(id).path).join('\n')); toast('선택한 경로를 줄마다 하나씩 복사했어요'); });
  const o = el('button','btn', '선택 항목 열기');
  o.title = '탐색기 창을 최대 10개까지 열어요';
  o.addEventListener('click', async () => { const list = ids.slice(0,10); for (const id of list){ await openItem(id); await new Promise(r => setTimeout(r, 250)); } });
  const x = el('button','btn', '선택 해제');
  x.addEventListener('click', () => { S.selected.clear(); renderAll(true); });
  bar.appendChild(c); bar.appendChild(o); bar.appendChild(x);
}

/* ---------------- main render ---------------- */
function renderAll(keepScroll){
  const counts = {folder:0, file:0};
  items.forEach(it => { if (pass(it, it.type)) counts[it.type]++; });
  const list = items.filter(it => pass(it, S.tab));
  const ageBase = items.filter(it => pass(it, S.tab, 'age'));
  currentListRaw = list;
  renderFilters(counts);
  renderCatChips();
  renderDriveChips();
  renderHero(list.filter(it => !itemState(it)?.gone));
  renderAgeChart(ageBase);
  renderTreemap(list);
  renderList(list);
  renderDrives(list);
  renderSelbar();
}

function renderFoot(){
  const f = $('foot'); f.textContent = '';
  const lines = [
    '· 이 리포트는 파일을 지우지 않아요. [열기]로 탐색기를 열어 직접 지우세요. 지운 파일은 휴지통으로 가니, 실수해도 되살릴 수 있어요.',
    "· '최하위 폴더'는 안에 다른 폴더 없이 파일만 있는 폴더예요. 폴더의 '마지막 사용'은 그 안에서 가장 최근에 쓴 파일 날짜라서, 한 파일이라도 최근에 썼으면 최근으로 나와요.",
    `· 리포트에는 ${fmtSize(M.min_folder)} 이상 폴더와 ${fmtSize(M.min_file)} 이상 파일만 담았어요. 지운 뒤에는 프로그램을 다시 실행하면 새로 확인할 수 있어요.`,
  ];
  lines.forEach(l => f.appendChild(el('div', null, l)));
}

/* ---------------- wire up ---------------- */
let qT;
$('q').addEventListener('input', e => { clearTimeout(qT); qT = setTimeout(() => { S.q = e.target.value.trim().toLowerCase(); S.terms = S.q.split(/\s+/).filter(Boolean); S.limit = 100; renderAll(); }, 160); });
$('basis').addEventListener('change', e => { S.basis = e.target.value; renderAll(); });
$('loose').addEventListener('change', e => { S.loose = e.target.checked; S.limit = 100; renderAll(); });
let rzT; new ResizeObserver(() => { clearTimeout(rzT); rzT = setTimeout(() => { renderTreemap(currentListRaw); renderAgeChart(items.filter(it => pass(it, S.tab, 'age'))); }, 120); }).observe($('treemap'));
window.addEventListener('focus', refreshStatus);
document.addEventListener('visibilitychange', () => { if (!document.hidden) refreshStatus(); });
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => renderAll(true));

if (M.lastaccess_disabled === true) { /* keep default 'recent' basis; access-only basis is unreliable */ }
renderHeader();
renderQuick();
renderFoot();
setLive(false);
renderAll();
if (LIVE0 && TOKEN){ api('/api/ping').then(j => setLive(!!j.ok)).catch(() => setLive(false)); }
})();
</script>
</body>
</html>
"""


def render_html(data, token="", live=False):
    j = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    j = j.replace("</", "<\\/").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    page = HTML_TEMPLATE.replace("%%TOKEN%%", token, 1).replace("%%LIVE%%", "true" if live else "false", 1)
    return page.replace("/*__DATA__*/null", j, 1)


def to_bytes(s):
    return s.encode("utf-8", "replace") if isinstance(s, str) else s


# ---------------------------------------------------------------- 로컬 서버 ('폴더 열기' 버튼용)
def open_in_explorer(path, is_file):
    if IS_WIN:
        if is_file:
            subprocess.Popen('explorer /select,"%s"' % path)
        else:
            os.startfile(path)
    elif IS_MAC:
        subprocess.Popen(["open", "-R", path] if is_file else ["open", path])
    else:
        subprocess.Popen(["xdg-open", os.path.dirname(path) if is_file else path],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def current_status(path, is_file, kind):
    p = scan_form(path)
    try:
        if is_file:
            return {"e": True, "b": file_size(os.stat(p))}
        if kind == "special":
            return {"e": os.path.isdir(p)}
        drive_root = IS_WIN and len(path) <= 3
        total = 0
        with os.scandir(p) as it:
            for e in it:
                try:
                    if e.is_file(follow_symlinks=False):
                        if drive_root and e.name.lower() in SYS_ROOT_FILES:
                            continue
                        st = e.stat(follow_symlinks=False)
                        if IS_WIN and st.st_file_attributes & FA_CLOUD:
                            continue
                        total += file_size(st)
                except OSError:
                    pass
        return {"e": True, "b": total}
    except FileNotFoundError:
        return {"e": False, "b": 0}
    except OSError:
        return {"e": True, "b": None}


class Ctx:
    page = b""
    token = ""
    items = {}
    drive_roots = []
    hosts = set()


def make_handler(ctx):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def _send(self, code, body, ctype="application/json; charset=utf-8"):
            body = to_bytes(body)
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            try:
                self.wfile.write(body)
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass

        def _json(self, obj, code=200):
            self._send(code, json.dumps(obj, ensure_ascii=False))

        def do_GET(self):
            if self.headers.get("Host", "") not in ctx.hosts:
                return self._send(403, "forbidden", "text/plain; charset=utf-8")
            u = urlparse(self.path)
            q = parse_qs(u.query)
            if u.path in ("/", "/index.html"):
                return self._send(200, ctx.page, "text/html; charset=utf-8")
            if not u.path.startswith("/api/"):
                return self._send(404, "not found", "text/plain; charset=utf-8")
            if q.get("t", [""])[0] != ctx.token:
                return self._json({"ok": False, "error": "토큰이 맞지 않아요"}, 403)
            if u.path == "/api/ping":
                return self._json({"ok": True})
            if u.path == "/api/open":
                item = ctx.items.get(q.get("id", [""])[0])
                if not item:
                    return self._json({"ok": False, "error": "알 수 없는 항목이에요"}, 404)
                path, is_file, _kind = item
                if not os.path.exists(scan_form(path)):
                    return self._json({"ok": False, "gone": True, "error": "이미 없어요 (지웠거나 옮겨졌어요)"})
                try:
                    open_in_explorer(path, is_file)
                    return self._json({"ok": True})
                except Exception as ex:
                    return self._json({"ok": False, "error": f"열지 못했어요: {ex}"})
            if u.path == "/api/status":
                ids = q.get("ids", [""])[0].split(",")[:600]
                out = {}
                for i in ids:
                    item = ctx.items.get(i)
                    if item:
                        out[i] = current_status(*item)
                return self._json({"ok": True, "items": out})
            if u.path == "/api/drives":
                return self._json({"ok": True, "drives": [d for d in map(drive_usage, ctx.drive_roots) if d]})
            return self._json({"ok": False, "error": "없는 기능이에요"}, 404)
    return Handler


def start_server(page_bytes, token, items, drive_roots):
    ctx = Ctx()
    ctx.page, ctx.token, ctx.items, ctx.drive_roots = page_bytes, token, items, drive_roots
    httpd = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(ctx))
    httpd.daemon_threads = True
    port = httpd.server_address[1]
    ctx.hosts = {f"127.0.0.1:{port}", f"localhost:{port}"}
    return httpd, f"http://127.0.0.1:{port}/"


# ---------------------------------------------------------------- 콘솔 화면
def make_progress():
    tty = sys.stdout.isatty()
    state = {"t": 0.0}

    def show(sc):
        if not tty:
            t = time.monotonic()
            if t - state["t"] > 5:
                state["t"] = t
                print(f"  폴더 {sc.n_dirs:,} · 파일 {sc.n_files:,} · {fmt_size(sc.n_bytes)}", flush=True)
            return
        cols = shutil.get_terminal_size((100, 20)).columns
        head = f"  폴더 {sc.n_dirs:,} · 파일 {sc.n_files:,} · {fmt_size(sc.n_bytes)} | "
        room = cols - 2 - dwidth(head)
        line = head + (fit_tail(clean(sc.cur), room) if room > 12 else "")
        pad = max(0, cols - 2 - dwidth(line))
        try:
            sys.stdout.write("\r" + line + " " * pad)
            sys.stdout.flush()
        except Exception:
            pass
    return show


def normalize_root(r):
    r = r.strip().strip('"').strip("'")
    if IS_WIN and re.fullmatch(r"[A-Za-z]:?\\?", r):
        return r[0].upper() + ":\\"
    return os.path.abspath(os.path.expanduser(r))


def ask_roots():
    options = fixed_drives() if IS_WIN else [HOME, "/"]
    print("  스캔할 수 있는 곳:")
    for i, r in enumerate(options, 1):
        u = drive_usage(r)
        info = f"사용 {fmt_size(u['used'])} / 전체 {fmt_size(u['total'])}" if u else ""
        print(f"    [{i}] {r:<8} {info}")
    print()
    print("  Enter      = " + ("드라이브 전체 스캔 (추천)" if IS_WIN else f"{HOME} 스캔"))
    print("  번호 입력  = 그 드라이브만      예) 1   또는   1,2")
    print("  경로 입력  = 그 폴더만          (폴더를 이 창에 끌어다 놓아도 돼요)")
    while True:
        try:
            s = input("\n  > ").strip()
        except EOFError:
            s = ""
        if not s:
            return options if IS_WIN else [HOME]
        toks = [t for t in re.split(r"[,\s]+", s) if t]
        if toks and all(t.isdigit() for t in toks):
            picked = [options[int(t) - 1] for t in toks if 1 <= int(t) <= len(options)]
            if picked:
                return list(dict.fromkeys(picked))
            print("  번호를 다시 확인해 주세요.")
            continue
        p = normalize_root(s)
        if os.path.isdir(p):
            return [p]
        print(f"  폴더를 찾지 못했어요: {p}")


def choose_out(arg, t):
    name = "디스크정리_리포트_" + datetime.fromtimestamp(t).strftime("%Y%m%d_%H%M") + ".html"
    here = os.path.dirname(os.path.abspath(__file__))
    cands = [arg] if arg else []
    cands += [os.path.join(here, "리포트", name), os.path.join(USERPROFILE, "Desktop", name),
              os.path.join(tempfile.gettempdir(), name)]
    return cands


def pause_exit(code=0):
    if IS_WIN:
        try:
            input("\n  Enter를 누르면 창이 닫혀요...")
        except Exception:
            pass
    sys.exit(code)


def main():
    global APPARENT
    ap = argparse.ArgumentParser(description="크고 오래 안 쓴 폴더·파일 찾기 (아무것도 지우지 않아요)")
    ap.add_argument("paths", nargs="*", help="스캔할 드라이브/폴더 (비우면 물어봐요)")
    ap.add_argument("--all", action="store_true", help="묻지 않고 전체 드라이브 스캔")
    ap.add_argument("--min-folder-mb", type=float, default=10)
    ap.add_argument("--min-file-mb", type=float, default=50)
    ap.add_argument("--no-browser", action="store_true")
    ap.add_argument("--no-server", action="store_true")
    ap.add_argument("--out", help="리포트 저장 경로 (.html)")
    ap.add_argument("--apparent-size", action="store_true", help=argparse.SUPPRESS)
    args = ap.parse_args()
    APPARENT = args.apparent_size

    console_setup()
    print()
    print("  ================================================")
    print("    디스크 정리 도우미  v" + VERSION)
    print("    크고 오래 안 쓴 폴더·파일을 찾아드려요")
    print("  ================================================")
    print("  * 아무것도 지우거나 바꾸지 않아요. 크기와 날짜만 읽어요.")
    print()

    if args.paths:
        roots = [normalize_root(p) for p in args.paths]
        roots = [r for r in roots if os.path.isdir(r)]
        if not roots:
            print("  스캔할 폴더를 찾지 못했어요.")
            pause_exit(1)
    elif args.all:
        roots = fixed_drives() if IS_WIN else [HOME]
    else:
        roots = ask_roots()

    drives = fixed_drives()
    if IS_WIN:
        droots = list(dict.fromkeys(os.path.splitdrive(r)[0].upper() + "\\" for r in roots))
    else:
        droots = list(dict.fromkeys(roots))
    root_keys = [key(r) for r in roots]
    specials = [s for s in build_specials(drives) if any(under(key(s["path"]), rk) for rk in root_keys)]
    skips = build_skips(roots, drives)

    print()
    print("  스캔 대상: " + ", ".join(roots))
    print("  드라이브 크기에 따라 몇 분 걸릴 수 있어요.")
    print("  (중간에 멈추려면 Ctrl+C → 그때까지 찾은 걸로 리포트를 만들어요)")
    print()
    disable_quickedit()

    sc = Scanner(roots, int(args.min_folder_mb * MB), int(args.min_file_mb * MB), specials, skips)
    sc.progress = make_progress()
    t0 = time.time()
    sc.run()
    t1 = time.time()
    if sys.stdout.isatty():
        cols = shutil.get_terminal_size((100, 20)).columns
        sys.stdout.write("\r" + " " * (cols - 2) + "\r")
    print(("  [중간에 멈춤] " if sc.partial else "  [완료] ") +
          f"{fmt_dur(t1 - t0)} · 폴더 {sc.n_dirs:,}개 · 파일 {sc.n_files:,}개 · {fmt_size(sc.n_bytes)}")
    if sc.errors:
        print(f"  접근하지 못한 곳 {sc.errors:,}개 (대부분 시스템 폴더라 괜찮아요)")

    drive_infos = [d for d in map(drive_usage, droots) if d]
    data = build_data(sc, roots, t0, t1, drive_infos, lastaccess_disabled())

    saved = None
    file_html = to_bytes(render_html(data, "", False))
    for c in choose_out(args.out, t1):
        try:
            os.makedirs(os.path.dirname(c) or ".", exist_ok=True)
            with open(c, "wb") as f:
                f.write(file_html)
            saved = c
            break
        except OSError:
            continue
    if saved:
        print(f"  리포트 저장: {saved}")
        print("  (나중에 이 파일을 더블클릭하면 다시 볼 수 있어요)")

    if args.no_server:
        if saved and not args.no_browser:
            webbrowser.open(Path(saved).as_uri())
        pause_exit(0)

    token = secrets.token_urlsafe(16)
    items = {}
    for i, r in enumerate(data["folders"]):
        items[f"f{i}"] = (r[0], False, "loose" if r[1] else "leaf")
    for i, r in enumerate(data["files"]):
        items[f"b{i}"] = (r[0], True, "file")
    for i, s in enumerate(data["specials"]):
        items[f"s{i}"] = (s[0], False, "special")
    httpd, url = start_server(to_bytes(render_html(data, token, True)), token, items, droots)
    print()
    print(f"  브라우저에서 리포트를 열어요: {url}")
    print("  ------------------------------------------------")
    print("  이 창을 열어 두면 리포트의 [열기] 버튼으로 탐색기에서 바로 열 수 있어요.")
    print("  다 보셨으면 이 창을 닫으세요. (또는 Ctrl+C)")
    if not args.no_browser:
        webbrowser.open(url)
    try:
        httpd.serve_forever(poll_interval=0.5)
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()
    print("\n  종료했어요.")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\n  취소했어요.")
    except SystemExit:
        raise
    except Exception:
        import traceback
        traceback.print_exc()
        print("\n  오류가 났어요. 위 내용을 복사해서 알려주시면 고쳐드릴게요.")
        pause_exit(1)
