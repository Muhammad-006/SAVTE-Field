from __future__ import annotations

import os
import secrets
from dataclasses import dataclass, field
from pathlib import Path

from .logic import AUTO_THRESHOLD

def approval_score(text: str) -> float | None:
    """"0.8", or "off" to have a person confirm everything."""
    if text.strip().lower() == "off":
        return None
    value = float(text)
    if not 0 < value <= 1:
        raise ValueError("The automatic approval threshold must be above 0 and at most 1, or off.")
    return value


ROOT = Path(__file__).resolve().parent.parent


@dataclass
class Config:
    var_dir: Path = field(default_factory=lambda: Path(os.getenv("SAVTE_VAR", ROOT / "var")))
    map_file: Path = ROOT / "data" / "map_pack.json"
    access_minutes: int = int(os.getenv("SAVTE_ACCESS_MINUTES", "30"))
    refresh_days: int = 14
    simulate: bool = os.getenv("SAVTE_SIMULATE", "1") != "0"
    sim_speed: float = float(os.getenv("SAVTE_SIM_SPEED", "1.0"))
    auto_threshold: float | None = field(default_factory=lambda: approval_score(os.getenv("SAVTE_AUTO_THRESHOLD", str(AUTO_THRESHOLD))))
    max_photo_bytes: int = 8 * 1024 * 1024
    events_kept: int = 5000

    @property
    def source(self) -> str:
        """What the phone tells its user about where sightings come from."""
        return "SIMULATED" if self.simulate else "CAMERAS"

    @property
    def db_path(self) -> Path:
        return self.var_dir / "gateway.db"

    @property
    def media_dir(self) -> Path:
        return self.var_dir / "media"

    def secret(self) -> str:
        """A per-install signing key, created on first run and never committed."""
        self.var_dir.mkdir(parents=True, exist_ok=True)
        path = self.var_dir / "secret.key"
        if not path.exists():
            path.write_text(secrets.token_hex(32), encoding="utf-8")
        return path.read_text(encoding="utf-8").strip()
