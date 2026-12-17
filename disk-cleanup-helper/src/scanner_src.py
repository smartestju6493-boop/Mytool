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


HTML_TEMPLATE = r"""__TEMPLATE__"""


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
