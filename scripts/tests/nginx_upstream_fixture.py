#!/usr/bin/env python3
"""Minimal loopback HTTP upstream for the NGINX proxy regression test."""

from __future__ import annotations

import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


class Handler(BaseHTTPRequestHandler):
    def do_GET(self) -> None:
        body = b"linkora-nginx-proxy-regression"
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, _format: str, *_args: object) -> None:
        pass


def main() -> None:
    ready_file = Path(sys.argv[1])
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    ready_file.write_text(str(server.server_address[1]), encoding="ascii")
    server.serve_forever(poll_interval=0.1)


if __name__ == "__main__":
    main()
