"""Makes the app's map from real OpenStreetMap streets. Run it once on a computer with internet:

    python tools/make_osm_map.py                                   the area around COMSATS Islamabad
    python tools/make_osm_map.py --centre 39.978,-86.118 --name "Carmel"     any other place

It downloads the streets, puts ten cameras on real junctions, measures the real road between them, and writes the
map into the gateway and the app. After that nothing needs the internet: the map travels inside both.
Then build the app again and restart the gateway.

Map data (c) OpenStreetMap contributors, ODbL. The app shows this credit on the map.
"""
from __future__ import annotations

import argparse
import heapq
import json
import math
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUTPUTS = [ROOT / "gateway/data/map_pack.json", ROOT / "data/src/main/assets/map_pack.json"]
SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter", "https://overpass.private.coffee/api/interpreter"]
COMSATS = (33.6516, 73.1565)
CREDIT = "© OpenStreetMap contributors"
MAX_BYTES = 700_000  # The phone keeps the map in one database row, and Android reads at most 2 MB of a row.

# Road class: (rank, how the map draws it, speed when OpenStreetMap has none)
CLASSES = {
    "motorway": (6, "MAIN", 100), "trunk": (6, "MAIN", 80), "primary": (5, "MAIN", 70), "secondary": (4, "MAIN", 60), "tertiary": (3, "SECOND", 50),
    "unclassified": (2, "SECOND", 40), "residential": (1, "LOCAL", 30), "living_street": (1, "LOCAL", 20),
}


def road_class(tags: dict) -> tuple[int, str, int] | None:
    return CLASSES.get(tags.get("highway", "").removesuffix("_link"))


def metres(a, b) -> float:
    k = math.cos(math.radians((a[0] + b[0]) / 2))
    return math.hypot((a[0] - b[0]) * 111_320, (a[1] - b[1]) * 111_320 * k)


def download(box) -> dict:
    area = ",".join(f"{v:.6f}" for v in box)
    kinds = "|".join(CLASSES)
    query = f"""[out:json][timeout:90];
(way[highway~"^({kinds})(_link)?$"]({area});way[waterway~"^(river|stream|canal)$"]({area});way[natural=water]({area});
way[leisure~"^(park|garden|golf_course|pitch)$"]({area});way[landuse~"^(forest|grass|recreation_ground)$"]({area});
node[place~"^(suburb|neighbourhood|village|town|quarter|hamlet)$"]({area});nwr[amenity~"^(university|hospital)$"][name]({area}););
out body geom;"""
    data = urllib.parse.urlencode({"data": query}).encode()
    for attempt, server in enumerate(SERVERS * 2):
        print(f"Asking {urllib.parse.urlparse(server).netloc} for the streets ...")
        try:
            request = urllib.request.Request(server, data, {"User-Agent": "SAVTE-Field student project (map maker)"})
            with urllib.request.urlopen(request, timeout=120) as r:
                answer = json.load(r)
            if answer.get("elements"):
                return answer
            print("  It answered with nothing.", answer.get("remark", ""))
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, OSError) as e:
            print(f"  No luck: {e}")
        time.sleep(2 + 3 * attempt)
    sys.exit("The map servers did not answer. They are sometimes busy: check the internet connection and run this again in a few minutes.")


def simplify(points, tolerance: float):
    """Douglas-Peucker. Drops points that move the line by less than [tolerance] metres."""
    if len(points) < 3:
        return points
    k = math.cos(math.radians(points[0][0]))
    xy = [(p[1] * 111_320 * k, p[0] * 111_320) for p in points]
    keep, stack = {0, len(points) - 1}, [(0, len(points) - 1)]
    while stack:
        a, b = stack.pop()
        (ax, ay), (bx, by) = xy[a], xy[b]
        length = math.hypot(bx - ax, by - ay)
        worst, at = tolerance, None
        for i in range(a + 1, b):
            px, py = xy[i]
            d = abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / length if length else math.hypot(px - ax, py - ay)
            if d > worst:
                worst, at = d, i
        if at is not None:
            keep.add(at)
            stack += [(a, at), (at, b)]
    return [points[i] for i in sorted(keep)]


def rounded(points):
    return [[round(a, 6), round(b, 6)] for a, b in points]


def inside(p, box) -> bool:
    return box[0] <= p[0] <= box[2] and box[1] <= p[1] <= box[3]


