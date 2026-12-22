"""Threaded HTTP server that fronts the JSON API and static SPA."""

from __future__ import annotations

import json
import logging
import socket
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any
from urllib.parse import unquote, urlsplit

from .api import Api, MAX_BODY_BYTES, Response, error_response, hostname_from_header, is_loopback_hostname, json_response
from .errors import ApiError

LOGGER = logging.getLogger("runeprogress.http")

STATIC_PREFIXES = ("/assets/", "/data/", "/css/", "/js/", "/favicon.ico", "/robots.txt")


class RuneProgressHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address: tuple[str, int], app: Any):
        self.app = app
        super().__init__(address, RuneProgressRequestHandler)

    def handle_error(self, request: Any, client_address: Any) -> None:
        import sys

        error = sys.exc_info()[1]
        if isinstance(error, (BrokenPipeError, ConnectionResetError, TimeoutError)):
            LOGGER.debug("Client %s disconnected early", client_address[0] if client_address else "?")
            return
        LOGGER.exception("Unhandled error while serving %s", client_address)


class RuneProgressHTTPServerV6(RuneProgressHTTPServer):
    address_family = socket.AF_INET6


class RuneProgressRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "RuneProgress"
    sys_version = ""
    server: RuneProgressHTTPServer

    # ------------------------------------------------------------- verbs
    def do_GET(self) -> None:  # noqa: N802
        self._handle("GET")

    def do_HEAD(self) -> None:  # noqa: N802
        self._handle("HEAD")

    def do_POST(self) -> None:  # noqa: N802
        self._handle("POST")

    def do_PUT(self) -> None:  # noqa: N802
        self._handle("PUT")

    def do_PATCH(self) -> None:  # noqa: N802
        self._handle("PATCH")

    def do_DELETE(self) -> None:  # noqa: N802
        self._handle("DELETE")

    def do_OPTIONS(self) -> None:  # noqa: N802
        self._handle("OPTIONS")

    # ----------------------------------------------------------- handling
    def _handle(self, method: str) -> None:
        app = self.server.app
        split = urlsplit(self.path)
        raw_path = split.path + (("?" + split.query) if split.query else "")
        client_ip = self.client_address[0] if self.client_address else "127.0.0.1"

        try:
            if not self._host_allowed(app):
                # A loopback-only server must only answer requests addressed to
                # a loopback Host name. This blocks DNS-rebinding pages that
                # point their own hostname at 127.0.0.1 and try to read the
                # API (including the sync key from /api/setup).
                response = error_response(
                    ApiError(403, "host_not_allowed", "Requests to this local server must use a loopback Host name")
                )
            elif split.path == "/api" or split.path.startswith("/api/"):
                response = self._handle_api(app.api, method, raw_path, client_ip)
            else:
                response = self._handle_static(app, method, split.path)
        except ApiError as error:
            response = error_response(error)
        except Exception:  # pragma: no cover - defensive boundary
            LOGGER.exception("Unhandled error for %s %s", method, split.path)
            response = error_response(ApiError(500, "internal_error", "Internal server error"))

        self._send(method, split.path, response)

    def _host_allowed(self, app: Any) -> bool:
        settings = app.settings
        if not settings.is_loopback:
            return True
        hostname = hostname_from_header(self.headers.get("Host", ""))
        if not hostname:
            return False
        return is_loopback_hostname(hostname) or hostname == settings.host.strip().lower()

    def _handle_api(self, api: Api, method: str, raw_path: str, client_ip: str) -> Response:
        body = b""
        if method in ("POST", "PUT", "PATCH"):
            if self.headers.get("Transfer-Encoding"):
                raise ApiError(400, "bad_request", "Transfer-Encoding is not supported; send Content-Length")
            length_header = self.headers.get("Content-Length", "0")
            try:
                length = int(length_header)
            except ValueError:
                raise ApiError(400, "bad_request", "Invalid Content-Length")
            if length < 0:
                raise ApiError(400, "bad_request", "Invalid Content-Length")
            if length > MAX_BODY_BYTES:
                self.close_connection = True
                raise ApiError(413, "payload_too_large", f"Request body exceeds {MAX_BODY_BYTES} bytes")
            body = self.rfile.read(length) if length else b""
        headers = {key: value for key, value in self.headers.items()}
        return api.handle(method, raw_path, headers, body, client_ip)

    def _handle_static(self, app: Any, method: str, path: str) -> Response:
        if method not in ("GET", "HEAD"):
            raise ApiError(405, "method_not_allowed", f"Method {method} not allowed", headers={"Allow": "GET, HEAD"})
        decoded = unquote(path)
        if decoded == "/api" or decoded.startswith("/api/"):
            raise ApiError(404, "not_found", "Not found")
        is_asset = decoded.startswith(STATIC_PREFIXES) or "." in decoded.rsplit("/", 1)[-1]
        if is_asset:
            response = app.static.serve(path)
            if response is None:
                return Response(
                    404,
                    {"Content-Type": "text/plain; charset=utf-8", "Content-Length": "9", "Cache-Control": "no-store"},
                    b"Not found",
                )
            return response
        # History-API routes (/Bakerisbeter, /Demo, /) all boot the SPA.
        return app.static.index()

    def _send(self, method: str, log_path: str, response: Response) -> None:
        self.send_response(response.status)
        has_length = False
        has_connection = False
        for key, value in response.headers.items():
            if key.lower() == "content-length":
                has_length = True
            if key.lower() == "connection":
                has_connection = True
            self.send_header(key, value)
        if not has_length:
            self.send_header("Content-Length", str(len(response.body)))
        if not has_connection and self.close_connection:
            self.send_header("Connection", "close")
        self.end_headers()
        if method != "HEAD" and response.body:
            try:
                self.wfile.write(response.body)
            except (BrokenPipeError, ConnectionResetError):
                pass
        LOGGER.info("%s %s -> %d", method, log_path, response.status)

    # ------------------------------------------------------------ logging
    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        LOGGER.debug("%s - %s", self.address_string(), format % args)


def make_server(app: Any, host: str | None = None, port: int | None = None) -> RuneProgressHTTPServer:
    bind_host = host or app.settings.host
    bind_port = app.settings.port if port is None else port
    server_cls = RuneProgressHTTPServerV6 if ":" in bind_host else RuneProgressHTTPServer
    return server_cls((bind_host, bind_port), app)
