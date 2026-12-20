"""Portable channel-health IDs; the shared catalog stores no playable URLs."""
import hashlib
import re

_ID = re.compile(r"ch1_[0-9a-f]{64}\Z")

def health_id(value):
    """Match Channel.normalizeUrl, including the legacy scheme-less DB format."""
    if not isinstance(value, str) or not value.strip():
        return None
    if _ID.fullmatch(value):
        return value
    key = re.sub(r"^https?://", "", value.strip().lower()).rstrip("/")
    if not key:
        return None
    return "ch1_" + hashlib.sha256(key.encode("utf-8")).hexdigest()

def health_ids(values):
    return {key for value in values if (key := health_id(value))}
