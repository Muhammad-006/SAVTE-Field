"""Passwords, access tokens and refresh tokens."""
from __future__ import annotations

import hashlib
import hmac
import secrets
import time

import jwt

ITERATIONS = 210_000


def hash_password(password: str, iterations: int = ITERATIONS) -> str:
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, iterations)
    return f"pbkdf2${iterations}${salt.hex()}${digest.hex()}"


def verify_password(password: str, stored: str) -> bool:
    _, iterations, salt, digest = stored.split("$")
    candidate = hashlib.pbkdf2_hmac("sha256", password.encode(), bytes.fromhex(salt), int(iterations))
    return hmac.compare_digest(candidate.hex(), digest)


# Checked when the username is unknown, so both failures take the same time.
DUMMY_HASH = hash_password(secrets.token_hex(8))


def make_access_token(secret: str, user_id: str, role: str, minutes: int) -> tuple[str, int]:
    expires = int(time.time()) + minutes * 60
    token = jwt.encode({"sub": user_id, "role": role, "exp": expires, "jti": secrets.token_hex(6)}, secret, algorithm="HS256")
    return token, expires * 1000


def read_access_token(secret: str, token: str) -> str | None:
    try:
        return jwt.decode(token, secret, algorithms=["HS256"], options={"require": ["exp", "sub"]})["sub"]
    except jwt.PyJWTError:
        return None


def new_refresh_token() -> tuple[str, str]:
    token = secrets.token_urlsafe(40)
    return token, hash_refresh(token)


def hash_refresh(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


class LoginThrottle:
    """Five wrong passwords for one username lock it for a minute."""

    def __init__(self, limit: int = 5, window_s: int = 60):
        self.limit, self.window_s, self.failures = limit, window_s, {}

    def _recent(self, username: str) -> list[float]:
        now = time.monotonic()
        recent = [t for t in self.failures.get(username, []) if now - t < self.window_s]
        self.failures[username] = recent
        return recent

    def blocked(self, username: str) -> bool:
        return len(self._recent(username.lower())) >= self.limit

    def fail(self, username: str) -> None:
        self._recent(username.lower()).append(time.monotonic())

    def clear(self, username: str) -> None:
        self.failures.pop(username.lower(), None)
