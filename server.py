# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2026-2027 NELVIS ASSURANCES ET CRÉDIT
"""NELVIS SMS : envoie des SMS par une API, avec la carte SIM d'un téléphone Android. Aucune dépendance."""
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
import uuid
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DATABASE = os.getenv("SMS_DB", "sms.sqlite")
ADMIN = os.getenv("SMS_ADMIN", "")          # page web et API
SEND = os.getenv("SMS_SEND_KEY", "")        # facultatif : clé qui peut seulement envoyer
LIMIT = int(os.getenv("SMS_HOURLY_LIMIT", "30"))
TRUST_PROXY = os.getenv("SMS_TRUST_PROXY", "") == "1"   # lire l'adresse du visiteur dans X-Real-IP
PAIR_TTL = 900
CLAIM_TTL = 120
FILES = {"/": ("index.html", "text/html"), "/style.css": ("style.css", "text/css"), "/page.js": ("page.js", "text/javascript")}
CSP = "default-src 'none'; style-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"
HITS = {}


class Problem(Exception):
    def __init__(self, status, message):
        self.status, self.message = status, message


def sha(token):
    return hashlib.sha256(token.encode()).hexdigest()


def database():
    db = sqlite3.connect(DATABASE, timeout=10)
    db.row_factory = sqlite3.Row
    return db


def too_many(key, maximum, seconds):
    now = time.time()
    if len(HITS) > 5000:
        HITS.clear()
    HITS[key] = [t for t in HITS.get(key, []) if t > now - seconds] + [now]
    return len(HITS[key]) > maximum


