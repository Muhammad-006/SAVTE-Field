"""Builds the synthetic vector map used by both the gateway and the app's demo mode.

The district is invented. Coordinates are laid out in metres and projected to lat/lon
around an arbitrary origin so the phone can treat them like any other map.
Run:  python tools/make_map_pack.py
"""
import json
import math
from pathlib import Path

ORIGIN = (33.6400, 73.0200)
ROOT = Path(__file__).resolve().parent.parent
OUTPUTS = [ROOT / "gateway/data/map_pack.json", ROOT / "data/src/main/assets/map_pack.json"]


def geo(x, y):
    lat = ORIGIN[0] + y / 111_320
    lon = ORIGIN[1] + x / (111_320 * math.cos(math.radians(ORIGIN[0])))
    return [round(lat, 6), round(lon, 6)]


def curve(points, steps=10):
    """Catmull-Rom through the given points, so roads bend instead of kinking."""
    if len(points) == 2:
        return points
    p = [points[0], *points, points[-1]]
    out = []
    for i in range(1, len(p) - 2):
        for s in range(steps):
            t = s / steps
            out.append(tuple(
                0.5 * ((2 * p[i][k]) + (-p[i - 1][k] + p[i + 1][k]) * t
                       + (2 * p[i - 1][k] - 5 * p[i][k] + 4 * p[i + 1][k] - p[i + 2][k]) * t * t
                       + (-p[i - 1][k] + 3 * p[i][k] - 3 * p[i + 1][k] + p[i + 2][k]) * t ** 3)
                for k in (0, 1)))
    out.append(points[-1])
    return out


CAMERAS = {
    "C1": ("Canal Gate", 260, 180), "C2": ("Mill Road", 760, 420), "C3": ("Rail Crossing", 1420, 260),
    "C4": ("Clock Tower", 1080, 960), "C5": ("West Bazaar", 300, 900), "C6": ("Stadium Loop", 1640, 1020),
    "C7": ("Hospital Turn", 640, 1500), "C8": ("Ring Road East", 1500, 1660), "C9": ("Orchard Bridge", 240, 1840),
    "C10": ("North Toll", 980, 2180),
}
ROADS = [
    ("C1", "C2", [(480, 250)], 60), ("C2", "C3", [(1080, 400)], 60), ("C2", "C4", [(860, 700)], 50),
    ("C1", "C5", [(180, 540)], 50), ("C5", "C4", [(690, 850)], 50), ("C3", "C6", [(1640, 600)], 70),
    ("C4", "C6", [(1360, 1050)], 50), ("C4", "C7", [(920, 1270)], 50), ("C5", "C9", [(170, 1360)], 60),
    ("C7", "C9", [(430, 1720)], 50), ("C6", "C8", [(1680, 1360)], 70), ("C7", "C10", [(720, 1880)], 60),
    ("C8", "C10", [(1340, 2010)], 70), ("C9", "C10", [(560, 2120)], 60), ("C4", "C8", [(1230, 1350)], 50),
]
MINOR = [
    [(0, 420), (760, 420)], [(520, 0), (560, 640), (480, 1180)], [(1080, 960), (1100, 400), (1060, 0)],
    [(300, 1180), (900, 1130), (1500, 1240), (1900, 1200)], [(1420, 260), (1900, 180)], [(900, 1560), (1500, 1660), (1900, 1720)],
    [(640, 1500), (0, 1520)], [(1200, 1640), (1180, 2060), (1240, 2400)], [(0, 760), (300, 900)],
    [(1640, 1020), (1900, 960)], [(980, 2180), (960, 2400)], [(240, 1840), (0, 2000)], [(860, 700), (1420, 700), (1680, 760)],
    [(260, 180), (120, 0)], [(420, 1500), (400, 1980)],
]
WATER = [curve([(-1200, 980), (-60, 1130), (180, 1190), (420, 1330), (560, 1240), (760, 1330), (960, 1480), (1180, 1500), (1380, 1430), (1620, 1500), (1960, 1440), (3100, 1560)])]
PARKS = [
    [(1240, 480), (1520, 460), (1560, 680), (1260, 700)], [(60, 1960), (330, 2010), (300, 2300), (40, 2280)],
    [(700, 1640), (930, 1620), (960, 1860), (760, 1840)], [(620, 560), (780, 600), (740, 790), (580, 760)],
]
PLACES = [("Old Town", 660, 1040), ("Southside", 1000, 170), ("Stadium", 1390, 580), ("Orchards", 180, 2150), ("Mill District", 420, 640)]


def run_off(line):
    """Side streets that end at the district's edge continue past it, so panning never shows a cut."""
    far = {0: -1200, 1900: 3100}
    return [(far.get(x, x), {0: -1200, 2400: 3600}.get(y, y)) for x, y in line]


def main():
    roads = []
    for i, (a, b, via, limit) in enumerate(ROADS, 1):
        pts = curve([CAMERAS[a][1:], *via, CAMERAS[b][1:]], 8)
        length = sum(math.dist(p, q) for p, q in zip(pts, pts[1:]))
        roads.append({"id": f"R{i}", "from": a, "to": b, "distanceM": round(length), "speedLimitKmh": limit,
                      "path": [geo(*p) for p in pts]})
    pack = {
        "version": 1, "name": "Training District",
        "bounds": {"south": geo(0, 0)[0], "west": geo(0, 0)[1], "north": geo(1900, 2400)[0], "east": geo(1900, 2400)[1]},
        "cameras": [{"id": k, "name": n, "lat": geo(x, y)[0], "lon": geo(x, y)[1], "online": True} for k, (n, x, y) in CAMERAS.items()],
        "roads": roads,
        "minorRoads": [[geo(*p) for p in curve(run_off(m), 6)] for m in MINOR],
        "water": [[geo(*p) for p in w] for w in WATER],
        "parks": [[geo(*p) for p in q] for q in PARKS],
        "places": [{"name": n, "lat": geo(x, y)[0], "lon": geo(x, y)[1]} for n, x, y in PLACES],
    }
    for path in OUTPUTS:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(pack, separators=(",", ":")), encoding="utf-8")
        print(path.relative_to(ROOT), path.stat().st_size, "bytes")
    print([(r["from"], r["to"], r["distanceM"]) for r in roads])


if __name__ == "__main__":
    main()
