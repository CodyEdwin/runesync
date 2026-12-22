"""HTTP API routing and request/response handling (transport-independent)."""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
import re
import time
from dataclasses import dataclass, field
from typing import Any, Mapping
from urllib.parse import parse_qs, unquote, urlsplit

from .errors import ApiError, NotFoundError, UnauthorizedError, ValidationError
from .validation import validate_sync_payload

LOGGER = logging.getLogger("runeprogress.api")
MAX_BODY_BYTES = 2 * 1024 * 1024
HOST_HEADER_RE = re.compile(r"^[A-Za-z0-9.\-:\[\]]{1,255}$")


@dataclass
class Response:
    status: int
    headers: dict[str, str] = field(default_factory=dict)
    body: bytes = b""

    def header(self, name: str) -> str | None:
        for key, value in self.headers.items():
            if key.lower() == name.lower():
                return value
        return None


def json_response(data: Any, status: int = 200, headers: Mapping[str, str] | None = None) -> Response:
    body = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    merged = {
        "Content-Type": "application/json; charset=utf-8",
        "Content-Length": str(len(body)),
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff",
        **dict(headers or {}),
    }
    return Response(status, merged, body)


def error_response(error: ApiError) -> Response:
    extra = {"X-Content-Type-Options": "nosniff", **error.headers}
    return json_response(error.to_dict(), status=error.status, headers=extra)


