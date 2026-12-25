import io
import json
import sqlite3
import time

import pytest
from fastapi.testclient import TestClient
from PIL import Image
from starlette.websockets import WebSocketDisconnect

from savte_gateway import logic
from savte_gateway import db as database
from savte_gateway.api import create_app
from savte_gateway.config import Config
from savte_gateway.simulator import Simulator
from savte_gateway.store import set_aside_if_map_changed


@pytest.fixture
def app(tmp_path):
    return create_app(Config(var_dir=tmp_path, simulate=False))


@pytest.fixture
def client(app):
    with TestClient(app) as c:
        yield c


def sign_in(client, name="officer", password="officer123"):
    r = client.post("/api/v1/auth/login", json={"username": name, "password": password})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['accessToken']}"}, r.json()


def sight(app, target="t-seed-1", camera="C1", appearance=0.88, came_from=None, speed=54.0, plate="LEB-4B17"):
    """The plate is one character off by default, so the sighting waits for a person."""
    return app.state.store.add_sighting(target, camera, appearance=appearance, plate_guess=plate, body="SEDAN", color="WHITE", type_score=0.95,
                                        heading=90, speed_kmh=speed, came_from=came_from, evidence=[])


def decision(sighting, verdict, n=1, **extra):
    return {"id": f"decision-{n:04d}", "sightingId": sighting["id"], "verdict": verdict, **extra}


def test_window_matches_the_report():
    lo, hi = logic.travel_bounds_s(400, 54)
    assert (round(lo, 1), round(hi, 1)) == (18.3, 38.6)
    lo, hi = logic.travel_bounds_s(400)
    assert (round(lo, 1), round(hi, 1)) == (16.2, 51.0)


def test_fusion_ignores_missing_signals():
    assert logic.fuse(0.9, None, None, 0.9) == 0.9
    assert logic.fuse(0.9, 0.0, None, 0.9) < 0.65


def test_plate_similarity():
    assert logic.plate_similarity("LEB-4817", "leb 4817") == 1
    assert 0.8 < logic.plate_similarity("LEB-4817", "LEB-4B17") < 1


def test_login_rejects_and_throttles(client):
    for _ in range(5):
        assert client.post("/api/v1/auth/login", json={"username": "officer", "password": "no"}).status_code == 401
    assert client.post("/api/v1/auth/login", json={"username": "officer", "password": "officer123"}).status_code == 429


def test_everything_needs_a_token(client):
    assert client.get("/api/v1/snapshot").status_code == 401
    assert client.get("/api/v1/media/x.jpg").status_code == 401


