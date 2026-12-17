from datetime import datetime, timezone
from uuid import uuid4


DEFAULTS = {
    "SIM_MODE": "random", "SIM_SEED": "stayready", "SIM_PROPERTY_COUNT": "3",
    "SIM_ROOM_COUNT": "100", "SIM_RESERVATION_COUNT": "80",
    "E2E_CLOCK": "2026-12-16T15:30:00+09:00",
    "EVENT_INTERVAL_MIN_SECONDS": "3", "EVENT_INTERVAL_MAX_SECONDS": "15",
    "EVENT_MAX_COUNT": "100", "EVENT_MAX_PER_MINUTE": "20", "EVENT_TYPE_WEIGHTS": "1,1,1,1",
    "WEBHOOK_DUPLICATE_PROBABILITY": "0.05", "WEBHOOK_DELAY_PROBABILITY": "0.10",
    "CHAOS_FAULTS": "none",
}


def run_log(env, emit):
    run_id = uuid4().hex
    settings = {key: env.get(key, default) for key, default in DEFAULTS.items()}
    start = datetime.fromisoformat(settings["E2E_CLOCK"])
    if "SIM_CLOCK_ORIGIN" in env:
        settings["SIM_CLOCK_ORIGIN"] = env["SIM_CLOCK_ORIGIN"]
        start += datetime.now(timezone.utc) - datetime.fromisoformat(env["SIM_CLOCK_ORIGIN"])
    emit(dict(kind="run", runId=run_id, settings=settings, startedAt=start.isoformat(), version=1))
    return lambda record: emit(dict(record, runId=run_id))
