"""HTTP and WebSocket surface, version 1."""

import asyncio
import io
import uuid
from contextlib import asynccontextmanager
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, File, Header, HTTPException, Request, UploadFile, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, JSONResponse
from PIL import Image, ImageOps
from pydantic import BaseModel, Field

from . import security
from .config import Config
from .simulator import Simulator
from .store import Store, StoreError, now_ms

Color = Literal["WHITE", "BLACK", "SILVER", "GREY", "RED", "BLUE", "GREEN", "YELLOW", "BROWN", "UNKNOWN"]
Body = Literal["SEDAN", "HATCHBACK", "SUV", "PICKUP", "VAN", "UNKNOWN"]


class LoginIn(BaseModel):
    username: str = Field(min_length=1, max_length=60)
    password: str = Field(min_length=1, max_length=200)
    device: str = Field(default="", max_length=80)


class RefreshIn(BaseModel):
    refreshToken: str = Field(min_length=10, max_length=200)


class TargetIn(BaseModel):
    label: str = Field(min_length=1, max_length=60, pattern=r"\S")
    plate: str = Field(default="", max_length=14)
    plateReliable: bool = True
    make: str = Field(default="", max_length=30)
    model: str = Field(default="", max_length=30)
    color: Color = "UNKNOWN"
    body: Body = "UNKNOWN"
    marks: str = Field(default="", max_length=300)
    priority: Literal["LOW", "NORMAL", "HIGH"] = "NORMAL"


class StatusIn(BaseModel):
    status: Literal["ACTIVE", "PAUSED", "CLOSED"]


class DecisionIn(BaseModel):
    id: str = Field(min_length=8, max_length=64)
    sightingId: str
    verdict: Literal["CONFIRMED", "REJECTED", "FLAGGED"]
    note: str = Field(default="", max_length=500)
    decidedAt: int | None = None
    lat: float | None = Field(default=None, ge=-90, le=90)
    lon: float | None = Field(default=None, ge=-180, le=180)


class Hub:
    """Wakes every open stream when new events are committed."""

    def __init__(self):
        self.loop: asyncio.AbstractEventLoop | None = None
        self.waiters: set[asyncio.Event] = set()

    def notify(self) -> None:
        if self.loop and self.loop.is_running():
            self.loop.call_soon_threadsafe(lambda: [e.set() for e in list(self.waiters)])


