"""Replays a scripted district: each active target drives the road graph and cameras report it.

Around one report in six is a look-alike car, so the officer has real decisions to make.
"""
from __future__ import annotations

import asyncio
import logging
import random
import string

from . import imaging
from .config import Config
from .store import Store, now_ms

log = logging.getLogger("savte.simulator")
BODIES = ["SEDAN", "HATCHBACK", "SUV", "PICKUP", "VAN"]


class Simulator:
    def __init__(self, store: Store, cfg: Config, on_change, seed: int | None = None):
        self.store, self.cfg, self.on_change = store, cfg, on_change
        self.rng = random.Random(seed)
        self.cars: dict[str, dict] = {}

    def misread(self, plate: str) -> str:
        """Plate readers slip on a character now and then, and sometimes see nothing."""
        roll = self.rng.random()
        if not plate or roll < 0.18:
            return ""
        if roll < 0.42:
            i = self.rng.randrange(len(plate))
            if plate[i].isalnum():
                pool = string.digits if plate[i].isdigit() else string.ascii_uppercase
                return plate[:i] + self.rng.choice(pool) + plate[i + 1:]
        return plate

    def step(self) -> int:
        """Moves the world to the present and returns how many sightings were reported."""
        now, reported = now_ms(), 0
        active = {t["id"]: t for t in self.store.targets()}
        self.cars = {k: v for k, v in self.cars.items() if k in active}
        for i, (tid, target) in enumerate(active.items()):
            car = self.cars.get(tid)
            if car is None:
                start = self.rng.choice(self.store.map_pack["cameras"])["id"]
                self.cars[tid] = {"at": start, "from": None, "due": now + int((3000 + i * 9000) / self.cfg.sim_speed), "speed": 50.0}
                continue
            if now < car["due"]:
                continue
            reported += self._report(target, car)
            ahead = [b for b in self.store.branches(car["at"]) if b["to"] != car["from"]] or self.store.branches(car["at"])
            road = self.rng.choice(ahead)
            # Drivers keep roughly the same pace, which is what makes a window from the last speed useful.
            speed = min(max(car["speed"] * self.rng.uniform(0.86, 1.16), 34), 68, road["limit"] + 5)
            travel = road["distance"] / (speed / 3.6) / self.cfg.sim_speed
            self.cars[tid] = {"at": road["to"], "from": car["at"], "due": now + int(travel * 1000), "speed": speed}
        self.store.expire_windows()
        return reported

    def _report(self, target: dict, car: dict) -> int:
        r = self.rng
        decoy = r.random() < 0.17
        if not decoy and r.random() < 0.06:
            return 0  # the camera missed it
        body, color = target["body"], target["color"]
        if decoy:
            plate = "".join(r.choices(string.ascii_uppercase, k=3)) + "-" + "".join(r.choices(string.digits, k=4))
            if r.random() < 0.4:
                body = r.choice(BODIES)
        else:
            plate = self.misread(target["plate"])
        if body == "UNKNOWN":
            body = "SEDAN"
        camera = next(c for c in self.store.map_pack["cameras"] if c["id"] == car["at"])
        seed, seen = r.randrange(1 << 30), now_ms()

        def evidence(sighting_id: str) -> list[dict]:
            files = []
            for kind, label in (("wide", "Full frame"), ("crop", "Vehicle crop")):
                name = f"{sighting_id}_{kind}.jpg"
                imaging.draw_frame(self.cfg.media_dir / name, color=color, body=body, plate=plate, camera=f"{camera['id']} {camera['name']}",
                                   seen_ms=seen, tight=kind == "crop", seed=seed)
                files.append({"url": f"/api/v1/media/{name}", "label": label})
            return files

        result = self.store.add_sighting(
            target["id"], car["at"], appearance=round(r.uniform(0.675, 0.79) if decoy else r.uniform(0.76, 0.95), 4), plate_guess=plate, body=body, color=color,
            type_score=round(r.uniform(0.86, 0.98) if body == target["body"] else r.uniform(0.2, 0.45), 4), heading=r.uniform(0, 359),
            speed_kmh=round(car["speed"], 1) if r.random() < 0.6 else None, came_from=car["from"], evidence=evidence)
        return int(result is not None)

    async def run(self) -> None:
        while True:
            try:
                before = self.store.cursor()
                await asyncio.to_thread(self.step)
                if self.store.cursor() != before:
                    self.on_change()
            except Exception:  # keep the scenario alive; the log says what went wrong
                log.exception("simulator step failed")
            await asyncio.sleep(0.5)
