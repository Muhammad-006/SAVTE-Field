"""Everything the gateway can do to its data. Each public method is one transaction.

Every change writes an event row in the same transaction. The stream endpoint reads that
table, so a phone never hears about a change that was rolled back, and never misses one.
"""
from __future__ import annotations

import hashlib
import json
import sqlite3
import time
import uuid
from contextlib import closing
from pathlib import Path

from . import logic, security
from .config import Config
from .db import Database

SEED_USERS = [
    ("u-operator", "operator", "Sana Malik", "OPERATOR", "OP-07", "Command room", "operator123"),
    ("u-officer", "officer", "Hamza Khan", "OFFICER", "FO-214", "North patrol", "officer123"),
    ("u-officer2", "ayesha", "Ayesha Raza", "OFFICER", "FO-231", "Ring road patrol", "officer123"),
]
# Signs automatic approvals in the log. It has no password and cannot sign in.
SYSTEM = ("u-system", "savte-auto", "SAVTE", "OPERATOR", "AUTO", "Automatic approval")
SEED_TARGETS = [
    ("t-seed-1", "White Corolla, stolen", "LEB-4817", "Toyota", "Corolla", "WHITE", "SEDAN", "Dent on the rear left door", "HIGH"),
    ("t-seed-2", "Black Hilux", "KDA-3309", "Toyota", "Hilux", "BLACK", "PICKUP", "Roof bar with two lamps", "NORMAL"),
    ("t-seed-3", "Red Cultus", "RIM-9042", "Suzuki", "Cultus", "RED", "HATCHBACK", "Cracked tail lamp", "NORMAL"),
]


def now_ms() -> int:
    return int(time.time() * 1000)


class StoreError(Exception):
    def __init__(self, status: int, code: str, message: str, current: dict | None = None):
        super().__init__(message)
        self.status, self.code, self.message, self.current = status, code, message, current


def set_aside_if_map_changed(cfg: Config) -> Path | None:
    """Old sightings point at cameras and roads of the old map, so a new map starts a new database.

    The old folder is renamed, never deleted. Returns its new place, or None when nothing had to move.
    """
    if not cfg.db_path.exists():
        return None
    pack = json.loads(Path(cfg.map_file).read_text(encoding="utf-8"))
    with closing(sqlite3.connect(cfg.db_path)) as c:
        try:
            old = {(r[0], r[1], r[2], round(r[3])) for r in c.execute("SELECT id, camera_a, camera_b, distance_m FROM roads")}
        except sqlite3.OperationalError:
            return None
    if not old or old == {(r["id"], r["from"], r["to"], round(r["distanceM"])) for r in pack["roads"]}:
        return None
    kept = cfg.var_dir.with_name(f"{cfg.var_dir.name}-old-{time.strftime('%Y%m%d-%H%M%S')}")
    cfg.var_dir.rename(kept)
    return kept


