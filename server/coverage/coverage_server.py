#!/usr/bin/env python3
"""
Карта покрытия MeshTRX: приём точек ретрансляторов и админка.

Сайт статический, поэтому точки живут не в его сборке, а в файле
coverage.json, который nginx отдаёт как статику, а эта служба переписывает.
Новая точка появляется на карте без пересборки и выкладки сайта.

Откуда приходят точки:
  * админка (/admin/coverage/ на сайте) — руками, сразу на карту;
  * приложение и сам ретранслятор — подписанной заявкой на /api/coverage/submit.

Подпись — ECDSA P-256 / SHA-256, закрытый ключ не покидает устройство. Она
доказывает, что заявку прислал владелец ключа, и только он может потом
двигать или обновлять свою точку. От новых фальшивых точек подпись не
защищает — ключ может сделать кто угодно, — поэтому первая заявка нового
ключа всегда ждёт одобрения в админке.

Слушает только 127.0.0.1. Админские пути nginx закрывает паролем и
дописывает заголовок с общим секретом — без него служба их не выполнит,
даже если запрос придёт к ней в обход nginx.

Только стандартная библиотека и cryptography (есть в системе).
"""

import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import smtplib
import sys
import threading
import time
from datetime import datetime, timezone
from email.message import EmailMessage
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

DATA_DIR = os.environ.get("COVERAGE_DATA", "/var/lib/meshtrx-coverage")
STATE_FILE = os.path.join(DATA_DIR, "state.json")
PUBLIC_FILE = os.path.join(DATA_DIR, "public", "coverage.json")
ADMIN_SECRET = os.environ.get("COVERAGE_ADMIN_SECRET", "")
LISTEN = ("127.0.0.1", int(os.environ.get("COVERAGE_PORT", "8787")))

MAX_BODY = 8 * 1024
MAX_PENDING = 200
CLOCK_SKEW = 15 * 60          # допуск расхождения часов устройства, с
SUBMITS_PER_HOUR = 20         # заявок с одного адреса
ALIVES_PER_HOUR = 60          # «жив» с одного адреса: несколько ретрансляторов
                              # за одним роутером, каждый раз в 15 минут

# Письмо о новой заявке — владельцу проекта с его же ящика mail.ru самому
# себе (как в obd-app/scout). Файл кладёт install.sh, в репозитории его нет:
# {"user": "...@mail.ru", "pass": "<пароль для внешних приложений>", "to": "..."}
MAIL_FILE = os.environ.get("COVERAGE_MAIL", "/etc/meshtrx-coverage/mail.json")
MAILS_PER_DAY = 30            # чтобы поток поддельных заявок не завалил ящик

lock = threading.Lock()
rate: dict[str, list[float]] = {}
mails: list[float] = []


def now_iso() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


# --- хранилище -------------------------------------------------------------

def load_state() -> dict:
    try:
        with open(STATE_FILE, encoding="utf-8") as f:
            st = json.load(f)
    except FileNotFoundError:
        st = {}
    st.setdefault("points", [])
    st.setdefault("pending", [])
    st.setdefault("keys", {})     # отпечаток ключа → {last_ts, point_id | alive_point}
    # Ретрансляторы, приславшие «жив»: отпечаток → {node_id, first_seen,
    # last_seen, fw, point_id}. Админка показывает и непривязанные.
    st.setdefault("repeaters", {})
    return st


def atomic_write(path: str, data: str, mode: int) -> None:
    tmp = f"{path}.tmp{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(data)
    os.chmod(tmp, mode)
    os.replace(tmp, path)


PUBLIC_FIELDS = ("id", "name", "lat", "lon", "height_m", "place",
                 "radius_km", "channel", "added", "updated", "last_seen")


