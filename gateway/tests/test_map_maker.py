"""The map maker, on a small invented town in the shape of an OpenStreetMap answer."""
import importlib.util
import random
from collections import Counter
from pathlib import Path

import pytest

spec = importlib.util.spec_from_file_location("make_osm_map", Path(__file__).resolve().parents[2] / "tools/make_osm_map.py")
maker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(maker)
CENTRE = maker.COMSATS


def town(size=22, seed=3):
    rng = random.Random(seed)
    at = {(i, j): (CENTRE[0] + (i - size / 2) * 0.0025 + rng.uniform(-3e-4, 3e-4), CENTRE[1] + (j - size / 2) * 0.003 + rng.uniform(-3e-4, 3e-4)) for i in range(size) for j in range(size)}

    def way(n, corners, kind, name):
        return {"type": "way", "id": n, "tags": {"highway": kind, "name": name}, "nodes": [i * 100 + j for i, j in corners], "geometry": [{"lat": at[c][0], "lon": at[c][1]} for c in corners]}

    ways = []
    for k in range(size):
        kind = "primary" if k % 5 == 2 else "residential"
        ways.append(way(2 * k, [(k, j) for j in range(size)], kind, f"East Road {k}"))
        ways.append(way(2 * k + 1, [(i, k) for i in range(size)], kind, f"North Road {k}"))
    return {"elements": ways}


@pytest.fixture(scope="module")
def pack():
    return maker.build(town(), "Town", CENTRE, 4.0, 10)


def test_every_camera_can_be_reached_two_ways(pack):
    assert len(pack["cameras"]) == 10 and len({c["name"] for c in pack["cameras"]}) == 10
    degree = Counter(end for r in pack["roads"] for end in (r["from"], r["to"]))
    assert all(degree[c["id"]] >= 2 for c in pack["cameras"])


def test_roads_follow_the_streets_between_their_cameras(pack):
    at = {c["id"]: [c["lat"], c["lon"]] for c in pack["cameras"]}
    for r in pack["roads"]:
        assert r["path"][0] == at[r["from"]] and r["path"][-1] == at[r["to"]]
        drawn = sum(maker.metres(a, b) for a, b in zip(r["path"], r["path"][1:]))
        assert abs(drawn - r["distanceM"]) < 0.04 * r["distanceM"]
    assert len({frozenset((r["from"], r["to"])) for r in pack["roads"]}) == len(pack["roads"])


def test_the_map_carries_its_credit(pack):
    assert "OpenStreetMap" in pack["credit"]
