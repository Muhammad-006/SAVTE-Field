"""The rules shared with the phone app. The Kotlin versions live in the :domain module."""
from __future__ import annotations

SEARCH_THRESHOLD = 0.73
WINDOW_THRESHOLD = 0.67
AUTO_THRESHOLD = 0.80  # with an exact plate, a car this similar needs no one to confirm it
BUFFER_S = 3.0
SPEED_ERROR = 0.25
DEFAULT_KMH = (30.0, 75.0)
WEIGHTS = {"appearance": 0.45, "plate": 0.30, "timing": 0.15, "type": 0.10}


def travel_bounds_s(distance_m: float, speed_kmh: float | None = None) -> tuple[float, float]:
    """Earliest and latest travel time over a road, in seconds."""
    if speed_kmh:
        slow, fast = speed_kmh * (1 - SPEED_ERROR), speed_kmh * (1 + SPEED_ERROR)
    else:
        slow, fast = DEFAULT_KMH
    return max(distance_m / (fast / 3.6) - BUFFER_S, 1.0), distance_m / (slow / 3.6) + BUFFER_S


def fuse(appearance: float, plate: float | None, timing: float | None, type_: float) -> float:
    """Weighted mean of the signals that exist; a missing signal does not count against the car."""
    parts = {"appearance": appearance, "plate": plate, "timing": timing, "type": type_}
    used = {k: v for k, v in parts.items() if v is not None}
    total = sum(WEIGHTS[k] for k in used)
    return round(sum(WEIGHTS[k] * v for k, v in used.items()) / total, 4)


def approves_itself(appearance: float, plate: float | None, plate_reliable: bool, threshold: float | None) -> bool:
    """Both kinds of proof are needed. A plate that may be cloned never counts, and None switches the rule off."""
    return threshold is not None and plate_reliable and plate is not None and plate >= 1 and appearance >= threshold


def normalise_plate(plate: str) -> str:
    return "".join(c for c in plate.upper() if c.isalnum())


def plate_similarity(a: str, b: str) -> float:
    """1 minus the edit distance over the longer length."""
    a, b = normalise_plate(a), normalise_plate(b)
    if not a or not b:
        return 0.0
    row = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        prev, row[0] = row[0], i
        for j, cb in enumerate(b, 1):
            prev, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, prev + (ca != cb))
    return round(1 - row[-1] / max(len(a), len(b)), 4)
