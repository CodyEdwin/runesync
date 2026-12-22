"""Static file serving for the dependency-free frontend."""

from __future__ import annotations

import mimetypes
from pathlib import Path
from urllib.parse import unquote

from .api import Response

MIME_TYPES = {
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".mjs": "text/javascript; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".webp": "image/webp",
    ".svg": "image/svg+xml",
    ".ico": "image/x-icon",
    ".woff": "font/woff",
    ".woff2": "font/woff2",
    ".ttf": "font/ttf",
    ".txt": "text/plain; charset=utf-8",
    ".webmanifest": "application/manifest+json",
    ".map": "application/json; charset=utf-8",
}

SECURITY_HEADERS = {
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "same-origin",
    "X-Frame-Options": "DENY",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
}

HTML_CSP = (
    "default-src 'self'; "
    "img-src 'self' data: https://oldschool.runescape.wiki; "
    "style-src 'self' 'unsafe-inline'; "
    "script-src 'self'; "
    "connect-src 'self'; "
    "font-src 'self'; "
    "object-src 'none'; "
    "base-uri 'none'; "
    "form-action 'self'; "
    "frame-ancestors 'none'"
)

CACHE_HTML = "no-cache"
CACHE_ASSET = "public, max-age=3600"
CACHE_DATA = "no-cache"


class StaticSite:
    def __init__(self, web_dir: Path):
        self.web_dir = Path(web_dir).resolve()

    def _resolve(self, relative: str) -> Path | None:
        if "\x00" in relative:
            return None
        candidate = (self.web_dir / relative.lstrip("/")).resolve()
        try:
            candidate.relative_to(self.web_dir)
        except ValueError:
            return None
        if not candidate.is_file():
            return None
        # Never serve dotfiles or Python/source files if one is accidentally dropped in web/.
        if any(part.startswith(".") for part in candidate.relative_to(self.web_dir).parts):
            return None
        if candidate.suffix in {".py", ".pyc", ".db", ".sqlite", ".sh"}:
            return None
        return candidate

    def serve(self, raw_path: str) -> Response | None:
        relative = unquote(raw_path.split("?", 1)[0]).lstrip("/")
        if not relative or relative.endswith("/"):
            relative = relative + "index.html" if relative else "index.html"
        path = self._resolve(relative)
        if path is None:
            return None
        return self._response_for(path)

    def index(self) -> Response:
        path = self._resolve("index.html")
        if path is None:
            return Response(
                503,
                {"Content-Type": "text/plain; charset=utf-8", **SECURITY_HEADERS},
                b"RuneProgress frontend is not built (web/index.html is missing).",
            )
        return self._response_for(path)

    def _response_for(self, path: Path) -> Response:
        body = path.read_bytes()
        suffix = path.suffix.lower()
        content_type = MIME_TYPES.get(suffix) or mimetypes.guess_type(path.name)[0] or "application/octet-stream"
        if suffix == ".html":
            cache = CACHE_HTML
        elif suffix in {".json", ".txt"}:
            cache = CACHE_DATA
        else:
            cache = CACHE_ASSET
        headers = {
            "Content-Type": content_type,
            "Content-Length": str(len(body)),
            "Cache-Control": cache,
            **SECURITY_HEADERS,
        }
        if suffix == ".html":
            headers["Content-Security-Policy"] = HTML_CSP
        return Response(200, headers, body)
