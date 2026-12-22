"""Structured application errors mapped to HTTP responses."""

from __future__ import annotations

from typing import Any


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str, *, field: str | None = None, headers: dict[str, str] | None = None):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message
        self.field = field
        self.headers = headers or {}

    def to_dict(self) -> dict[str, Any]:
        payload: dict[str, Any] = {"error": self.message, "code": self.code}
        if self.field:
            payload["field"] = self.field
        return payload


class ValidationError(ApiError):
    def __init__(self, message: str, *, field: str | None = None):
        super().__init__(400, "validation_error", message, field=field)


class NotFoundError(ApiError):
    def __init__(self, message: str = "Not found"):
        super().__init__(404, "not_found", message)


class UnauthorizedError(ApiError):
    def __init__(self, message: str = "Invalid or missing API key"):
        super().__init__(401, "unauthorized", message, headers={"WWW-Authenticate": "ApiKey"})
