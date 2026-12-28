from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread
from subprocess import run


class Video(BaseHTTPRequestHandler):
    def do_GET(self):
        assert self.headers["X-Plex-Token"] == "fixture"
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "/")
            self.end_headers()
            return
        start, end = map(int, self.headers["Range"][6:].split("-"))
        self.send_response(206)
        self.send_header("Content-Range", f"bytes {start}-{end}/3000000")
        self.end_headers()
        self.wfile.write((b"\x01" if start < 100 else b"\x02") * (end - start + 1))


with HTTPServer(("127.0.0.1", 0), Video) as server:
    Thread(target=server.serve_forever, daemon=True).start()
    run(["build/stream-test", f"http://127.0.0.1:{server.server_port}/"], check=True, timeout=30)
    server.shutdown()