def save_state(st: dict) -> None:
    atomic_write(STATE_FILE, json.dumps(st, ensure_ascii=False, indent=1), 0o600)
    pub = {
        "updated": now_iso(),
        "points": [{k: p.get(k) for k in PUBLIC_FIELDS if p.get(k) is not None}
                   for p in st["points"]],
    }
    atomic_write(PUBLIC_FILE, json.dumps(pub, ensure_ascii=False), 0o644)


# --- проверка полей --------------------------------------------------------

CTRL = re.compile(r"[\x00-\x1f\x7f]")


def text(v, limit: int) -> str:
    if v is None:
        return ""
    if not isinstance(v, str):
        raise ValueError("ожидалась строка")
    return CTRL.sub(" ", v).strip()[:limit]


def number(v, lo: float, hi: float, name: str, optional=False):
    if v in (None, "") and optional:
        return None
    try:
        x = float(v)
    except (TypeError, ValueError):
        raise ValueError(f"{name}: не число")
    if not (lo <= x <= hi):
        raise ValueError(f"{name}: вне диапазона {lo}…{hi}")
    return x


def clean_point(d: dict) -> dict:
    """Поля точки, которые можно задать руками или заявкой."""
    name = text(d.get("name"), 40)
    if not name:
        raise ValueError("нужно название")
    p = {
        "name": name,
        "lat": round(number(d.get("lat"), -90, 90, "широта"), 6),
        "lon": round(number(d.get("lon"), -180, 180, "долгота"), 6),
        "place": text(d.get("place"), 120) or None,
        "node_id": text(d.get("node_id"), 8).upper() or None,
    }
    h = number(d.get("height_m"), -500, 9000, "высота", optional=True)
    p["height_m"] = int(h) if h is not None else None
    r = number(d.get("radius_km"), 0, 100, "радиус", optional=True)
    p["radius_km"] = round(r, 2) if r is not None else None
    ch = number(d.get("channel"), 0, 22, "канал", optional=True)
    p["channel"] = int(ch) if ch is not None else None
    return p


# --- подпись ---------------------------------------------------------------

def canonical(d: dict) -> bytes:
    """Подписываемая строка. Порядок и формат полей — часть протокола:
    приложение и прошивка собирают её так же, байт в байт."""
    def num(v, fmt):
        return "" if v in (None, "") else format(float(v), fmt)
    return "\n".join([
        "meshtrx-coverage-v1",
        str(d.get("kind", "point")),
        str(d.get("node_id", "")).upper(),
        num(d.get("lat"), ".6f"),
        num(d.get("lon"), ".6f"),
        "" if d.get("height_m") in (None, "") else str(int(d["height_m"])),
        str(d.get("name", "")),
        str(d.get("place", "")),
        str(int(d.get("ts", 0))),
        str(d.get("nonce", "")),
    ]).encode("utf-8")