class Handler(BaseHTTPRequestHandler):
    timeout = 20

    def log_message(self, *_):
        pass

    def reply(self, status, payload, mime="application/json"):
        body = json.dumps(payload, ensure_ascii=False).encode() if mime == "application/json" else payload
        self.send_response(status)
        for name, value in (("Content-Type", mime + "; charset=utf-8"), ("Content-Length", str(len(body))), ("Cache-Control", "no-store"),
                            ("Content-Security-Policy", CSP), ("X-Content-Type-Options", "nosniff"), ("Referrer-Policy", "no-referrer")):
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    def body(self):
        size = self.headers.get("Content-Length", "")
        if not size.isdigit() or not 0 < int(size) <= 8192:
            raise Problem(400, "Taille de la requête invalide.")
        data = json.loads(self.rfile.read(int(size)))
        if not isinstance(data, dict):
            raise Problem(400, "Objet JSON attendu.")
        return data

    def ip(self):
        return TRUST_PROXY and self.headers.get("X-Real-IP") or self.client_address[0]

    def bearer(self):
        value = self.headers.get("Authorization", "")
        return value[7:] if value.startswith("Bearer ") else ""

    def holds(self, secret):
        return bool(secret) and hmac.compare_digest(sha(self.bearer()), sha(secret))

    def do_GET(self):
        self.dispatch()

    do_POST = do_GET

    def dispatch(self):
        try:
            path = self.path.split("?", 1)[0]
            if self.command == "GET" and path in FILES:
                name, mime = FILES[path]
                return self.reply(200, (ROOT / name).read_bytes(), mime)
            if self.command == "GET" and path == "/health":
                return self.reply(200, {"ok": True})
            data = self.body() if self.command == "POST" else {}
            with closing(database()) as db, db:
                if self.command == "POST":
                    db.execute("BEGIN IMMEDIATE")
                result = self.route(db, path, data)
            self.reply(200, result)
        except Problem as error:
            self.reply(error.status, {"error": error.message})
        except (ValueError, UnicodeError):
            self.reply(400, {"error": "Requête invalide."})
        except sqlite3.Error:
            self.reply(503, {"error": "Base temporairement indisponible."})

    def route(self, db, path, data):
        if self.command == "POST" and path == "/api/pair/start":
            return self.pair_start(db, data)
        if self.command == "POST" and path == "/api/pair/status":
            return self.pair_status(db, data)
        if path.startswith("/api/device/"):
            return self.device(db, path, data)
        if self.command == "POST" and path == "/api/messages" and self.holds(SEND):
            return queue(db, data)
        if not self.holds(ADMIN):
            if too_many("admin " + self.ip(), 20, 600):
                raise Problem(429, "Trop d'essais. Réessaie dans dix minutes.")
            raise Problem(401, "Code refusé.")
        return self.admin(db, path, data)

    # ---------- Connexion d'un téléphone ----------
    def pair_start(self, db, data):
        now = int(time.time())
        db.execute("DELETE FROM pairings WHERE created_at<?", (now - 86400,))
        if too_many("pair " + self.ip(), 10, 3600):
            raise Problem(429, "Trop de demandes. Réessaie dans une heure.")
        label = str(data.get("number", "")).replace(" ", "")
        if label and not re.fullmatch(r"\+?[0-9]{6,15}", label):
            raise Problem(400, "Numéro de la puce invalide.")
        code, poll = "%06d" % secrets.randbelow(1000000), secrets.token_urlsafe(32)
        if db.execute("SELECT 1 FROM pairings WHERE code=?", (code,)).fetchone():
            raise Problem(503, "Réessaie.")
        db.execute("INSERT INTO pairings VALUES (?, ?, ?, 'pending', '', ?)", (code, sha(poll), label, now))
        return {"code": code, "poll": poll, "expires_in": PAIR_TTL}

    def pair_status(self, db, data):
        key = sha(str(data.get("poll", "")))
        row = db.execute("SELECT * FROM pairings WHERE poll=?", (key,)).fetchone()
        if not row or row["state"] == "pending" and row["created_at"] < time.time() - PAIR_TTL:
            return {"state": "expired"}
        if row["state"] == "ok":
            db.execute("UPDATE pairings SET token='', state='delivered' WHERE poll=?", (key,))
            return {"state": "ok", "token": row["token"], "label": row["label"]}
        return {"state": row["state"]}

    # ---------- Téléphone ----------
    def device(self, db, path, data):
        now, token = int(time.time()), sha(self.bearer())
        if not db.execute("UPDATE devices SET last_seen=? WHERE token=? AND active=1", (now, token)).rowcount:
            raise Problem(401, "Téléphone inconnu.")
        if self.command == "POST" and path == "/api/device/claim":
            if db.execute("SELECT 1 FROM sms WHERE device=? AND state='claimed' AND updated_at>?", (token, now - CLAIM_TTL)).fetchone():
                return {"sms": None}
            row = db.execute("SELECT id, number, message FROM sms WHERE state='queued' ORDER BY rowid LIMIT 1").fetchone()
            if row:
                db.execute("UPDATE sms SET state='claimed', device=?, updated_at=? WHERE id=?", (token, now, row["id"]))
            return {"sms": dict(row) if row else None}
        if self.command == "POST" and path == "/api/device/result":
            identifier, state, detail = (data.get(field, "") for field in ("id", "state", "detail"))
            if not all(isinstance(value, str) for value in (identifier, state, detail)) or state not in ("sent", "failed", "delivered"):
                raise Problem(400, "Statut invalide.")
            row = db.execute("SELECT state FROM sms WHERE id=? AND device=?", (identifier, token)).fetchone()
            if not row:
                raise Problem(404, "SMS introuvable.")
            if state in {"claimed": ("sent", "failed", "delivered"), "sent": ("delivered",)}.get(row["state"], ()):
                db.execute("UPDATE sms SET state=?, detail=?, updated_at=? WHERE id=?", (state, detail[:200], now, identifier))
            return {"ok": True}
        if self.command == "POST" and path == "/api/device/test":
            return queue(db, {"key": "test-" + secrets.token_hex(8), "number": data.get("number"), "message": data.get("message")})
        if self.command == "POST" and path == "/api/device/recent":
            return {"messages": [dict(row) for row in db.execute("SELECT number, state, detail, created_at FROM sms ORDER BY rowid DESC LIMIT 5")]}
        raise Problem(404, "Route inconnue.")

    # ---------- Page web et API ----------
    def admin(self, db, path, data):
        now = int(time.time())
        if self.command == "GET":
            if path == "/api/messages":
                return {"messages": [dict(row) for row in db.execute(
                    "SELECT id, request_key AS key, number, message, state, detail, created_at, updated_at FROM sms ORDER BY rowid DESC LIMIT 100")]}
            if path.startswith("/api/messages/"):
                return message(db, path[14:])
            if path == "/api/devices":
                return {"devices": [dict(row) for row in db.execute(
                    "SELECT substr(token,1,8) AS ref, label, active, created_at, last_seen FROM devices ORDER BY created_at DESC")]}
            if path == "/api/pairings":
                return {"pairings": [dict(row) for row in db.execute(
                    "SELECT code, label, created_at FROM pairings WHERE state='pending' AND created_at>? ORDER BY created_at DESC", (now - PAIR_TTL,))]}
        elif path == "/api/messages":
            return queue(db, data)
        elif path in ("/api/pairings/confirm", "/api/pairings/refuse"):
            row = db.execute("SELECT * FROM pairings WHERE code=? AND state='pending' AND created_at>?", (str(data.get("code", "")), now - PAIR_TTL)).fetchone()
            if not row:
                raise Problem(404, "Demande introuvable ou expirée.")
            if path.endswith("refuse"):
                db.execute("UPDATE pairings SET state='refused' WHERE poll=?", (row["poll"],))
                return {"ok": True}
            token = secrets.token_urlsafe(32)
            db.execute("INSERT INTO devices VALUES (?, ?, 1, ?, 0)", (sha(token), row["label"] or "téléphone", now))
            db.execute("UPDATE pairings SET state='ok', token=? WHERE poll=?", (token, row["poll"]))
            return {"ok": True}
        elif path == "/api/devices/disable":
            db.execute("UPDATE devices SET active=0 WHERE substr(token,1,8)=?", (str(data.get("ref", "")),))
            return {"ok": True}
        raise Problem(404, "Route inconnue.")


