"""내 PC에만 남는 저장소 (data/music.db, SQLite).

소리 파일은 저장하지 않는다. 곡 정보와 분석한 숫자, 내 취향만 남긴다.
"""

import json
import os
import sqlite3
import struct
import threading
import time

FEATURE_VERSION = 1
FEATURE_BYTES = 1784  # web/js/record.js의 기록 한 줄 크기와 같아야 한다
VIDEO_DAYS = 30  # 유튜브 검색 결과는 30일까지만 보관한다 (YouTube API 정책)

_SCHEMA = """
CREATE TABLE IF NOT EXISTS tracks(key TEXT PRIMARY KEY, json TEXT NOT NULL, added REAL NOT NULL);
CREATE TABLE IF NOT EXISTS features(key TEXT PRIMARY KEY, version INTEGER NOT NULL, data BLOB NOT NULL, added REAL NOT NULL);
CREATE TABLE IF NOT EXISTS videos(key TEXT PRIMARY KEY, json TEXT NOT NULL, fetched REAL NOT NULL);
CREATE TABLE IF NOT EXISTS styles(id TEXT PRIMARY KEY, json TEXT NOT NULL, updated REAL NOT NULL);
CREATE TABLE IF NOT EXISTS settings(name TEXT PRIMARY KEY, value TEXT NOT NULL);
"""


class Store:
    def __init__(self, path):
        folder = os.path.dirname(path)
        if folder:
            os.makedirs(folder, exist_ok=True)
        self._db = sqlite3.connect(path, check_same_thread=False)
        self._lock = threading.RLock()
        with self._lock, self._db:
            self._db.execute("PRAGMA journal_mode=WAL")
            self._db.execute("PRAGMA synchronous=NORMAL")
            self._db.executescript(_SCHEMA)
            self._db.execute("DELETE FROM features WHERE version<>? OR length(data)<>?",
                             (FEATURE_VERSION, FEATURE_BYTES))
            self._db.execute("DELETE FROM videos WHERE fetched<?", (time.time() - VIDEO_DAYS * 86400,))

    def close(self):
        with self._lock:
            self._db.close()

    def _rows(self, sql, args=()):
        with self._lock:
            return self._db.execute(sql, args).fetchall()

    def _write(self, sql, args=()):
        with self._lock, self._db:
            return self._db.execute(sql, args).rowcount

    # ── 분석한 곡 ──
    def save_track(self, track, features):
        if len(features) != FEATURE_BYTES:
            raise ValueError("분석 결과 크기가 맞지 않아요: %d" % len(features))
        now = time.time()
        with self._lock, self._db:
            self._db.execute("INSERT OR REPLACE INTO tracks VALUES(?,?,?)",
                             (track["key"], json.dumps(track, ensure_ascii=False), now))
            self._db.execute("INSERT OR REPLACE INTO features VALUES(?,?,?,?)",
                             (track["key"], FEATURE_VERSION, features, now))

    def library(self, limit=20000):
        """[곡 정보 JSON 길이 4바이트][곡 정보 JSON][4의 배수로 채움][분석 기록 × 곡 수]"""
        rows = self._rows(
            "SELECT t.json, f.data FROM features f JOIN tracks t ON t.key=f.key ORDER BY f.added DESC LIMIT ?",
            (limit,))
        head = ("[" + ",".join(r[0] for r in rows) + "]").encode("utf-8")
        pad = b" " * (-len(head) % 4)
        return struct.pack("<I", len(head) + len(pad)) + head + pad + b"".join(r[1] for r in rows)

    def track(self, key):
        rows = self._rows("SELECT json FROM tracks WHERE key=?", (key,))
        return json.loads(rows[0][0]) if rows else None

    def count(self):
        return self._rows("SELECT COUNT(*) FROM features")[0][0]

    # ── 유튜브 영상 ──
    def video(self, key):
        rows = self._rows("SELECT json, fetched FROM videos WHERE key=?", (key,))
        if not rows or rows[0][1] < time.time() - VIDEO_DAYS * 86400:
            return None
        return json.loads(rows[0][0])

    def videos(self):
        fresh = time.time() - VIDEO_DAYS * 86400
        return {k: json.loads(v) for k, v in self._rows("SELECT key, json FROM videos WHERE fetched>=?", (fresh,))}

    def save_video(self, key, video):
        self._write("INSERT OR REPLACE INTO videos VALUES(?,?,?)",
                    (key, json.dumps(video, ensure_ascii=False), time.time()))

    def forget_video(self, key):
        self._write("DELETE FROM videos WHERE key=?", (key,))

    # ── 내 스타일 ──
    def styles(self):
        return [json.loads(r[0]) for r in self._rows("SELECT json FROM styles ORDER BY updated DESC")]

    def save_style(self, style):
        self._write("INSERT OR REPLACE INTO styles VALUES(?,?,?)",
                    (style["id"], json.dumps(style, ensure_ascii=False), time.time()))

    def delete_style(self, style_id):
        return self._write("DELETE FROM styles WHERE id=?", (style_id,))

    # ── 설정 ──
    def setting(self, name, default=None):
        rows = self._rows("SELECT value FROM settings WHERE name=?", (name,))
        return rows[0][0] if rows else default

    def set_setting(self, name, value):
        if value in (None, ""):
            self._write("DELETE FROM settings WHERE name=?", (name,))
        else:
            self._write("INSERT OR REPLACE INTO settings VALUES(?,?)", (name, value))
