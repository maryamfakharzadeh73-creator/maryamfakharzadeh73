import hashlib, hmac, json, os, secrets, sqlite3, threading, time, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB = os.environ.get("PEYK_DB", "peyk.db")
KEY = os.environ.get("KAVENEGAR_KEY")
TEMPLATE = os.environ.get("KAVENEGAR_TEMPLATE", "verify")
LOCK = threading.Lock()
db = sqlite3.connect(DB, check_same_thread=False)
db.executescript("""
CREATE TABLE IF NOT EXISTS otp(phone TEXT PRIMARY KEY, hash TEXT, expires REAL, tries INT, sent REAL);
CREATE TABLE IF NOT EXISTS users(phone TEXT PRIMARY KEY);
CREATE TABLE IF NOT EXISTS sessions(token TEXT PRIMARY KEY, phone TEXT);
CREATE TABLE IF NOT EXISTS messages(id INTEGER PRIMARY KEY, sender TEXT, receiver TEXT, text TEXT, at REAL);
""")
ip_hits = {}

class Err(Exception):
    def __init__(self, code, msg): self.code, self.msg = code, msg

def phone_of(v):
    s = str(v).translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")).replace(" ", "")
    for p in ("+98", "0098"):
        if s.startswith(p): s = "0" + s[len(p):]
    if not (len(s) == 11 and s.startswith("09") and s.isascii() and s.isdigit()):
        raise Err(400, "شماره موبایل درست نیست")
    return s

def digest(phone, code): return hashlib.sha256(f"{phone}:{code}".encode()).hexdigest()

def send_sms(phone, code):
    if not KEY:
        print(f"[TEST] code for {phone}: {code}", flush=True)
        return
    q = urllib.parse.urlencode({"receptor": phone, "token": code, "template": TEMPLATE})
    urllib.request.urlopen(f"https://api.kavenegar.com/v1/{KEY}/verify/lookup.json?{q}", timeout=10).read()

def request_code(body, ip):
    phone, now = phone_of(body.get("phone", "")), time.time()
    with LOCK:
        hits = [t for t in ip_hits.get(ip, []) if now - t < 3600]
        if len(hits) >= 10: raise Err(429, "درخواست‌ها زیاد است؛ بعداً تلاش کنید")
        row = db.execute("SELECT sent FROM otp WHERE phone=?", (phone,)).fetchone()
        if row and now - row[0] < 90: raise Err(429, "کمی صبر کنید و دوباره تلاش کنید")
        ip_hits[ip] = hits + [now]
        code = f"{secrets.randbelow(100000):05d}"
        db.execute("REPLACE INTO otp VALUES(?,?,?,0,?)", (phone, digest(phone, code), now + 120, now))
        db.commit()
    try:
        send_sms(phone, code)
    except Exception:
        raise Err(502, "ارسال پیامک ناموفق بود")
    return {"ok": True}

def verify(body):
    phone, code = phone_of(body.get("phone", "")), str(body.get("code", "")).strip()
    code = code.translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹", "0123456789"))
    with LOCK:
        row = db.execute("SELECT hash,expires,tries FROM otp WHERE phone=?", (phone,)).fetchone()
        if not row or time.time() > row[1] or row[2] >= 5: raise Err(400, "کد منقضی شده است")
        if not hmac.compare_digest(row[0], digest(phone, code)):
            db.execute("UPDATE otp SET tries=tries+1 WHERE phone=?", (phone,)); db.commit()
            raise Err(400, "کد اشتباه است")
        token = secrets.token_urlsafe(32)
        db.execute("UPDATE otp SET expires=0 WHERE phone=?", (phone,))
        db.execute("INSERT OR IGNORE INTO users VALUES(?)", (phone,))
        db.execute("INSERT INTO sessions VALUES(?,?)", (token, phone))
        db.commit()
    return {"token": token, "phone": phone}

class H(BaseHTTPRequestHandler):
    timeout = 20

    def reply(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def me(self):
        token = self.headers.get("Authorization", "").removeprefix("Bearer ")
        with LOCK:
            row = db.execute("SELECT phone FROM sessions WHERE token=?", (token,)).fetchone()
        if not row: raise Err(401, "دوباره وارد شوید")
        return row[0]

    def route(self, method):
        url = urllib.parse.urlparse(self.path)
        query = dict(urllib.parse.parse_qsl(url.query))
        body = {}
        if method == "POST":
            size = int(self.headers.get("Content-Length", 0))
            if not 0 <= size <= 20000: raise Err(413, "پیام خیلی بزرگ است")
            body = json.loads(self.rfile.read(size) or b"{}")
            if not isinstance(body, dict): raise Err(400, "درخواست نادرست")
        route = (method, url.path)
        if route == ("POST", "/code"): return request_code(body, self.client_address[0])
        if route == ("POST", "/verify"): return verify(body)
        me = self.me()
        with LOCK:
            if route == ("GET", "/chats"):
                rows = db.execute("""SELECT CASE WHEN sender=? THEN receiver ELSE sender END AS peer, text, MAX(id)
                    FROM messages WHERE sender=? OR receiver=? GROUP BY peer ORDER BY MAX(id) DESC""", (me, me, me))
                return {"chats": [{"phone": r[0], "last": r[1]} for r in rows]}
            if route == ("GET", "/messages"):
                peer = phone_of(query.get("peer", ""))
                rows = db.execute("""SELECT id,sender,text FROM messages WHERE id>? AND
                    ((sender=? AND receiver=?) OR (sender=? AND receiver=?)) ORDER BY id LIMIT 200""",
                    (int(query.get("after", 0)), me, peer, peer, me))
                return {"messages": [{"id": r[0], "mine": r[1] == me, "text": r[2]} for r in rows]}
            if route == ("POST", "/send"):
                peer, text = phone_of(body.get("to", "")), str(body.get("text", "")).strip()[:4000]
                if not text: raise Err(400, "پیام خالی است")
                if not db.execute("SELECT 1 FROM users WHERE phone=?", (peer,)).fetchone():
                    raise Err(404, "این شماره هنوز عضو نیست")
                db.execute("INSERT INTO messages(sender,receiver,text,at) VALUES(?,?,?,?)", (me, peer, text, time.time()))
                db.commit()
                return {"ok": True}
        raise Err(404, "پیدا نشد")

    def handle_any(self, method):
        try: self.reply(200, self.route(method))
        except Err as e: self.reply(e.code, {"error": e.msg})
        except ValueError: self.reply(400, {"error": "درخواست نادرست"})

    def do_GET(self): self.handle_any("GET")
    def do_POST(self): self.handle_any("POST")

if __name__ == "__main__":
    port = int(os.environ.get("PORT", 8000))
    print("listening on", port, flush=True)
    ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()