def create_app(cfg: Config | None = None) -> FastAPI:
    cfg = cfg or Config()
    store, hub, throttle, secret = Store(cfg), Hub(), security.LoginThrottle(), cfg.secret()

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        hub.loop = asyncio.get_running_loop()
        task = asyncio.create_task(Simulator(store, cfg, hub.notify).run()) if cfg.simulate else None
        yield
        if task:
            task.cancel()
        store.db.close()

    app = FastAPI(title="SAVTE Field gateway", version="1.0", lifespan=lifespan)
    app.state.store, app.state.hub = store, hub

    @app.exception_handler(StoreError)
    async def store_error(_: Request, e: StoreError):
        return JSONResponse({"code": e.code, "message": e.message, "current": e.current}, status_code=e.status)

    def signed_in(authorization: Annotated[str | None, Header()] = None) -> dict:
        user_id = security.read_access_token(secret, (authorization or "").removeprefix("Bearer "))
        user = store.user(user_id) if user_id else None
        if not user:
            raise HTTPException(401, "Sign in again.")
        return user

    User = Annotated[dict, Depends(signed_in)]

    def session(user: dict, refresh: str) -> dict:
        token, expires = security.make_access_token(secret, user["id"], user["role"], cfg.access_minutes)
        return {"accessToken": token, "accessExpiresAt": expires, "refreshToken": refresh, "user": user, "serverTime": now_ms()}

    @app.get("/api/v1/health")
    def health():
        return {"name": "SAVTE Field gateway", "version": "1.0", "epoch": store.db.epoch, "serverTime": now_ms(), "simulating": cfg.simulate, "source": cfg.source}

    @app.post("/api/v1/auth/login")
    def login(body: LoginIn):
        if throttle.blocked(body.username):
            raise HTTPException(429, "Too many wrong passwords. Wait a minute, then try again.")
        result = store.login(body.username, body.password, body.device)
        if not result:
            throttle.fail(body.username)
            raise HTTPException(401, "Wrong username or password.")
        throttle.clear(body.username)
        hub.notify()
        return session(*result)

    @app.post("/api/v1/auth/refresh")
    def refresh(body: RefreshIn):
        result = store.rotate_refresh(body.refreshToken)
        if not result:
            raise HTTPException(401, "Sign in again.")
        return session(*result)

    @app.post("/api/v1/auth/logout", status_code=204)
    def logout(body: RefreshIn):
        store.logout(body.refreshToken)

    @app.get("/api/v1/snapshot")
    def snapshot(_: User):
        return store.snapshot()

    @app.post("/api/v1/decisions")
    def decide(body: DecisionIn, user: User):
        result = store.decide(user, body.model_dump())
        hub.notify()
        return result

    @app.put("/api/v1/targets/{target_id}")
    def save_target(target_id: str, body: TargetIn, user: User):
        if not 8 <= len(target_id) <= 64:
            raise HTTPException(422, "Bad target id.")
        result = store.save_target(user, target_id, body.model_dump())
        hub.notify()
        return result

    @app.put("/api/v1/targets/{target_id}/status")
    def target_status(target_id: str, body: StatusIn, user: User):
        result = store.set_target_status(user, target_id, body.status)
        hub.notify()
        return result

    @app.post("/api/v1/targets/{target_id}/photo")
    def target_photo(target_id: str, user: User, photo: Annotated[UploadFile, File()]):
        raw = photo.file.read(cfg.max_photo_bytes + 1)
        if len(raw) > cfg.max_photo_bytes:
            raise HTTPException(413, "That photo is larger than 8 MB.")
        try:
            image = ImageOps.exif_transpose(Image.open(io.BytesIO(raw))).convert("RGB")
        except Exception:
            raise HTTPException(415, "That file is not a photo this gateway can read.") from None
        image.thumbnail((1600, 1600))
        name = f"p-{uuid.uuid4().hex}.jpg"
        cfg.media_dir.mkdir(parents=True, exist_ok=True)
        image.save(cfg.media_dir / name, quality=88)  # re-encoding also drops EXIF, including GPS
        result = store.set_target_photo(user, target_id, name)
        hub.notify()
        return result

    @app.get("/api/v1/media/{name}")
    def media(name: str, _: User):
        path = (cfg.media_dir / name).resolve()
        if path.parent != cfg.media_dir.resolve() or not path.is_file():
            raise HTTPException(404, "No such image.")
        return FileResponse(path, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=604800, immutable"})

    @app.get("/api/v1/audit/verify")
    def verify(user: User):
        if user["role"] != "OPERATOR":
            raise HTTPException(403, "Only an operator can verify the log.")
        return store.verify_audit()

    @app.websocket("/api/v1/stream")
    async def stream(ws: WebSocket, cursor: int = 0, epoch: str = ""):
        await ws.accept()
        token = ws.headers.get("authorization", "").removeprefix("Bearer ")
        if not security.read_access_token(secret, token):
            await ws.close(4401, "Sign in again.")
            return
        if epoch != store.db.epoch or not store.can_resume(cursor):
            await ws.send_json({"type": "resync", "serverTime": now_ms()})
            await ws.close(4409, "Fetch a snapshot first.")
            return
        await ws.send_json({"type": "hello", "serverTime": now_ms(), "source": cfg.source})
        wake = asyncio.Event()
        hub.waiters.add(wake)

        async def send():
            nonlocal cursor
            while True:
                wake.clear()
                for event in store.events_after(cursor):
                    await ws.send_json(event)
                    cursor = event["seq"]
                if store.cursor() > cursor:
                    continue
                try:
                    await asyncio.wait_for(wake.wait(), 15)
                except TimeoutError:
                    if not security.read_access_token(secret, token):
                        await ws.close(4401, "Sign in again.")
                        return
                    await ws.send_json({"type": "ping", "serverTime": now_ms()})

        async def listen():
            while True:
                await ws.receive_text()

        tasks = [asyncio.create_task(send()), asyncio.create_task(listen())]
        try:
            done, _ = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
            for t in done:
                if not isinstance(t.exception(), (WebSocketDisconnect, RuntimeError, type(None))):
                    raise t.exception()
        finally:
            hub.waiters.discard(wake)
            for t in tasks:
                t.cancel()

    return app