def pieces_inside(points, box):
    """The parts of a line within the box, each keeping one point beyond the edge so it runs off the map."""
    out, now = [], []
    for i, p in enumerate(points):
        near = inside(p, box) or (i and inside(points[i - 1], box)) or (i + 1 < len(points) and inside(points[i + 1], box))
        if near:
            now.append(p)
        elif now:
            out.append(now)
            now = []
    return [line for line in [*out, now] if len(line) > 1]


def join_streets(streets):
    """Joins pieces of one street end to end, so its name is written along the whole of it."""
    groups = defaultdict(list)
    for name, kind, path in streets:
        groups[(name, kind)].append(path)
    out = []
    for (name, kind), paths in groups.items():
        if not name:
            out += [(name, kind, p) for p in paths]
            continue
        paths = [list(p) for p in paths]
        joined = True
        while joined:
            joined = False
            for i in range(len(paths)):
                for j in range(len(paths)):
                    if i != j and paths[i][-1] == paths[j][0]:
                        paths[i] += paths[j][1:]
                        del paths[j]
                        joined = True
                        break
                if joined:
                    break
        out += [(name, kind, p) for p in paths]
    return out


class Streets:
    def __init__(self, answer: dict, box):
        self.at: dict[int, tuple] = {}
        self.next: dict[int, dict[int, tuple]] = defaultdict(dict)  # node -> neighbour -> (metres, rank, speed)
        self.names: dict[int, set] = defaultdict(set)
        for e in answer["elements"]:
            kind = road_class(e.get("tags", {})) if e["type"] == "way" else None
            if not kind or "nodes" not in e:
                continue
            tags = e["tags"]
            speed = kind[2]
            if str(tags.get("maxspeed", "")).isdigit():
                speed = int(tags["maxspeed"])
            line = [(n, (g["lat"], g["lon"])) for n, g in zip(e["nodes"], e["geometry"]) if g]
            for (a, pa), (b, pb) in zip(line, line[1:]):
                if a == b or not (inside(pa, box) and inside(pb, box)):
                    continue
                self.at[a], self.at[b] = pa, pb
                d = metres(pa, pb)
                self.next[a][b] = self.next[b][a] = (d, kind[0], speed)
            for n, _ in line:
                if tags.get("name:en") or tags.get("name"):
                    self.names[n].add((kind[0], tags.get("name:en") or tags["name"]))

    def junctions(self, margin_box):
        """Every meeting of three or more roads, the busiest first."""
        found = []
        for n, roads in self.next.items():
            if len(roads) >= 3 and inside(self.at[n], margin_box):
                ranks = sorted((r[1] for r in roads.values()), reverse=True)
                found.append((ranks[0] + ranks[1] + ranks[2] * 1.5 + 0.2 * len(roads), n))
        return [n for _, n in sorted(found, key=lambda x: (-x[0], x[1]))]

    def reach(self, start: int, stops: set, limit: float):
        """Shortest drive from one camera to each camera that can be reached without passing another."""
        best, back, queue, hits = {start: 0.0}, {}, [(0.0, 0.0, start)], {}
        done = set()
        while queue:
            cost, length, n = heapq.heappop(queue)
            if n in done:
                continue
            done.add(n)
            if n in stops and n != start:
                path = [n]
                while path[-1] != start:
                    path.append(back[path[-1]])
                hits[n] = (length, path[::-1])
                continue
            for m, (d, rank, _) in self.next[n].items():
                c = cost + d * (1 + 0.25 * (6 - rank))  # Prefers main roads over cutting through houses.
                if length + d <= limit and c < best.get(m, math.inf):
                    best[m], back[m] = c, n
                    heapq.heappush(queue, (c, length + d, m))
        return hits

    def network(self, chosen: list[int], limit: float):
        links = {}
        for a in chosen:
            near = sorted(self.reach(a, set(chosen), limit).items(), key=lambda x: x[1][0])[:4]
            for b, (length, path) in near:
                links.setdefault(tuple(sorted((a, b))), (length, path if a < b else path[::-1]))
        return self.without_detours(links)

    @staticmethod
    def without_detours(links):
        """Drops a link when going through a third camera is nearly as short: the car would be seen there first."""
        kept = dict(links)
        for (a, b), (length, _) in sorted(links.items(), key=lambda x: -x[1][0]):
            others = {n for pair in kept for n in pair} - {a, b}
            via = min((kept[tuple(sorted((a, c)))][0] + kept[tuple(sorted((c, b)))][0] for c in others
                       if tuple(sorted((a, c))) in kept and tuple(sorted((c, b))) in kept), default=math.inf)
            busy = min(sum(n in pair for pair in kept) for n in (a, b))
            if via <= length * 1.25 and busy > 2:
                del kept[(a, b)]
        return kept