def verify(d: dict) -> str:
    """Проверить подпись, вернуть отпечаток ключа."""
    try:
        der = base64.b64decode(d["pubkey"], validate=True)
        sig = base64.b64decode(d["sig"], validate=True)
        key = serialization.load_der_public_key(der)
    except Exception:
        raise ValueError("ключ или подпись не читаются")
    if not isinstance(key, ec.EllipticCurvePublicKey) or key.curve.name != "secp256r1":
        raise ValueError("нужен ключ P-256")
    try:
        key.verify(sig, canonical(d), ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        raise ValueError("подпись не сходится")
    return hashlib.sha256(der).hexdigest()[:16]


# --- обработчики -----------------------------------------------------------

def notify_new(p: dict) -> None:
    """Письмо «новый ретранслятор ждёт одобрения». В отдельном потоке:
    заявка от приложения не ждёт почтовый сервер, а сбой почты её не ломает."""
    if not os.path.exists(MAIL_FILE):
        return
    t = time.time()
    with lock:
        mails[:] = [x for x in mails if t - x < 86400]
        if len(mails) >= MAILS_PER_DAY:
            return
        mails.append(t)

    def send():
        try:
            with open(MAIL_FILE) as f:
                m = json.load(f)
            lines = [
                f"Название: {p['name']}",
                f"Нода: {p.get('node_id') or '—'}",
                f"Место: {p.get('place') or '—'}",
                f"Высота: {p['height_m']} м" if p.get("height_m") is not None else "Высота: —",
                f"Координаты: {p['lat']}, {p['lon']}",
                f"На карте: https://www.openstreetmap.org/?mlat={p['lat']}&mlon={p['lon']}#map=17/{p['lat']}/{p['lon']}",
                f"Получена: {p['received']}",
                "",
                "Одобрить или отклонить: https://meshtrx.ru/admin/coverage/",
            ]
            msg = EmailMessage()
            msg["From"] = m["user"]
            msg["To"] = m.get("to") or m["user"]
            msg["Subject"] = f"MeshTRX: новый ретранслятор на карту — {p['name']}"
            msg.set_content("\n".join(lines))
            host, port = m.get("host", "smtp.mail.ru"), int(m.get("port", 587))
            if port == 465:
                srv = smtplib.SMTP_SSL(host, port, timeout=20)
            else:
                srv = smtplib.SMTP(host, port, timeout=20)
                srv.starttls()
            with srv:
                srv.login(m["user"], m["pass"])
                srv.send_message(msg)
            print(f"письмо о заявке {p['pid']} отправлено", file=sys.stderr)
        except Exception as e:  # noqa: BLE001 — почта не должна ронять службу
            print(f"письмо о заявке {p.get('pid')} не ушло: {e!r}", file=sys.stderr)

    threading.Thread(target=send, daemon=True).start()


def bind_alive(st: dict, fp: str, point: dict) -> None:
    """Ключ ретранслятора отмечает точку живой. Права менять точку он не
    получает — место задают владелец из приложения или админка."""
    old = point.get("alive_fp")
    if old and old != fp and old in st["repeaters"]:
        st["repeaters"][old].pop("point_id", None)
    point["alive_fp"] = fp
    r = st["repeaters"].setdefault(fp, {})
    r["point_id"] = point["id"]
    if r.get("last_seen"):
        point["last_seen"] = r["last_seen"]


def alive(st: dict, fp: str, k: dict, d: dict) -> tuple[int, dict]:
    """«Жив» от ретранслятора (вызывается под lock)."""
    node = text(d.get("node_id"), 8).upper()
    r = st["repeaters"].setdefault(fp, {"first_seen": now_iso()})
    r.update({"node_id": node, "last_seen": now_iso(),
              "fw": text(d.get("fw"), 16) or None})
    point = next((p for p in st["points"] if p.get("alive_fp") == fp), None)
    if point is None and node:
        # Первый «жив» с этим ID ноды: привязываемся к точке, у которой
        # ретранслятор ещё не отзывался. Чужой ключ, назвавшийся тем же ID,
        # может только отмечать точку живой — и админка покажет, какой ключ
        # привязан, и даст перепривязать.
        point = next((p for p in st["points"]
                      if (p.get("node_id") or "").upper() == node and not p.get("alive_fp")), None)
        if point is not None:
            bind_alive(st, fp, point)
    if point is None:
        save_state(st)
        return 202, {"status": "not_registered"}
    point["last_seen"] = r["last_seen"]
    save_state(st)
    return 200, {"status": "alive", "id": point["id"]}


def submit(d: dict, ip: str) -> tuple[int, dict]:
    fp = verify(d)
    ts = int(d.get("ts", 0))
    if abs(ts - time.time()) > CLOCK_SKEW:
        return 400, {"error": "время на устройстве расходится с сервером"}
    kind = d.get("kind", "point")
    if kind not in ("point", "alive"):
        return 400, {"error": "неизвестный вид заявки"}

    with lock:
        st = load_state()
        k = st["keys"].get(fp, {})
        # Повтор перехваченной заявки: время у каждой следующей — больше
        if ts <= k.get("last_ts", 0):
            return 409, {"error": "повтор заявки"}
        k["last_ts"] = ts
        st["keys"][fp] = k

        if kind == "alive":
            return alive(st, fp, k, d)

        point = next((p for p in st["points"] if p.get("id") == k.get("point_id")), None)
        if point is not None:
            # Ключ уже одобрен: владелец обновляет свою точку сам
            upd = clean_point(d)
            for f in ("name", "lat", "lon", "place", "height_m", "node_id"):
                point[f] = upd[f]
            point["updated"] = now_iso()
            save_state(st)
            return 200, {"status": "updated", "id": point["id"]}

        p = clean_point(d)
        if not d.get("consent"):
            return 400, {"error": "нужно согласие на публикацию места"}
        st["pending"] = [x for x in st["pending"] if x.get("key_fp") != fp]
        if len(st["pending"]) >= MAX_PENDING:
            return 503, {"error": "очередь заявок переполнена"}
        p.update({
            "pid": secrets.token_hex(4),
            "key_fp": fp,
            "received": now_iso(),
            "ip_hash": hashlib.sha256(ip.encode()).hexdigest()[:8],
        })
        st["pending"].append(p)
        save_state(st)
    notify_new(p)
    return 202, {"status": "pending"}


def link_known_repeater(st: dict, point: dict) -> None:
    """Ретранслятор с тем же ID уже присылал «жив», а точку добавили только
    сейчас — привязать сразу, не дожидаясь следующего сигнала."""
    node = (point.get("node_id") or "").upper()
    if not node:
        return
    taken = {x.get("alive_fp") for x in st["points"]}
    cands = [(fp, r) for fp, r in st["repeaters"].items()
             if r.get("node_id") == node and fp not in taken]
    if cands:
        fp, _ = max(cands, key=lambda c: c[1].get("last_seen", ""))
        bind_alive(st, fp, point)


def admin(path: str, d: dict) -> tuple[int, dict]:
    with lock:
        st = load_state()
        if path == "state":
            reps = [{"fp": fp, **r} for fp, r in st["repeaters"].items()]
            reps.sort(key=lambda r: r.get("last_seen", ""), reverse=True)
            return 200, {"points": st["points"], "pending": st["pending"], "repeaters": reps}

        if path == "bind":                        # ключ ретранслятора → точка
            fp = text(d.get("fp"), 32)
            pid = text(d.get("id"), 20)
            point = next((x for x in st["points"] if x["id"] == pid), None)
            if fp not in st["repeaters"] or point is None:
                return 404, {"error": "нет такого ретранслятора или точки"}
            for x in st["points"]:
                if x is not point and x.get("alive_fp") == fp:
                    x.pop("alive_fp", None)
            bind_alive(st, fp, point)
            save_state(st)
            return 200, {"status": "bound"}

        if path == "forget":                      # убрать ретранслятор из списка
            fp = text(d.get("fp"), 32)
            if st["repeaters"].pop(fp, None) is None:
                return 404, {"error": "нет такого ретранслятора"}
            for x in st["points"]:
                if x.get("alive_fp") == fp:
                    x.pop("alive_fp", None)
                    x.pop("last_seen", None)
            save_state(st)
            return 200, {"status": "forgotten"}

        if path == "unbind":                      # отвязать ретранслятор от точки
            pid = text(d.get("id"), 20)
            point = next((x for x in st["points"] if x["id"] == pid), None)
            if point is None:
                return 404, {"error": "точки нет"}
            fp = point.pop("alive_fp", None)
            point.pop("last_seen", None)
            if fp in st["repeaters"]:
                st["repeaters"][fp].pop("point_id", None)
            save_state(st)
            return 200, {"status": "unbound"}

        if path == "point":                       # добавить или изменить
            p = clean_point(d)
            pid = text(d.get("id"), 20)
            cur = next((x for x in st["points"] if x["id"] == pid), None) if pid else None
            if cur:
                cur.update(p)
                cur["updated"] = now_iso()
            else:
                p.update({"id": "pt-" + secrets.token_hex(4), "added": now_iso(),
                          "source": "admin"})
                st["points"].append(p)
                cur = p
            if not cur.get("alive_fp"):
                link_known_repeater(st, cur)
            save_state(st)
            return 200, {"point": cur}

        if path == "delete":
            pid = text(d.get("id"), 20)
            before = len(st["points"])
            st["points"] = [x for x in st["points"] if x["id"] != pid]
            for k in st["keys"].values():
                if k.get("point_id") == pid:
                    k.pop("point_id", None)
            for r in st["repeaters"].values():
                if r.get("point_id") == pid:
                    r.pop("point_id", None)
            save_state(st)
            return 200, {"deleted": before - len(st["points"])}

        if path in ("approve", "reject"):
            pid = text(d.get("pid"), 20)
            req = next((x for x in st["pending"] if x["pid"] == pid), None)
            if not req:
                return 404, {"error": "заявки нет"}
            st["pending"].remove(req)
            if path == "approve":
                p = clean_point({**req, **(d.get("overrides") or {})})
                p.update({"id": "pt-" + secrets.token_hex(4), "added": now_iso(),
                          "source": "app"})
                st["points"].append(p)
                st["keys"].setdefault(req["key_fp"], {})["point_id"] = p["id"]
                link_known_repeater(st, p)
            save_state(st)
            return 200, {"status": path}

    return 404, {"error": "нет такого действия"}


class Handler(BaseHTTPRequestHandler):
    server_version = "meshtrx-coverage"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.address_string(), fmt % args))

    def reply(self, code: int, body: dict):
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def body(self) -> dict:
        n = int(self.headers.get("Content-Length") or 0)
        if n > MAX_BODY:
            raise ValueError("слишком большой запрос")
        raw = self.rfile.read(n) if n else b"{}"
        d = json.loads(raw or b"{}")
        if not isinstance(d, dict):
            raise ValueError("ожидался объект JSON")
        return d

    def is_admin(self) -> bool:
        got = self.headers.get("X-Coverage-Admin", "")
        return bool(ADMIN_SECRET) and hmac.compare_digest(got, ADMIN_SECRET)

    def route(self, method: str):
        path = self.path.split("?", 1)[0]
        ip = self.headers.get("X-Real-IP", self.client_address[0])
        try:
            if path == "/api/coverage/submit" and method == "POST":
                d = self.body()
                is_alive = d.get("kind") == "alive"
                bucket = ("a:" if is_alive else "p:") + ip
                hits = [t for t in rate.get(bucket, []) if t > time.time() - 3600]
                if len(hits) >= (ALIVES_PER_HOUR if is_alive else SUBMITS_PER_HOUR):
                    return self.reply(429, {"error": "слишком часто"})
                rate[bucket] = hits + [time.time()]
                return self.reply(*submit(d, ip))
            if path.startswith("/api/coverage/admin/"):
                if not self.is_admin():
                    return self.reply(403, {"error": "нет доступа"})
                action = path[len("/api/coverage/admin/"):]
                if (action == "state") != (method == "GET"):
                    return self.reply(405, {"error": "не тот метод"})
                return self.reply(*admin(action, self.body() if method == "POST" else {}))
            return self.reply(404, {"error": "нет такого адреса"})
        except (ValueError, KeyError, json.JSONDecodeError) as e:
            return self.reply(400, {"error": str(e) or "неверный запрос"})

    def do_GET(self):
        self.route("GET")

    def do_POST(self):
        self.route("POST")


def main():
    os.makedirs(os.path.join(DATA_DIR, "public"), exist_ok=True)
    if not ADMIN_SECRET:
        sys.stderr.write("COVERAGE_ADMIN_SECRET не задан — админка отключена\n")
    with lock:
        if not os.path.exists(PUBLIC_FILE):
            save_state(load_state())
    ThreadingHTTPServer(LISTEN, Handler).serve_forever()


if __name__ == "__main__":
    main()