class Store:
    def __init__(self, cfg: Config, db: Database | None = None):
        self.cfg = cfg
        self.db = db or Database(cfg.db_path)
        self.map_pack = json.loads(Path(cfg.map_file).read_text(encoding="utf-8"))
        self._seed()

    # ---------------------------------------------------------------- seed
    def _seed(self) -> None:
        with self.db.tx() as c:
            for cam in self.map_pack["cameras"]:
                c.execute("INSERT INTO cameras(id,name,lat,lon) VALUES(?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name, lat=excluded.lat, lon=excluded.lon",
                          (cam["id"], cam["name"], cam["lat"], cam["lon"]))
            for r in self.map_pack["roads"]:
                c.execute("INSERT INTO roads VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET distance_m=excluded.distance_m, speed_limit_kmh=excluded.speed_limit_kmh",
                          (r["id"], r["from"], r["to"], r["distanceM"], r["speedLimitKmh"]))
            first_run = not c.execute("SELECT count(*) FROM users").fetchone()[0]
            c.execute("INSERT OR IGNORE INTO users(id,username,display_name,role,badge,unit,password_hash,active) VALUES(?,?,?,?,?,?,'',0)", SYSTEM)
            if not first_run:
                return
            for uid, name, display, role, badge, unit, password in SEED_USERS:
                c.execute("INSERT INTO users(id,username,display_name,role,badge,unit,password_hash) VALUES(?,?,?,?,?,?,?)",
                          (uid, name, display, role, badge, unit, security.hash_password(password)))
            operator = self.user("u-operator")
            for tid, label, plate, make, model, color, body, marks, priority in SEED_TARGETS:
                self.save_target(operator, tid, dict(label=label, plate=plate, make=make, model=model, color=color, body=body,
                                                     marks=marks, priority=priority, plateReliable=True))

    # ---------------------------------------------------------------- users
    def user(self, user_id: str) -> dict | None:
        r = self.db.one("SELECT * FROM users WHERE id=? AND active=1", user_id)
        return self._user(r) if r else None

    @staticmethod
    def _user(r) -> dict:
        return {"id": r["id"], "username": r["username"], "displayName": r["display_name"], "role": r["role"], "badge": r["badge"], "unit": r["unit"]}

    def login(self, username: str, password: str, device: str) -> tuple[dict, str] | None:
        r = self.db.one("SELECT * FROM users WHERE username=? AND active=1", username.strip())
        ok = security.verify_password(password, r["password_hash"] if r else security.DUMMY_HASH)
        if not r or not ok:
            return None
        user = self._user(r)
        with self.db.tx() as c:
            token = self._issue_refresh(c, user["id"], device)
            self._audit(c, user, "SIGNED_IN", "user", user["id"], device)
        return user, token

    def _issue_refresh(self, c, user_id: str, device: str) -> str:
        token, digest = security.new_refresh_token()
        c.execute("INSERT INTO refresh_tokens(token_hash,user_id,device,expires_at) VALUES(?,?,?,?)",
                  (digest, user_id, device[:80], now_ms() + self.cfg.refresh_days * 86_400_000))
        return token

    def rotate_refresh(self, token: str) -> tuple[dict, str] | None:
        """Each refresh token works once. Using a spent one ends every session of that user."""
        with self.db.tx() as c:
            r = c.execute("SELECT * FROM refresh_tokens WHERE token_hash=?", (security.hash_refresh(token),)).fetchone()
            if not r:
                return None
            if r["revoked_at"]:
                c.execute("UPDATE refresh_tokens SET revoked_at=? WHERE user_id=? AND revoked_at IS NULL", (now_ms(), r["user_id"]))
                return None
            user = self.user(r["user_id"])
            if r["expires_at"] < now_ms() or not user:
                return None
            c.execute("UPDATE refresh_tokens SET revoked_at=? WHERE token_hash=?", (now_ms(), r["token_hash"]))
            return user, self._issue_refresh(c, user["id"], r["device"])

    def logout(self, token: str) -> None:
        with self.db.tx() as c:
            c.execute("UPDATE refresh_tokens SET revoked_at=? WHERE token_hash=? AND revoked_at IS NULL", (now_ms(), security.hash_refresh(token)))

    # ---------------------------------------------------------------- events and audit
    def _event(self, c, type_: str, data: dict) -> None:
        seq = c.execute("INSERT INTO events(at,type,data) VALUES(?,?,?)", (now_ms(), type_, json.dumps(data))).lastrowid
        if seq % 500 == 0:
            c.execute("DELETE FROM events WHERE seq <= ?", (seq - self.cfg.events_kept,))

    def _audit(self, c, user: dict, action: str, entity: str, entity_id: str, detail: str = "") -> None:
        prev = c.execute("SELECT hash FROM audit_log ORDER BY seq DESC LIMIT 1").fetchone()
        prev_hash, at = (prev[0] if prev else "0" * 64), now_ms()
        digest = self._chain(prev_hash, at, user["id"], action, entity, entity_id, detail)
        seq = c.execute("INSERT INTO audit_log(at,user_id,actor,role,action,entity,entity_id,detail,prev_hash,hash) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        (at, user["id"], user["displayName"], user["role"], action, entity, entity_id, detail, prev_hash, digest)).lastrowid
        self._event(c, "audit", self._audit_json(c.execute("SELECT * FROM audit_log WHERE seq=?", (seq,)).fetchone()))

    @staticmethod
    def _chain(*parts) -> str:
        return hashlib.sha256("\x1f".join(map(str, parts)).encode()).hexdigest()

    @staticmethod
    def _audit_json(r) -> dict:
        return {"seq": r["seq"], "at": r["at"], "userId": r["user_id"], "actor": r["actor"], "role": r["role"], "action": r["action"],
                "entity": r["entity"], "entityId": r["entity_id"], "detail": r["detail"], "hash": r["hash"]}

    def verify_audit(self) -> dict:
        prev, count = "0" * 64, 0
        for r in self.db.all("SELECT * FROM audit_log ORDER BY seq"):
            if r["prev_hash"] != prev or r["hash"] != self._chain(prev, r["at"], r["user_id"], r["action"], r["entity"], r["entity_id"], r["detail"]):
                return {"valid": False, "entries": count, "brokenAt": r["seq"]}
            prev, count = r["hash"], count + 1
        return {"valid": True, "entries": count, "brokenAt": None}

    def events_after(self, cursor: int, limit: int = 200) -> list[dict]:
        return [{"seq": r["seq"], "type": r["type"], "data": json.loads(r["data"])}
                for r in self.db.all("SELECT * FROM events WHERE seq>? ORDER BY seq LIMIT ?", cursor, limit)]

    def cursor(self) -> int:
        return self.db.one("SELECT coalesce(max(seq),0) FROM events")[0]

    def can_resume(self, cursor: int) -> bool:
        first = self.db.one("SELECT coalesce(min(seq),0) FROM events")[0]
        return first - 1 <= cursor <= self.cursor()

    def snapshot(self) -> dict:
        with self.db.tx() as c:
            return {
                "epoch": self.db.epoch, "cursor": self.cursor(), "serverTime": now_ms(), "source": self.cfg.source, "map": self.map_pack,
                "targets": [self._target_json(r) for r in c.execute("SELECT * FROM targets")],
                "sightings": [self._sighting_json(c, r) for r in c.execute("SELECT * FROM sightings ORDER BY seen_at DESC LIMIT 300")],
                "windows": [self._window_json(r) for r in c.execute("SELECT * FROM windows WHERE state='ARMED'")],
                "audit": [self._audit_json(r) for r in c.execute("SELECT * FROM audit_log ORDER BY seq DESC LIMIT 200")],
            }

    # ---------------------------------------------------------------- targets
    @staticmethod
    def _target_json(r) -> dict:
        return {"id": r["id"], "label": r["label"], "plate": r["plate"], "plateReliable": bool(r["plate_reliable"]), "make": r["make"],
                "model": r["model"], "color": r["color"], "body": r["body"], "marks": r["marks"], "priority": r["priority"], "status": r["status"],
                "photoUrl": f"/api/v1/media/{r['photo']}" if r["photo"] else None, "lastCameraId": r["last_camera"], "lastSeenAt": r["last_seen_at"],
                "createdBy": r["created_by"], "createdAt": r["created_at"], "updatedAt": r["updated_at"]}

    def target(self, target_id: str) -> dict:
        r = self.db.one("SELECT * FROM targets WHERE id=?", target_id)
        if not r:
            raise StoreError(404, "not_found", "That target no longer exists.")
        return self._target_json(r)

    def targets(self, status: str = "ACTIVE") -> list[dict]:
        return [self._target_json(r) for r in self.db.all("SELECT * FROM targets WHERE status=?", status)]

    def save_target(self, user: dict, target_id: str, body: dict) -> dict:
        with self.db.tx() as c:
            old = c.execute("SELECT * FROM targets WHERE id=?", (target_id,)).fetchone()
            if old and user["role"] != "OPERATOR" and old["created_by"] != user["id"]:
                raise StoreError(403, "forbidden", "Only an operator or the officer who made this target can edit it.")
            t = now_ms()
            values = (body["label"].strip(), body.get("plate", "").strip().upper(), int(body.get("plateReliable", True)), body.get("make", "").strip(),
                      body.get("model", "").strip(), body.get("color", "UNKNOWN"), body.get("body", "UNKNOWN"), body.get("marks", "").strip(),
                      body.get("priority", "NORMAL"))
            if old:
                c.execute("UPDATE targets SET label=?,plate=?,plate_reliable=?,make=?,model=?,color=?,body=?,marks=?,priority=?,updated_at=? WHERE id=?",
                          (*values, t, target_id))
            else:
                c.execute("INSERT INTO targets(label,plate,plate_reliable,make,model,color,body,marks,priority,id,created_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                          (*values, target_id, user["id"], t, t))
            self._audit(c, user, "TARGET_EDITED" if old else "TARGET_ADDED", "target", target_id, body["label"].strip())
            return self._push_target(c, target_id)

    def _push_target(self, c, target_id: str) -> dict:
        data = self._target_json(c.execute("SELECT * FROM targets WHERE id=?", (target_id,)).fetchone())
        self._event(c, "target", data)
        return data

    def set_target_status(self, user: dict, target_id: str, status: str) -> dict:
        if user["role"] != "OPERATOR":
            raise StoreError(403, "forbidden", "Only an operator can pause or close a target.")
        with self.db.tx() as c:
            current = self.target(target_id)
            if current["status"] == status:
                return current
            c.execute("UPDATE targets SET status=?, updated_at=? WHERE id=?", (status, now_ms(), target_id))
            if status != "ACTIVE":
                self._end_windows(c, "target_id=?", (target_id,), "CANCELLED")
            self._audit(c, user, f"TARGET_{status}", "target", target_id, current["label"])
            return self._push_target(c, target_id)

    def set_target_photo(self, user: dict, target_id: str, filename: str) -> dict:
        with self.db.tx() as c:
            label = self.target(target_id)["label"]
            c.execute("UPDATE targets SET photo=?, updated_at=? WHERE id=?", (filename, now_ms(), target_id))
            self._audit(c, user, "PHOTO_ADDED", "target", target_id, label)
            return self._push_target(c, target_id)

    # ---------------------------------------------------------------- sightings and windows
    def _sighting_json(self, c, r) -> dict:
        who = c.execute("SELECT display_name FROM users WHERE id=?", (r["decided_by"],)).fetchone() if r["decided_by"] else None
        return {"id": r["id"], "targetId": r["target_id"], "cameraId": r["camera_id"], "seenAt": r["seen_at"], "plateGuess": r["plate_guess"],
                "body": r["body"], "color": r["color"], "headingDeg": r["heading_deg"],
                "signals": {"appearance": r["s_appearance"], "plate": r["s_plate"], "type": r["s_type"], "timing": r["s_timing"]},
                "threshold": r["threshold"], "confidence": r["confidence"], "withinWindow": bool(r["within_window"]),
                "evidence": json.loads(r["evidence"]), "status": r["status"], "decidedBy": who[0] if who else None,
                "decidedAt": r["decided_at"], "note": r["note"], "automatic": bool(r["automatic"])}

    @staticmethod
    def _window_json(r) -> dict:
        return {"id": r["id"], "targetId": r["target_id"], "sightingId": r["sighting_id"], "roadId": r["road_id"], "fromCameraId": r["from_camera"],
                "toCameraId": r["to_camera"], "departedAt": r["departed_at"], "startAt": r["start_at"], "endAt": r["end_at"],
                "probability": r["probability"], "state": r["state"]}

    def _push_sighting(self, c, sighting_id: str) -> dict:
        data = self._sighting_json(c, c.execute("SELECT * FROM sightings WHERE id=?", (sighting_id,)).fetchone())
        self._event(c, "sighting", data)
        return data

    def _end_windows(self, c, where: str, args: tuple, state: str) -> None:
        for r in c.execute(f"SELECT id FROM windows WHERE state='ARMED' AND {where}", args).fetchall():
            c.execute("UPDATE windows SET state=? WHERE id=?", (state, r["id"]))
            self._event(c, "window", self._window_json(c.execute("SELECT * FROM windows WHERE id=?", (r["id"],)).fetchone()))

    def expire_windows(self) -> None:
        if self.db.one("SELECT 1 FROM windows WHERE state='ARMED' AND end_at<? LIMIT 1", now_ms()):
            with self.db.tx() as c:
                self._end_windows(c, "end_at<?", (now_ms(),), "EXPIRED")

    def branches(self, camera_id: str) -> list[dict]:
        return [{"road": r["id"], "to": r["camera_b"] if r["camera_a"] == camera_id else r["camera_a"], "distance": r["distance_m"], "limit": r["speed_limit_kmh"]}
                for r in self.db.all("SELECT * FROM roads WHERE camera_a=? OR camera_b=?", camera_id, camera_id)]

    def add_sighting(self, target_id: str, camera_id: str, *, appearance: float, plate_guess: str, body: str, color: str, type_score: float,
                     heading: float, speed_kmh: float | None, came_from: str | None, evidence) -> dict | None:
        """Scores one camera match the way the command node does, then arms the cameras ahead."""
        with self.db.tx() as c:
            seen = now_ms()
            target = self.target(target_id)
            window = c.execute("SELECT * FROM windows WHERE target_id=? AND to_camera=? AND state='ARMED' AND ? BETWEEN start_at AND end_at ORDER BY probability DESC LIMIT 1",
                               (target_id, camera_id, seen)).fetchone()
            threshold = logic.WINDOW_THRESHOLD if window else logic.SEARCH_THRESHOLD
            if appearance < threshold or target["status"] != "ACTIVE":
                return None
            plate = logic.plate_similarity(plate_guess, target["plate"]) if plate_guess and target["plate"] and target["plateReliable"] else None
            timing = None
            if window:
                middle, half = (window["start_at"] + window["end_at"]) / 2, (window["end_at"] - window["start_at"]) / 2
                timing = round(1 - 0.5 * abs(seen - middle) / half, 4)
            confidence = logic.fuse(appearance, plate, timing, type_score)
            sid = f"s-{uuid.uuid4().hex[:12]}"
            files = evidence(sid) if callable(evidence) else evidence
            c.execute("""INSERT INTO sightings(id,target_id,camera_id,seen_at,plate_guess,body,color,heading_deg,s_appearance,s_plate,s_type,s_timing,threshold,confidence,within_window,evidence)
                         VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                      (sid, target_id, camera_id, seen, plate_guess, body, color, heading, appearance, plate, type_score, timing, threshold, confidence, int(bool(window)), json.dumps(files)))
            if logic.approves_itself(appearance, plate, target["plateReliable"], self.cfg.auto_threshold):
                self._approve(c, sid, seen, f"{target['label']} at {self._camera_name(c, camera_id)}. Appearance {appearance:.0%}, exact plate")
            data = self._push_sighting(c, sid)
            # A newer sighting replaces the old guesses about where this target is heading.
            if window:
                self._end_windows(c, "id=?", (window["id"],), "HIT")
            self._end_windows(c, "target_id=?", (target_id,), "CANCELLED")
            ahead = [b for b in self.branches(camera_id) if b["to"] != came_from] or self.branches(camera_id)
            for b in ahead:
                lo, hi = logic.travel_bounds_s(b["distance"] / self.cfg.sim_speed, speed_kmh)  # shorter roads = faster replay
                wid = f"w-{uuid.uuid4().hex[:12]}"
                c.execute("INSERT INTO windows(id,target_id,sighting_id,road_id,from_camera,to_camera,departed_at,start_at,end_at,probability) VALUES(?,?,?,?,?,?,?,?,?,?)",
                          (wid, target_id, sid, b["road"], camera_id, b["to"], seen, seen + int(lo * 1000), seen + int(hi * 1000), round(1 / len(ahead), 3)))
                self._event(c, "window", self._window_json(c.execute("SELECT * FROM windows WHERE id=?", (wid,)).fetchone()))
            return data

    @staticmethod
    def _camera_name(c, camera_id: str) -> str:
        return c.execute("SELECT name FROM cameras WHERE id=?", (camera_id,)).fetchone()[0]

    def _approve(self, c, sighting_id: str, at: int, detail: str) -> None:
        """Confirms without a person. It is written down like any other decision, so it can be checked and overruled."""
        system = {"id": SYSTEM[0], "displayName": SYSTEM[2], "role": SYSTEM[3]}
        c.execute("INSERT INTO decisions(id,sighting_id,user_id,verdict,decided_at,received_at) VALUES(?,?,?,'CONFIRMED',?,?)", (f"auto-{sighting_id}", sighting_id, SYSTEM[0], at, at))
        c.execute("UPDATE sightings SET status='CONFIRMED', decided_by=?, decided_at=?, automatic=1 WHERE id=?", (SYSTEM[0], at, sighting_id))
        self._audit(c, system, "SIGHTING_AUTO", "sighting", sighting_id, detail)
        self._refresh_last_seen(c, sighting_id)

    def _refresh_last_seen(self, c, sighting_id: str) -> None:
        target_id = c.execute("SELECT target_id FROM sightings WHERE id=?", (sighting_id,)).fetchone()[0]
        last = c.execute("SELECT camera_id, seen_at FROM sightings WHERE target_id=? AND status='CONFIRMED' ORDER BY seen_at DESC LIMIT 1", (target_id,)).fetchone()
        c.execute("UPDATE targets SET last_camera=?, last_seen_at=? WHERE id=?", (last["camera_id"] if last else None, last["seen_at"] if last else None, target_id))
        self._push_target(c, target_id)

    def decide(self, user: dict, d: dict) -> dict:
        """Applies one verdict. Sending the same decision id again returns the same answer."""
        with self.db.tx() as c:
            row = c.execute("SELECT * FROM sightings WHERE id=?", (d["sightingId"],)).fetchone()
            if not row:
                raise StoreError(404, "not_found", "That sighting no longer exists.")
            current = self._sighting_json(c, row)
            if c.execute("SELECT 1 FROM decisions WHERE id=?", (d["id"],)).fetchone():
                return current
            settled = row["status"] in ("CONFIRMED", "REJECTED")
            # Anyone may question what no person has looked at. Only an operator may overrule a colleague.
            questioned = row["automatic"] and d["verdict"] == "FLAGGED"
            if settled and user["role"] != "OPERATOR" and not questioned:
                raise StoreError(409, "already_decided", f"{current['decidedBy']} already marked this {row['status'].lower()}.", current)
            t = now_ms()
            decided_at = min(d.get("decidedAt") or t, t)
            c.execute("INSERT INTO decisions(id,sighting_id,user_id,verdict,note,decided_at,received_at,lat,lon,overrides) VALUES(?,?,?,?,?,?,?,?,?,?)",
                      (d["id"], row["id"], user["id"], d["verdict"], d.get("note", ""), decided_at, t, d.get("lat"), d.get("lon"), row["status"] if settled else None))
            c.execute("UPDATE sightings SET status=?, decided_by=?, decided_at=?, note=?, automatic=0 WHERE id=?", (d["verdict"], user["id"], decided_at, d.get("note", ""), row["id"]))
            if d["verdict"] == "REJECTED":
                self._end_windows(c, "sighting_id=?", (row["id"],), "CANCELLED")
            camera = self._camera_name(c, row["camera_id"])
            label = self.target(row["target_id"])["label"]
            detail = f"{label} at {camera}" + (f". {d['note']}" if d.get("note") else "")
            self._audit(c, user, f"SIGHTING_{d['verdict']}", "sighting", row["id"], detail)
            self._refresh_last_seen(c, row["id"])
            return self._push_sighting(c, row["id"])