def around(centre, width_km: float, height_km: float):
    dy = height_km * 500 / 111_320
    dx = width_km * 500 / 111_320 / math.cos(math.radians(centre[0]))
    return centre[0] - dy, centre[1] - dx, centre[0] + dy, centre[1] + dx


def wide_box(centre, size_km: float):
    return around(centre, size_km * 1.4, size_km * 2.3)


def place_cameras(streets: Streets, box, count: int):
    size = metres((box[0], box[1]), (box[2], box[1]))
    m = 0.07
    inner = (box[0] + (box[2] - box[0]) * m, box[1] + (box[3] - box[1]) * m, box[2] - (box[2] - box[0]) * m, box[3] - (box[3] - box[1]) * m)
    candidates = streets.junctions(inner)
    best = ([], {})
    for spacing in (0.22, 0.18, 0.15, 0.12, 0.09, 0.07):
        refused: set[int] = set()
        for _ in range(60):
            chosen: list[int] = []
            for n in candidates:
                if n not in refused and all(metres(streets.at[n], streets.at[c]) >= spacing * size for c in chosen):
                    chosen.append(n)
                    if len(chosen) == count:
                        break
            links = streets.network(chosen, limit=size * 0.9)
            degree = defaultdict(int)
            for a, b in links:
                degree[a] += 1
                degree[b] += 1
            weak = [n for n in chosen if degree[n] < 2]
            whole = connected(chosen, links)
            if not weak and whole and len(chosen) > len(best[0]):
                best = (chosen, links)
            if len(best[0]) == count:
                return best
            drop = weak or ([] if whole else [chosen[-1]])
            if not drop:
                break
            refused.update(drop)
    return best


def connected(nodes, links) -> bool:
    if not nodes:
        return False
    seen, stack = {nodes[0]}, [nodes[0]]
    while stack:
        n = stack.pop()
        for a, b in links:
            other = b if a == n else a if b == n else None
            if other is not None and other not in seen:
                seen.add(other)
                stack.append(other)
    return len(seen) == len(nodes)


def camera_name(streets: Streets, n: int, places, used: set) -> str:
    names = []
    for _, name in sorted(streets.names[n], key=lambda x: (-x[0], x[1])):
        if name not in names:
            names.append(name)
    near = min(places, key=lambda p: metres(p[1], streets.at[n]), default=None)
    options = ([f"{names[0]} / {names[1]}"] if len(names) > 1 and len(names[0]) + len(names[1]) <= 34 else []) + names[:1]
    if near:
        options += [f"{names[0]}, {near[0]}"] if names else [f"Near {near[0]}"]
    base = options[-1] if options else "Junction"
    options += [f"{base} {i}" for i in range(2, 20)]
    return next(o for o in options if o not in used)


