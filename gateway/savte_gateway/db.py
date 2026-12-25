"""SQLite access: one connection, explicit transactions, versioned schema."""
from __future__ import annotations

import sqlite3
import threading
import uuid
from contextlib import contextmanager
from pathlib import Path

SCHEMA_VERSION = 2

# Each entry takes the database from that version to the next one.
MIGRATIONS = {
    1: "ALTER TABLE sightings ADD COLUMN automatic INTEGER NOT NULL DEFAULT 0 CHECK (automatic IN (0,1))",
}


class Database:
    def __init__(self, path: Path | str):
        if isinstance(path, Path):
            path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._depth = 0
        self.conn = sqlite3.connect(str(path), check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA journal_mode = WAL")
        self.conn.execute("PRAGMA foreign_keys = ON")
        self.conn.execute("PRAGMA synchronous = NORMAL")
        self._migrate()

    def _migrate(self) -> None:
        version = self.conn.execute("PRAGMA user_version").fetchone()[0]
        if version == 0:
            self.conn.executescript((Path(__file__).parent / "schema.sql").read_text(encoding="utf-8"))
            # The epoch identifies this database. Phones that cached another one resync from scratch.
            self.conn.execute("INSERT INTO meta VALUES ('epoch', ?)", (uuid.uuid4().hex,))
            self.conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")
            return
        if version > SCHEMA_VERSION:
            raise RuntimeError(f"Database is version {version}, this gateway needs {SCHEMA_VERSION}")
        while version < SCHEMA_VERSION:
            with self.tx() as c:
                c.execute(MIGRATIONS[version])
                version += 1
                c.execute(f"PRAGMA user_version = {version}")

    @contextmanager
    def tx(self):
        """A transaction that can be nested; only the outermost level commits."""
        with self._lock:
            outer = self._depth == 0
            if outer:
                self.conn.execute("BEGIN IMMEDIATE")
            self._depth += 1
            try:
                yield self.conn
            except BaseException:
                self._depth -= 1
                if outer:
                    self.conn.execute("ROLLBACK")
                raise
            else:
                self._depth -= 1
                if outer:
                    self.conn.execute("COMMIT")

    def one(self, sql: str, *args):
        with self._lock:
            return self.conn.execute(sql, args).fetchone()

    def all(self, sql: str, *args):
        with self._lock:
            return self.conn.execute(sql, args).fetchall()

    @property
    def epoch(self) -> str:
        return self.one("SELECT value FROM meta WHERE key='epoch'")[0]

    def close(self) -> None:
        with self._lock:
            self.conn.close()
