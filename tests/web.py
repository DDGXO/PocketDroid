"""A little web server for tests/web: a page to sign in with, one that sends people on to an app, and so on. Prints its port."""
import http.server, socketserver, urllib.parse
PAGE = '<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>%s</title><style>body{font:16px sans-serif;margin:24px;background:#eef3fb}input,button{font:inherit;display:block;width:100%%;box-sizing:border-box;padding:12px;margin:8px 0 16px;border:1px solid #9ab;border-radius:8px}button{background:#1f6feb;color:#fff;border:0}a{display:block;margin:20px 0}</style>%s'
FORM = PAGE % ('Masuk', '<h2>Masuk</h2><form method=post action=/masuk><label>Nama<input id=nama name=nama autocomplete=off></label><label>Sandi<input id=sandi name=sandi type=password></label><button id=kirim>Masuk</button></form><a id=app href="/keluar">Kembali ke aplikasi</a><a id=dua href="/dua">Halaman dua</a>')
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def say(s, b, code=200, type='text/html; charset=utf-8', **h):
        b = b.encode(); s.send_response(code); s.send_header('Content-Length', str(len(b)))
        if type: s.send_header('Content-Type', type)
        for k, v in h.items(): s.send_header(k.replace('_', '-'), v)
        s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        p = s.path.split('?')[0]
        if p == '/': s.say(FORM, Set_Cookie='sesi=abc123; Path=/; HttpOnly')
        elif p == '/dua': s.say(PAGE % ('Dua', '<h2>Halaman dua</h2>' + '<p>Baris yang panjang sekali untuk digulir.' * 80))
        elif p == '/keluar': s.say('', 302, Location='app123://authorize?code=42')
        elif p == '/pindah': s.say('', 302, Location='/dua', Set_Cookie='lewat=1; Path=/')
        elif p == '/kepala': s.say(PAGE % ('Kepala', '<pre id=k style="white-space:pre-wrap">%s|%s</pre>' % (s.headers.get('X-PocketDroid', ''), s.headers.get('User-Agent', ''))))
        elif p == '/unduh': s.say('isi', type='application/zip', Content_Disposition='attachment; filename="a.zip"')
        elif p == '/hilang': s.say(PAGE % ('Hilang', 'tidak ada'), 404)
        elif p == '/api': s.say('{"a":1}', type='application/json')
        else: s.say('', 404)
    def do_POST(s):
        q = urllib.parse.parse_qs(s.rfile.read(int(s.headers['Content-Length'])).decode())
        s.say(PAGE % ('Halo', '<h2 id=h>Halo %s, sandi %d huruf</h2><p id=c>%s</p>' % (q.get('nama', [''])[0], len(q.get('sandi', [''])[0]), s.headers.get('Cookie', ''))), Set_Cookie='masuk=ya; Path=/; Max-Age=86400')
    def log_message(s, *a): pass
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True
if __name__ == '__main__': w = S(('127.0.0.1', 0), H); print(w.server_port, flush=True); w.serve_forever()