def test_refresh_token_works_once_and_reuse_ends_the_session(client):
    _, first = sign_in(client)
    second = client.post("/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]})
    assert second.status_code == 200
    assert client.post("/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}).status_code == 401
    assert client.post("/api/v1/auth/refresh", json={"refreshToken": second.json()["refreshToken"]}).status_code == 401


def test_sighting_arms_every_branch_ahead(app):
    s = sight(app, camera="C2", came_from="C1")
    windows = [e["data"] for e in app.state.store.events_after(0) if e["type"] == "window" and e["data"]["sightingId"] == s["id"]]
    assert {w["toCameraId"] for w in windows} == {"C3", "C4"}


def test_thresholds(app):
    assert sight(app, appearance=0.70) is None  # below the search threshold and no window
    sight(app, camera="C1", appearance=0.9)
    store = app.state.store
    with store.db.tx() as c:
        c.execute("UPDATE windows SET start_at = departed_at - 1000")
    inside = sight(app, camera="C2", appearance=0.70, came_from="C1")
    assert inside["withinWindow"] and inside["threshold"] == 0.67 and inside["signals"]["timing"] is not None


def test_decision_is_idempotent_and_updates_the_target(app, client):
    h, _ = sign_in(client)
    s = sight(app)
    body = decision(s, "CONFIRMED", note="Seen at the lights")
    assert client.post("/api/v1/decisions", json=body, headers=h).json()["status"] == "CONFIRMED"
    assert client.post("/api/v1/decisions", json=body, headers=h).status_code == 200
    assert app.state.store.db.one("SELECT count(*) FROM decisions")[0] == 1
    assert app.state.store.target("t-seed-1")["lastCameraId"] == "C1"


def test_second_officer_gets_a_conflict_but_operator_overrides(app, client):
    h1, _ = sign_in(client)
    h2, _ = sign_in(client, "ayesha")
    op, _ = sign_in(client, "operator", "operator123")
    s = sight(app)
    client.post("/api/v1/decisions", json=decision(s, "CONFIRMED", 1), headers=h1)
    r = client.post("/api/v1/decisions", json=decision(s, "REJECTED", 2), headers=h2)
    assert r.status_code == 409 and r.json()["current"]["status"] == "CONFIRMED"
    assert client.post("/api/v1/decisions", json=decision(s, "REJECTED", 3), headers=op).json()["status"] == "REJECTED"
    assert app.state.store.target("t-seed-1")["lastCameraId"] is None


def test_rejecting_cancels_the_windows_it_opened(app, client):
    h, _ = sign_in(client)
    s = sight(app)
    client.post("/api/v1/decisions", json=decision(s, "REJECTED"), headers=h)
    assert app.state.store.db.one("SELECT count(*) FROM windows WHERE state='ARMED'")[0] == 0


def test_roles(client):
    officer, _ = sign_in(client)
    operator, _ = sign_in(client, "operator", "operator123")
    assert client.put("/api/v1/targets/t-seed-1/status", json={"status": "PAUSED"}, headers=officer).status_code == 403
    assert client.put("/api/v1/targets/t-seed-1/status", json={"status": "PAUSED"}, headers=operator).json()["status"] == "PAUSED"
    assert client.get("/api/v1/audit/verify", headers=officer).status_code == 403


def test_target_with_photo(client):
    h, _ = sign_in(client)
    r = client.put("/api/v1/targets/target-new-1", json={"label": "Blue van", "plate": "abc-123", "color": "BLUE", "body": "VAN"}, headers=h)
    assert r.json()["plate"] == "ABC-123"
    buf = io.BytesIO()
    Image.new("RGB", (40, 30), "blue").save(buf, "PNG")
    r = client.post("/api/v1/targets/target-new-1/photo", files={"photo": ("x.png", buf.getvalue(), "image/png")}, headers=h)
    assert client.get(r.json()["photoUrl"], headers=h).headers["content-type"] == "image/jpeg"
    assert client.post("/api/v1/targets/target-new-1/photo", files={"photo": ("x.png", b"nope", "image/png")}, headers=h).status_code == 415
    assert client.put("/api/v1/targets/target-new-2", json={"label": "   "}, headers=h).status_code == 422


def test_audit_chain_is_append_only_and_detects_tampering(app, client):
    op, _ = sign_in(client, "operator", "operator123")
    store = app.state.store
    with pytest.raises(sqlite3.IntegrityError):
        store.db.conn.execute("UPDATE audit_log SET detail='x' WHERE seq=1")
    assert client.get("/api/v1/audit/verify", headers=op).json()["valid"]
    store.db.conn.execute("DROP TRIGGER audit_no_update")
    store.db.conn.execute("UPDATE audit_log SET detail='x' WHERE seq=2")
    assert client.get("/api/v1/audit/verify", headers=op).json() == {"valid": False, "entries": 1, "brokenAt": 2}


def test_stream_resumes_from_a_cursor(app, client):
    h, _ = sign_in(client)
    snap = client.get("/api/v1/snapshot", headers=h).json()
    s = sight(app)  # happens while the phone is offline
    with client.websocket_connect(f"/api/v1/stream?cursor={snap['cursor']}&epoch={snap['epoch']}", headers=h) as ws:
        assert ws.receive_json()["type"] == "hello"
        first = ws.receive_json()
        assert first["type"] == "sighting" and first["data"]["id"] == s["id"] and first["seq"] == snap["cursor"] + 1


def test_stream_asks_for_a_resync_when_the_database_changed(client):
    h, _ = sign_in(client)
    with client.websocket_connect("/api/v1/stream?cursor=3&epoch=other", headers=h) as ws:
        assert ws.receive_json()["type"] == "resync"
        with pytest.raises(WebSocketDisconnect) as e:
            ws.receive_json()
        assert e.value.code == 4409


def test_stream_refuses_a_bad_token(client):
    with client.websocket_connect("/api/v1/stream", headers={"Authorization": "Bearer nope"}) as ws:
        with pytest.raises(WebSocketDisconnect) as e:
            ws.receive_json()
        assert e.value.code == 4401


def test_exact_plate_and_high_appearance_need_no_person(app, client):
    h, _ = sign_in(client)
    s = sight(app, appearance=0.80, plate="LEB-4817")
    assert (s["status"], s["automatic"], s["decidedBy"]) == ("CONFIRMED", True, "SAVTE")
    assert app.state.store.target("t-seed-1")["lastCameraId"] == "C1"
    audit = client.get("/api/v1/snapshot", headers=h).json()["audit"][0]
    assert audit["action"] == "SIGHTING_AUTO" and audit["actor"] == "SAVTE"


@pytest.mark.parametrize("appearance, plate", [(0.799, "LEB-4817"), (0.95, "LEB-4B17"), (0.95, "")])
def test_anything_less_waits(app, appearance, plate):
    assert sight(app, appearance=appearance, plate=plate)["status"] == "PENDING"


def test_a_plate_that_may_be_false_never_approves(app, client):
    op, _ = sign_in(client, "operator", "operator123")
    client.put("/api/v1/targets/t-seed-1", json={"label": "Corolla", "plate": "LEB-4817", "plateReliable": False}, headers=op)
    assert sight(app, appearance=0.95, plate="LEB-4817")["status"] == "PENDING"


def test_the_rule_can_be_switched_off(tmp_path):
    app = create_app(Config(var_dir=tmp_path, simulate=False, auto_threshold=None))
    assert sight(app, appearance=0.99, plate="LEB-4817")["status"] == "PENDING"


def test_an_officer_may_question_an_automatic_approval_but_not_reject_it(app, client):
    h, _ = sign_in(client)
    s = sight(app, plate="LEB-4817")
    assert client.post("/api/v1/decisions", json=decision(s, "REJECTED", 1), headers=h).status_code == 409
    r = client.post("/api/v1/decisions", json=decision(s, "FLAGGED", 2), headers=h).json()
    assert (r["status"], r["automatic"], r["decidedBy"]) == ("FLAGGED", False, "Hamza Khan")
    assert app.state.store.target("t-seed-1")["lastCameraId"] is None
    assert client.post("/api/v1/decisions", json=decision(s, "REJECTED", 3), headers=h).json()["status"] == "REJECTED"


def test_the_automatic_account_cannot_sign_in(client):
    assert client.post("/api/v1/auth/login", json={"username": "savte-auto", "password": " "}).status_code == 401


def test_a_version_1_database_is_upgraded(tmp_path):
    path = tmp_path / "gateway.db"
    old = sqlite3.connect(path)
    schema = (database.Path(database.__file__).parent / "schema.sql").read_text(encoding="utf-8")
    start = schema.index("DEFAULT '',\n  automatic")
    old.executescript(schema[:start] + "DEFAULT ''\n" + schema[schema.index(") STRICT;", start):])
    old.execute("INSERT INTO meta VALUES ('epoch', 'kept')")
    old.execute("PRAGMA user_version = 1")
    old.commit()
    old.close()
    app = create_app(Config(var_dir=tmp_path, simulate=False))
    assert app.state.store.db.epoch == "kept"
    assert sight(app, plate="LEB-4817")["automatic"]


def test_a_new_map_sets_the_old_database_aside(tmp_path):
    cfg = Config(var_dir=tmp_path / "var", simulate=False)
    create_app(cfg).state.store.db.close()
    assert set_aside_if_map_changed(cfg) is None
    pack = json.loads(cfg.map_file.read_text(encoding="utf-8"))
    pack["roads"][0]["distanceM"] += 50
    other = tmp_path / "map.json"
    other.write_text(json.dumps(pack), encoding="utf-8")
    cfg.map_file = other
    kept = set_aside_if_map_changed(cfg)
    assert (kept / "gateway.db").exists() and not cfg.db_path.exists()


def test_the_phone_is_told_where_sightings_come_from(client):
    h, _ = sign_in(client)
    snap = client.get("/api/v1/snapshot", headers=h).json()
    assert snap["source"] == "CAMERAS"
    with client.websocket_connect(f"/api/v1/stream?cursor={snap['cursor']}&epoch={snap['epoch']}", headers=h) as ws:
        assert ws.receive_json()["source"] == "CAMERAS"


def test_simulator_reports_and_draws_evidence(tmp_path):
    cfg = Config(var_dir=tmp_path, simulate=False, sim_speed=400)
    store = create_app(cfg).state.store
    sim, total = Simulator(store, cfg, lambda: None, seed=4), 0
    until = time.time() + 6
    while total < 6 and time.time() < until:
        total += sim.step()
        time.sleep(0.02)
    assert total >= 6
    assert len(list(cfg.media_dir.glob("*.jpg"))) >= 12
