# SPDX-License-Identifier: AGPL-3.0-only
"""Essais de bout en bout : vrai serveur, faux téléphone. Aucune dépendance, aucun SMS envoyé."""
import json, os, subprocess, sys, tempfile, time, urllib.error, urllib.request
HERE = os.path.dirname(os.path.abspath(__file__)); URL = "http://127.0.0.1:8985"; ADMIN = "a" * 20; SEND = "s" * 40
ok = ko = 0


def check(name, test, more=""):
    global ok, ko
    if test: ok += 1
    else: ko += 1; print("ECHEC", name, more)


def call(path, data=None, token=ADMIN, raw=None):
    body = raw if raw is not None else json.dumps(data).encode() if data is not None else None
    q = urllib.request.Request(URL + path, body, {"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(q, timeout=5) as r: return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read())


with tempfile.TemporaryDirectory() as d:
    p = subprocess.Popen([sys.executable, HERE + "/../server.py"], stdout=subprocess.DEVNULL, env={**os.environ, "SMS_DB": d + "/t.sqlite", "SMS_ADMIN": ADMIN, "SMS_SEND_KEY": SEND, "SMS_HOURLY_LIMIT": "5", "PORT": "8985"})
    try:
        for _ in range(50):
            try: urllib.request.urlopen(URL + "/health"); break
            except OSError: time.sleep(.1)
        with urllib.request.urlopen(URL + "/") as r: check("page", b"NELVIS SMS" in r.read() and "script-src 'self'" in r.headers["Content-Security-Policy"])
        check("sans code", call("/api/messages", token="")[0] == 401 and call("/api/devices", token=SEND)[0] == 401)
        check("téléphone inconnu", call("/api/device/claim", {}, "x" * 43)[0] == 401)
        # connexion
        s, a = call("/api/pair/start", {"number": "+33 1 99 00 12 34"}, "")
        check("code", s == 200 and len(a["code"]) == 6)
        check("en attente", call("/api/pair/status", {"poll": a["poll"]}, "")[1] == {"state": "pending"})
        check("visible sur la page", call("/api/pairings")[1]["pairings"][0]["code"] == a["code"])
        check("validation réservée", call("/api/pairings/confirm", {"code": a["code"]}, SEND)[0] == 401)
        check("validé", call("/api/pairings/confirm", {"code": a["code"]})[1] == {"ok": True})
        t = call("/api/pair/status", {"poll": a["poll"]}, "")[1]["token"]
        check("jeton donné une seule fois", len(t) == 43 and "token" not in call("/api/pair/status", {"poll": a["poll"]}, "")[1])
        check("jeton absent de la liste", t[:8] != call("/api/devices")[1]["devices"][0]["ref"])
        # envoi
        sms = {"key": "cmd-1", "number": "+33199001234", "message": "Commande prête, à tout de suite"}
        s, m = call("/api/messages", sms, SEND); check("mis en file", s == 200 and m["state"] == "queued")
        check("même clé, un seul SMS", call("/api/messages", sms, SEND)[1]["id"] == m["id"])
        check("même clé, autre texte", call("/api/messages", {**sms, "message": "autre"}, SEND)[0] == 409)
        for bad in ({**sms, "key": "b", "number": "0612"}, {**sms, "key": "b", "message": "x" * 68}, {**sms, "key": "b", "message": " "}, {**sms, "key": "é"}, {"number": 1}):
            check("refusé", call("/api/messages", bad, SEND)[0] == 400, bad)
        check("JSON cassé", call("/api/messages", raw=b"{")[0] == 400 and call("/api/messages", raw=b"[]")[0] == 400)
        got = call("/api/device/claim", {}, t)[1]["sms"]
        check("le téléphone reçoit", got == {"id": m["id"], "number": sms["number"], "message": sms["message"]})
        call("/api/messages", {**sms, "key": "cmd-2"}, SEND)
        check("un à la fois", call("/api/device/claim", {}, t)[1]["sms"] is None)
        check("résultat", call("/api/device/result", {"id": m["id"], "state": "sent", "detail": ""}, t)[0] == 200 and call("/api/messages/" + m["id"])[1]["state"] == "sent")
        call("/api/device/result", {"id": m["id"], "state": "delivered", "detail": ""}, t); call("/api/device/result", {"id": m["id"], "state": "sent", "detail": ""}, t)
        check("livré reste livré", call("/api/messages/" + m["id"])[1]["state"] == "delivered")
        check("SMS inconnu", call("/api/device/result", {"id": "z", "state": "sent", "detail": ""}, t)[0] == 404)
        check("suivant", call("/api/device/claim", {}, t)[1]["sms"] is not None)
        for i in range(3): call("/api/messages", {**sms, "key": "l%d" % i}, SEND)
        check("limite horaire", call("/api/messages", {**sms, "key": "trop"}, SEND)[0] == 429)
        # fin
        call("/api/devices/disable", {"ref": call("/api/devices")[1]["devices"][0]["ref"]})
        check("téléphone désactivé", call("/api/device/claim", {}, t)[0] == 401)
        b = call("/api/pair/start", {}, "")[1]; call("/api/pairings/refuse", {"code": b["code"]})
        check("refusé", call("/api/pair/status", {"poll": b["poll"]}, "")[1] == {"state": "refused"})
        codes = [call("/api/messages", token="faux%d" % i)[0] for i in range(25)]
        check("essais de codes freinés", codes[0] == 401 and codes[-1] == 429)
    finally:
        p.terminate(); p.wait()
print("OK", ok, "ECHECS", ko); sys.exit(ko > 0)
