import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path

from simulator.generator import validate
from simulator.runtime import PORTS

ROOT = Path("/run/stayready")
MODES = ("demo", "random", "chaos")


def configure():
    selected = [name for name in MODES if (ROOT / name).exists()]
    mode = selected[0] if selected else ""
    requested = os.environ.get("REQUESTED_PROFILES", "")
    if len(selected) > 1 or (requested and requested != mode):
        sys.exit("COMPOSE_PROFILES 또는 --profile에 시뮬레이션 모드 하나만 지정하세요.")
    if mode:
        try:
            validate(dict(os.environ, SIM_MODE=mode))
            clock = datetime.fromisoformat(os.environ["E2E_CLOCK"])
        except (ValueError, OverflowError) as error:
            key = str(error)
            field = key if key in os.environ else "E2E_CLOCK"
            sys.exit(f"{field} 형식 또는 범위 오류")
        anchor = ROOT / f"{mode}.origin"
        if not anchor.exists():
            anchor.write_text(datetime.now(timezone.utc).isoformat())
    else:
        clock = datetime.now(timezone.utc)
        anchor = ROOT / "default.origin"
        anchor.write_text(clock.isoformat())
    urls = {service: f"http://simulator:{port}" for service, port in PORTS.items()}
    urls["app"] = "http://backend:8080"
    config = dict(SIM_NETWORK="compose", SIM_CLOCK_ORIGIN=anchor.read_text(),
                  SIM_PROPERTY_COUNT=int(os.environ["SIM_PROPERTY_COUNT"]) if mode else 2,
                  E2E_CLOCK=clock.isoformat(), E2E_URLS=json.dumps(urls))
    (ROOT / "mode").write_text(mode)
    (ROOT / "simulation.properties").write_text(
        "".join(f"{key}={value}\n" for key, value in config.items())
    )


action = sys.argv[1]
if action == "reset":
    for name in MODES:
        (ROOT / name).unlink(missing_ok=True)
elif action in MODES:
    (ROOT / action).touch()
elif action == "configure":
    configure()
