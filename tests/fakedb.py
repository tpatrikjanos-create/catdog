# Kis Firebase-utánzat a teszthez: REST + élő adatfolyam, a szülő+gyerek útvonalat ugyanúgy elutasítja, mint az igazi.
import json, threading, queue, sys
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs
store = {}; lock = threading.Lock(); listeners = []
def parts(p): return [x for x in p.strip('/').split('/') if x]
def get(p):
    o = store
    for k in parts(p):
        if not isinstance(o, dict) or k not in o: return None
        o = o[k]
    return o
def setp(p, v):
    global store
    ks = parts(p)
    if not ks: store = v if isinstance(v, dict) else {}; return
    o = store
    for k in ks[:-1]:
        if not isinstance(o.get(k), dict): o[k] = {}
        o = o[k]
    if v is None: o.pop(ks[-1], None)
    else: o[ks[-1]] = v
def notify(p, v):
    for lp, q in list(listeners):
        if (p + '/').startswith(lp.rstrip('/') + '/') or p == lp:
            rel = p[len(lp.rstrip('/')):] or '/'
            q.put(('put', {'path': rel if rel.startswith('/') else '/' + rel, 'data': v}))
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def cors(self):
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Methods', 'GET,PUT,PATCH,POST,DELETE,OPTIONS')
        self.send_header('Access-Control-Allow-Headers', '*')
    def path_(self):
        u = urlparse(self.path); p = u.path
        if p.endswith('.json'): p = p[:-5]
        return p, parse_qs(u.query)
    def do_OPTIONS(self):
        self.send_response(204); self.cors(); self.end_headers()
    def body(self):
        n = int(self.headers.get('Content-Length') or 0); return json.loads(self.rfile.read(n) or b'null')
    def reply(self, v, code=200):
        b = json.dumps(v).encode(); self.send_response(code); self.cors()
        self.send_header('Content-Type', 'application/json'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        p, q = self.path_()
        if 'event-stream' in (self.headers.get('Accept') or ''):
            self.send_response(200); self.cors(); self.send_header('Content-Type', 'text/event-stream'); self.end_headers()
            qq = queue.Queue(); listeners.append((p, qq))
            try:
                with lock: v = get(p)
                self.wfile.write(('event: put\ndata: ' + json.dumps({'path': '/', 'data': v}) + '\n\n').encode()); self.wfile.flush()
                while True:
                    try: ev, d = qq.get(timeout=5)
                    except queue.Empty: ev, d = 'keep-alive', None
                    self.wfile.write(('event: ' + ev + '\ndata: ' + json.dumps(d) + '\n\n').encode()); self.wfile.flush()
            except Exception: pass
            finally: listeners.remove((p, qq))
            return
        with lock: v = get(p)
        self.reply(v)
    def do_PUT(self):
        p, q = self.path_(); v = self.body()
        with lock: setp(p, v)
        notify(p, v); self.reply(v)
    def do_PATCH(self):
        p, q = self.path_(); v = self.body()
        ks = list(v)
        if any(b != k and b.startswith(k + '/') for k in ks for b in ks): return self.reply({'error': 'path conflict'}, 400)
        for k, x in v.items():
            full = p.rstrip('/') + '/' + k
            with lock: setp(full, x)
            notify(full, x)
        self.reply(v)
    do_POST = do_PATCH
ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), H).serve_forever()
