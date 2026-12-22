"""Small time/formatting helpers shared by the server modules."""

from __future__ import annotations

from datetime import datetime, timezone


def utc_now() -> str:
    """Current UTC time as an ISO-8601 string with millisecond precision and ``Z``."""
    return format_utc(datetime.now(timezone.utc))


def format_utc(moment: datetime) -> str:
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    moment = moment.astimezone(timezone.utc)
    return moment.strftime("%Y-%m-%dT%H:%M:%S.") + f"{moment.microsecond // 1000:03d}Z"


def parse_timestamp(value: object, fallback: str | None = None) -> str:
    """Normalize timestamps from seeds/API (``YYYY-MM-DD HH:MM:SS[.ffffff]``) to ISO UTC."""
    if isinstance(value, str) and value.strip():
        text = value.strip()
        try:
            cleaned = text.replace(" ", "T")
            if cleaned.endswith("Z"):
                cleaned = cleaned[:-1] + "+00:00"
            elif "+" not in cleaned[10:] and "-" not in cleaned[10:]:
                cleaned += "+00:00"
            # Python's fromisoformat handles 1-6 fractional digits.
            moment = datetime.fromisoformat(cleaned)
            return format_utc(moment)
        except ValueError:
            pass
    return fallback or utc_now()