class Api:
    def __init__(self, app: Any):
        self.app = app
        self.settings = app.settings
        self.game = app.game
        self.service = app.service
        self.db = app.db
        self.config_store = app.config_store

    # ------------------------------------------------------------- dispatch
    def handle(
        self,
        method: str,
        raw_path: str,
        headers: Mapping[str, str],
        body: bytes = b"",
        client_ip: str = "127.0.0.1",
    ) -> Response:
        try:
            return self._dispatch(method.upper(), raw_path, headers, body, client_ip)
        except ApiError as error:
            return error_response(error)
        except Exception:  # pragma: no cover - defensive boundary
            LOGGER.exception("Unhandled API error for %s %s", method, raw_path.split("?", 1)[0])
            return error_response(ApiError(500, "internal_error", "Internal server error"))

    def _dispatch(
        self,
        method: str,
        raw_path: str,
        headers: Mapping[str, str],
        body: bytes,
        client_ip: str,
    ) -> Response:
        lowered = {key.lower(): value for key, value in headers.items()}
        split = urlsplit(raw_path)
        path = split.path
        if not path.startswith("/api/") and path != "/api":
            raise NotFoundError("Not an API route")
        segments = self._segments(path)
        if len(segments) < 2 or segments[0] != "api":
            raise NotFoundError("Unknown API route")
        route = segments[1]

        if route == "health":
            self._require_method(method, "GET", "HEAD")
            return self._health()

        if route == "manifest":
            self._require_method(method, "GET", "HEAD")
            return json_response(self.game.manifest(self.app.version), headers={"Cache-Control": "no-cache"})

        if route == "setup":
            self._require_method(method, "GET", "HEAD")
            return self._setup(lowered, client_ip)

        if route == "plugin":
            return self._plugin(segments, method)

        if route == "items":
            return self._item_asset(segments, method)

        if route == "prices":
            if len(segments) == 3 and segments[2] == "refresh":
                self._require_method(method, "POST")
                if len(body) > 1024:
                    raise ValidationError("Request body is too large", field="body")
                refreshed = self.app.prices.refresh(force=True)
                return json_response({"refreshed": bool(refreshed), "prices": self.app.prices.status()})
            if len(segments) == 2:
                self._require_method(method, "GET", "HEAD")
                return json_response({"prices": self.app.prices.status()})
            raise NotFoundError("Unknown prices route")

        if route == "profiles":
            return self._profiles(segments, method, split.query, lowered, body)

        if route == "search":
            self._require_method(method, "GET", "HEAD")
            query = self._query(split.query)
            return json_response({"profiles": self.service.search(query.get("q", [""])[0], self._int_param(query, "limit", 8, 1, 25))})

        if route == "sync":
            self._require_method(method, "POST")
            self._require_key(lowered)
            if len(body) > MAX_BODY_BYTES:
                raise ApiError(413, "payload_too_large", f"Request body exceeds {MAX_BODY_BYTES} bytes")
            content_type = lowered.get("content-type", "")
            if not content_type.lower().startswith("application/json"):
                raise ApiError(415, "unsupported_media_type", "Content-Type must be application/json")
            try:
                raw_payload = json.loads(body.decode("utf-8"))
            except (UnicodeDecodeError, ValueError) as exc:
                raise ValidationError("Request body is not valid JSON") from exc
            payload = validate_sync_payload(raw_payload, self.game)
            result = self.service.sync(payload)
            return json_response(result)

        raise NotFoundError("Unknown API route")

    # ------------------------------------------------------------ endpoints
    def _health(self) -> Response:
        healthy = self.db.ping()
        payload = {
            "status": "ok" if healthy else "degraded",
            "version": self.app.version,
            "time": self.app.now(),
            "profiles": self.db.count_profiles(),
            "database": "ok" if healthy else "error",
        }
        return json_response(payload, status=200 if healthy else 503)

    def _setup(self, headers: Mapping[str, str], client_ip: str) -> Response:
        host_header = headers.get("host", "")
        host_allowed = True
        if host_header:
            hostname = hostname_from_header(host_header)
            host_allowed = bool(HOST_HEADER_RE.fullmatch(host_header)) and hostname != ""
            if host_allowed and self.settings.is_loopback and not is_loopback_hostname(hostname):
                host_allowed = False
        if host_allowed and host_header:
            origin = f"http://{host_header}"
        else:
            fallback_host = self.settings.host
            if fallback_host in ("0.0.0.0", "::", ""):
                fallback_host = "127.0.0.1"
            if ":" in fallback_host and not fallback_host.startswith("["):
                fallback_host = f"[{fallback_host}]"
            origin = f"http://{fallback_host}:{self.settings.port}"
        jar_path = self.settings.resolved_plugin_jar
        jar_available = jar_path.is_file()
        sha256 = None
        jar_size = None
        if jar_available:
            raw = jar_path.read_bytes()
            jar_size = len(raw)
            sha256 = hashlib.sha256(raw).hexdigest()
        # Only reveal the key to loopback clients (and never to a request whose
        # Host header does not belong to this loopback-only server). A LAN
        # browser gets a hint and must read config.json on the host machine.
        key = self.config_store.sync_key()
        loopback_client = _is_loopback(client_ip) and host_allowed
        revealed_key: str | None = key if loopback_client else None
        payload = {
            "service": "RuneProgress",
            "version": self.app.version,
            "endpoint": origin,
            "syncUrl": f"{origin}/api/sync",
            "manifestUrl": f"{origin}/api/manifest",
            "apiHeader": "X-API-Key",
            "apiKey": revealed_key,
            "apiKeyHint": f"…{key[-4:]}" if key else None,
            "apiKeySource": "data/config.json",
            "plugin": {
                "version": self.app.plugin_version(),
                "available": jar_available,
                "url": f"{origin}/api/plugin/runeprogress.jar",
                "sha256": sha256,
                "size": jar_size,
                "defaultEndpoint": f"http://127.0.0.1:{self.settings.port}",
            },
            "listen": {"host": self.settings.host, "port": self.settings.port, "loopbackOnly": self.settings.is_loopback},
            "recentSyncs": self.service.get_sync_log(15),
            "serverTime": self.app.now(),
        }
        return json_response(payload, headers={"Cache-Control": "no-store"})

    def _plugin(self, segments: list[str], method: str) -> Response:
        if len(segments) != 3 or segments[2] not in ("runeprogress.jar", "runeprogress.jar.sha256"):
            raise NotFoundError("Unknown plugin asset")
        self._require_method(method, "GET", "HEAD")
        jar_path = self.settings.resolved_plugin_jar
        if not jar_path.is_file():
            raise NotFoundError("Plugin jar has not been built yet. Run ./plugin/build.sh first.")
        raw = jar_path.read_bytes()
        if segments[2].endswith(".sha256"):
            digest = hashlib.sha256(raw).hexdigest().encode("ascii")
            return Response(
                200,
                {
                    "Content-Type": "text/plain; charset=utf-8",
                    "Content-Length": str(len(digest)),
                    "Cache-Control": "no-store",
                    **{"X-Content-Type-Options": "nosniff"},
                },
                digest,
            )
        return Response(
            200,
            {
                "Content-Type": "application/java-archive",
                "Content-Length": str(len(raw)),
                "Content-Disposition": 'attachment; filename="runeprogress.jar"',
                "Cache-Control": "no-store",
                "X-Content-Type-Options": "nosniff",
            },
            raw,
        )

    def _item_asset(self, segments: list[str], method: str) -> Response:
        self._require_method(method, "GET", "HEAD")
        if len(segments) != 4 or segments[2] != "icon":
            raise NotFoundError("Unknown item asset")
        match = re.fullmatch(r"(\d{1,8})\.png", segments[3])
        if not match:
            raise NotFoundError("Unknown item icon")
        item_id = int(match.group(1))
        data = self.app.icons.get_icon(item_id)
        if data is None:
            raise NotFoundError("Item icon not available")
        return Response(
            200,
            {
                "Content-Type": "image/png",
                "Content-Length": str(len(data)),
                "Cache-Control": "public, max-age=86400",
                "X-Content-Type-Options": "nosniff",
            },
            data,
        )

    def _profiles(
        self,
        segments: list[str],
        method: str,
        raw_query: str,
        headers: Mapping[str, str],
        body: bytes,
    ) -> Response:
        if self.app.price_refresh_enabled:
            self.app.prices.refresh_async(force=False)
        # /api/profiles
        if len(segments) == 2:
            self._require_method(method, "GET", "HEAD")
            query = self._query(raw_query)
            profiles = self.service.list_profiles(query.get("q", [None])[0])
            return json_response({"profiles": profiles, "count": len(profiles)})

        username = segments[2]
        if not username:
            raise NotFoundError("Profile not found")

        # /api/profiles/<username>
        if len(segments) == 3:
            self._require_method(method, "GET", "HEAD")
            return json_response(self.service.get_profile(username))

        # /api/profiles/<username>/activities
        if len(segments) == 4 and segments[3] == "activities":
            self._require_method(method, "GET", "HEAD")
            query = self._query(raw_query)
            limit = self._int_param(query, "limit", 20, 1, 100)
            cursor = query.get("cursor", [None])[0]
            types_raw = query.get("types", [None])[0]
            types = [t.strip() for t in types_raw.split(",") if t.strip()] if types_raw else None
            return json_response(self.service.get_activities(username, limit=limit, cursor=cursor, types=types))

        # /api/profiles/<username>/hiscores
        if len(segments) == 4 and segments[3] == "hiscores":
            self._require_method(method, "GET", "HEAD")
            return json_response(self.service.get_hiscores(username))

        # Tracker endpoints: loot, bank, xp
        if len(segments) == 4 and segments[3] == "loot":
            self._require_method(method, "GET", "HEAD")
            query = self._query(raw_query)
            selected_source = query.get("source", [None])[0] or None
            event_limit = self._int_param(query, "events", 25, 1, 100)
            return json_response(self.app.trackers.get_loot(username, selected_source=selected_source, event_limit=event_limit))

        if len(segments) == 4 and segments[3] == "bank":
            self._require_method(method, "GET", "HEAD")
            return json_response(self.app.trackers.get_bank(username))

        if len(segments) == 4 and segments[3] == "xp":
            self._require_method(method, "GET", "HEAD")
            query = self._query(raw_query)
            range_key = query.get("range", ["7d"])[0] or "7d"
            return json_response(self.app.trackers.get_xp(username, range_key))

        raise NotFoundError("Unknown profile route")

    # -------------------------------------------------------------- helpers
    @staticmethod
    def _segments(path: str) -> list[str]:
        return [unquote(part) for part in path.split("/") if part]

    @staticmethod
    def _query(raw_query: str) -> dict[str, list[str]]:
        return parse_qs(raw_query, keep_blank_values=True)

    @staticmethod
    def _int_param(query: Mapping[str, list[str]], name: str, default: int, low: int, high: int) -> int:
        raw = query.get(name, [None])[0]
        if raw in (None, ""):
            return default
        try:
            value = int(raw)
        except ValueError as exc:
            raise ValidationError(f"{name} must be an integer", field=name) from exc
        if not (low <= value <= high):
            raise ValidationError(f"{name} must be between {low} and {high}", field=name)
        return value

    @staticmethod
    def _require_method(method: str, *allowed: str) -> None:
        if method not in allowed:
            raise ApiError(405, "method_not_allowed", f"Method {method} not allowed", headers={"Allow": ", ".join(allowed)})

    def _require_key(self, headers: Mapping[str, str]) -> None:
        supplied = headers.get("x-api-key", "")
        if not supplied:
            authorization = headers.get("authorization", "")
            if authorization.lower().startswith("bearer "):
                supplied = authorization[7:].strip()
        expected = self.config_store.sync_key()
        if not supplied or not hmac.compare_digest(supplied.encode("utf-8"), expected.encode("utf-8")):
            raise UnauthorizedError()


def _is_loopback(ip: str) -> bool:
    return ip in ("127.0.0.1", "::1", "localhost") or ip.startswith("127.") or ip.startswith("::ffff:127.")


def hostname_from_header(value: str) -> str:
    """Extract the lowercase hostname from an HTTP Host header value."""
    host = (value or "").strip().lower()
    if not host:
        return ""
    if host.startswith("["):
        end = host.find("]")
        return host[1:end] if end > 1 else ""
    return host.split(":", 1)[0]


def is_loopback_hostname(hostname: str) -> bool:
    """True for localhost / 127.0.0.0/8 / ::1 Host names."""
    name = (hostname or "").strip().lower()
    if name in ("localhost", "::1"):
        return True
    parts = name.split(".")
    return len(parts) == 4 and parts[0] == "127" and all(part.isdigit() and 0 <= int(part) <= 255 for part in parts[1:])