def message(db, identifier):
    row = db.execute("SELECT id, request_key AS key, number, message, state, detail, created_at, updated_at FROM sms WHERE id=?", (identifier,)).fetchone()
    if not row:
        raise Problem(404, "SMS introuvable.")
    return dict(row)


def queue(db, data):
    now = int(time.time())
    key, number, text = (data.get(field) for field in ("key", "number", "message"))
    if not all(isinstance(value, str) for value in (key, number, text)) or not re.fullmatch(r"[A-Za-z0-9._:-]{1,100}", key):
        raise Problem(400, "Champs attendus : key (unique pour chaque SMS), number, message.")
    if not re.fullmatch(r"\+[1-9][0-9]{7,14}", number):
        raise Problem(400, "Numéro international attendu, avec le signe +.")
    if not text.strip() or len(text.encode("utf-16-le")) > 134:
        raise Problem(400, "Message de 1 à 67 caractères.")
    row = db.execute("SELECT id, number, message FROM sms WHERE request_key=?", (key,)).fetchone()
    if row:
        if (row["number"], row["message"]) != (number, text):
            raise Problem(409, "Cette clé correspond à un autre SMS.")
        return message(db, row["id"])
    if db.execute("SELECT count(*) FROM sms WHERE created_at>?", (now - 3600,)).fetchone()[0] >= LIMIT:
        raise Problem(429, "Limite horaire atteinte.")
    identifier = str(uuid.uuid4())
    db.execute("INSERT INTO sms VALUES (?, ?, ?, ?, 'queued', '', '', ?, ?)", (identifier, key, number, text, now, now))
    return message(db, identifier)


def prepare():
    with closing(database()) as db, db:
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("CREATE TABLE IF NOT EXISTS sms (id TEXT PRIMARY KEY, request_key TEXT UNIQUE NOT NULL, number TEXT NOT NULL, message TEXT NOT NULL, "
                   "state TEXT NOT NULL, detail TEXT NOT NULL, device TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execute("CREATE TABLE IF NOT EXISTS devices (token TEXT PRIMARY KEY, label TEXT NOT NULL, active INTEGER NOT NULL, created_at INTEGER NOT NULL, last_seen INTEGER NOT NULL)")
        db.execute("CREATE TABLE IF NOT EXISTS pairings (code TEXT NOT NULL, poll TEXT PRIMARY KEY, label TEXT NOT NULL, state TEXT NOT NULL, token TEXT NOT NULL, created_at INTEGER NOT NULL)")


if __name__ == "__main__":
    if len(ADMIN) < 16 or SEND and len(SEND) < 32 or SEND == ADMIN or LIMIT < 1:
        raise SystemExit("SMS_ADMIN : 16 caractères ou plus. SMS_SEND_KEY : vide, ou 32 caractères ou plus et différente. SMS_HOURLY_LIMIT : 1 ou plus.")
    os.umask(0o077)
    prepare()
    print("NELVIS SMS", os.getenv("SMS_HOST", "127.0.0.1"), os.getenv("PORT", "8085"), flush=True)
    ThreadingHTTPServer((os.getenv("SMS_HOST", "127.0.0.1"), int(os.getenv("PORT", "8085"))), Handler).serve_forever()
