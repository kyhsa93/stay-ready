import os
import sys
from datetime import datetime, timezone
from pathlib import Path

from simulator.generator import validate

ROOT = Path("/run/stayready")


def configure():
    mode = os.environ["SIM_MODE"]
    try:
        validate(os.environ)
    except (ValueError, OverflowError) as error:
        field = str(error) if str(error) in os.environ else "E2E_CLOCK"
        sys.exit(f"{field} 형식 또는 범위 오류")
    anchor = ROOT / f"{mode}.origin"
    if not anchor.exists():
        anchor.write_text(datetime.now(timezone.utc).isoformat())
    (ROOT / "simulation.properties").write_text(f"SIM_CLOCK_ORIGIN={anchor.read_text()}\n")


if __name__ == "__main__":
    configure()
