"""Start the gateway:  python -m savte_gateway [--host 0.0.0.0] [--port 8000] [--speed 1.0]"""
from __future__ import annotations

import argparse
import shutil
import socket

import uvicorn

from .api import create_app
from .config import Config, approval_score
from .store import set_aside_if_map_changed


def lan_address() -> str:
    """The address other devices on this network can use. No packet is sent."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("10.255.255.255", 1))
            return s.getsockname()[0]
        except OSError:
            return "127.0.0.1"


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--host", default="0.0.0.0")
    p.add_argument("--port", type=int, default=8000)
    p.add_argument("--speed", type=float, default=1.0, help="how fast the simulated cars move")
    p.add_argument("--no-simulator", action="store_true")
    p.add_argument("--reset", action="store_true", help="delete the database and images first")
    p.add_argument("--auto-approve", type=approval_score, metavar="SCORE", help="appearance needed for automatic approval with an exact plate, or off (default 0.80)", default=Config().auto_threshold)
    a = p.parse_args()
    cfg = Config(simulate=not a.no_simulator, sim_speed=a.speed, auto_threshold=a.auto_approve)
    if a.reset and cfg.var_dir.exists():
        shutil.rmtree(cfg.var_dir)
    auto = f"appearance {a.auto_approve:.2f} or more and an exact plate" if a.auto_approve is not None else "off"
    kept = set_aside_if_map_changed(cfg)
    if kept:
        print(f"\n  The map has changed, so a new database was started. The old one is in {kept.name}.")
    print(f"\n  SAVTE Field gateway\n  Phone on the same Wi-Fi : http://{lan_address()}:{a.port}\n  Android emulator        : http://10.0.2.2:{a.port}\n"
          "  Accounts                : officer / officer123,  operator / operator123\n"
          f"  Sightings come from     : {'simulated traffic' if cfg.simulate else 'the camera pipeline'}\n  Automatic approval      : {auto}\n")
    uvicorn.run(create_app(cfg), host=a.host, port=a.port, log_level="info")


if __name__ == "__main__":
    main()
