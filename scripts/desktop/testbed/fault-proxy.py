"""HTTP proxy in front of the RomM testbed that breaks save transfers on demand.

usage: fault-proxy.py <listen-port> <upstream-port> <mode-file> <log-file>

The mode file holds one word, read again for every request:
  ok            pass everything through
  upload-lost   a save upload is read halfway and the connection dropped; the server never sees it
  upload-deaf   a save upload reaches the server, and the connection drops before the answer
  download-cut  a save download stops halfway through its body
"""
import http.client
import pathlib
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LISTEN, UPSTREAM = int(sys.argv[1]), int(sys.argv[2])
MODE, LOG = pathlib.Path(sys.argv[3]), pathlib.Path(sys.argv[4])
HOP = {"connection", "keep-alive", "transfer-encoding", "upgrade", "proxy-connection"}
UPLOAD = re.compile(r"^/api/saves(/\d+)?(\?|$)")
DOWNLOAD = re.compile(r"^/api/saves/\d+/content|^/api/raw/assets/.*saves")
lock = threading.Lock()


def log(line):
    with lock, LOG.open("a") as f:
        f.write(f"{time.strftime('%H:%M:%S')} {line}\n")


class Proxy(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def drop(self, why):
        log(f"CUT {why} {self.command} {self.path[:120]}")
        self.close_connection = True
        self.connection.shutdown(2)

    def relay(self):
        mode = MODE.read_text().strip() if MODE.exists() else "ok"
        length = int(self.headers.get("Content-Length") or 0)
        upload = self.command in ("POST", "PUT") and UPLOAD.match(self.path)
        if upload and mode == "upload-lost":
            self.rfile.read(length // 2)
            return self.drop("before the server saw it")
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            body = b""
            while size := int(self.rfile.readline().split(b";")[0], 16):
                body += self.rfile.read(size)
                self.rfile.readline()
            self.rfile.readline()
        else:
            body = self.rfile.read(length) if length else None
        headers = {k: v for k, v in self.headers.items() if k.lower() not in HOP}
        if body is not None:
            headers["Content-Length"] = str(len(body))
        upstream = http.client.HTTPConnection("127.0.0.1", UPSTREAM, timeout=120)
        upstream.request(self.command, self.path, body=body, headers=headers)
        answer = upstream.getresponse()
        data = answer.read()
        log(f"{answer.status} {self.command} {self.path[:160]} in={len(body or b'')} out={len(data)}")
        if upload and mode == "upload-deaf":
            return self.drop(f"after the server answered {answer.status}")
        self.send_response(answer.status)
        for k, v in answer.getheaders():
            if k.lower() not in HOP | {"content-length"}:
                self.send_header(k, v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command == "HEAD":
            return None
        if mode == "download-cut" and self.command == "GET" and DOWNLOAD.match(self.path):
            self.wfile.write(data[: len(data) // 2])
            self.wfile.flush()
            return self.drop(f"after {len(data) // 2} of {len(data)} bytes")
        self.wfile.write(data)
        return None

    do_GET = do_POST = do_PUT = do_DELETE = do_HEAD = do_PATCH = do_OPTIONS = relay


ThreadingHTTPServer(("127.0.0.1", LISTEN), Proxy).serve_forever()