def build(answer: dict, name: str, centre, size_km: float, count: int) -> dict:
    """Cameras go in the middle. Streets are drawn further out, so a tall phone screen has no empty edges."""
    middle, box = around(centre, size_km, size_km * 1.25), wide_box(centre, size_km)
    streets = Streets(answer, middle)
    chosen, links = place_cameras(streets, middle, count)
    if len(chosen) < 4:
        sys.exit("This area has too few connected junctions for a camera network. Try a larger --size or another --centre.")
    places, water, parks, drawn = [], [], [], []
    for e in answer["elements"]:
        tags = e.get("tags", {})
        if e["type"] == "node" or tags.get("amenity") in ("university", "hospital"):
            label = tags.get("name:en") or tags.get("name")
            b = e.get("bounds")
            at = (e["lat"], e["lon"]) if "lat" in e else ((b["minlat"] + b["maxlat"]) / 2, (b["minlon"] + b["maxlon"]) / 2) if b else None
            if label and at and inside(at, box) and all(label != p[0] for p in places):
                places.append((label, at))
            continue
        if e["type"] != "way" or "geometry" not in e:
            continue
        line = [(g["lat"], g["lon"]) for g in e["geometry"] if g]
        kind = road_class(tags)
        if kind:
            drawn += [(tags.get("name:en") or tags.get("name", ""), kind[1], piece) for piece in pieces_inside(line, box)]
        elif "waterway" in tags:
            water += [rounded(simplify(p, 4)) for p in pieces_inside(line, box)]
        elif len(line) > 3 and any(inside(p, box) for p in line):
            (water if tags.get("natural") == "water" else parks).append(rounded(simplify(line, 4)))
    order = sorted(chosen, key=lambda n: (-round(streets.at[n][0], 3), streets.at[n][1]))  # C1 in the north-west, like reading a page
    ids, used, cameras = {}, set(), []
    for i, n in enumerate(order, 1):
        ids[n] = f"C{i}"
        label = camera_name(streets, n, places, used)
        used.add(label)
        cameras.append({"id": ids[n], "name": label, "lat": round(streets.at[n][0], 6), "lon": round(streets.at[n][1], 6), "online": True})
    roads = []
    for (a, b), (length, path) in sorted(links.items(), key=lambda x: sorted((int(ids[x[0][0]][1:]), int(ids[x[0][1]][1:])))):
        if int(ids[a][1:]) > int(ids[b][1:]):
            a, b, path = b, a, path[::-1]
        slowest = [streets.next[p][q] for p, q in zip(path, path[1:])]
        speed = sum(d * s for d, _, s in slowest) / sum(d for d, _, _ in slowest)
        roads.append({"id": f"R{len(roads) + 1}", "from": ids[a], "to": ids[b], "distanceM": round(length), "speedLimitKmh": max(30, 10 * round(speed / 10)),
                      "path": rounded(simplify([streets.at[n] for n in path], 2))})
    pack = {
        "version": 2, "name": name, "credit": CREDIT, "bounds": dict(zip(("south", "west", "north", "east"), (round(v, 6) for v in box))),
        "cameras": cameras, "roads": roads, "minorRoads": [], "water": water, "parks": parks,
        "places": [{"name": p[0], "lat": round(p[1][0], 6), "lon": round(p[1][1], 6)} for p in places[:24]],
        "streets": [{"name": n, "kind": k, "path": rounded(simplify(p, 2))} for n, k, p in join_streets(drawn)],
    }
    for smallest in ("LOCAL", "SECOND"):  # Only a very dense area gets here.
        if len(json.dumps(pack, ensure_ascii=False).encode()) <= MAX_BYTES:
            break
        pack["streets"] = [s for s in pack["streets"] if s["kind"] != smallest or s["name"]]
    if len(json.dumps(pack, ensure_ascii=False).encode()) > MAX_BYTES:
        sys.exit("This area has too many streets for the phone. Use a smaller --size.")
    return pack


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--centre", default=",".join(map(str, COMSATS)), help="latitude,longitude")
    p.add_argument("--size", type=float, default=4.0, help="width of the camera area in kilometres (default 4)")
    p.add_argument("--name", default="COMSATS, Islamabad")
    p.add_argument("--cameras", type=int, default=10)
    p.add_argument("--from-file", type=Path, help="use a saved answer instead of downloading")
    p.add_argument("--save", type=Path, help="also keep the raw download here")
    a = p.parse_args()
    centre = tuple(float(v) for v in a.centre.split(","))
    answer = json.loads(a.from_file.read_text(encoding="utf-8")) if a.from_file else download(wide_box(centre, a.size))
    if a.save:
        a.save.write_text(json.dumps(answer), encoding="utf-8")
    pack = build(answer, a.name, centre, a.size, a.cameras)
    text = json.dumps(pack, ensure_ascii=False, separators=(",", ":"))
    for out in OUTPUTS:
        out.write_text(text, encoding="utf-8")
    print(f"\nDone: {len(pack['streets'])} streets, {len(pack['cameras'])} cameras and {len(pack['roads'])} roads between them ({len(text.encode()) // 1024} KB).")
    for c in pack["cameras"]:
        print(f"  {c['id']:>3}  {c['name']}")
    print("\nNow press Run in Android Studio, and restart the gateway if you use it.")


if __name__ == "__main__":
    main()
