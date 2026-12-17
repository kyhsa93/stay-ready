"""SC-02·15 모의 원본 재확인 시각과 사실 버전."""

from contextlib import nullcontext
from datetime import date, datetime, timedelta, timezone
from unittest.mock import Mock

import pytest

from simulator.housekeeping import condition
from simulator.pms import reservation
from simulator.runtime import Runtime
from tests.sim_network import settings


@pytest.mark.parametrize("compose", [True, False])
@pytest.mark.parametrize("service", ["pms", "housekeeping"])
def test_repeat_observation(compose, service):
    env = settings(compose)
    if compose:
        env["SIM_CLOCK_ORIGIN"] = (datetime.now(timezone.utc) - timedelta(minutes=4)).isoformat()
    runtime = Runtime(env)
    old = runtime.start.astimezone(timezone.utc).replace(tzinfo=None) - timedelta(minutes=5)
    end = date(2026, 12, 18)
    row = dict(
        reservation_id="A", status="confirmed", reservation_version=12, assignment_version=7,
        check_in_at=datetime(2026, 12, 16, 7), check_out_date=end, required_grade="A",
        segment_id=1, room_id="1203", starts_on=date(2026, 12, 16), ends_on=end,
        overlap_start=None, cleaned=True, inspected=False, out_of_service=False,
        assignee_id="staff", source_version=8, observed_at=old,
    )
    cursor = Mock()
    cursor.fetchall.return_value = [row]
    cursor.fetchone.return_value = row
    runtime.transaction = lambda: nullcontext(cursor)
    for _ in range(2):
        before = runtime.clock
        if service == "pms":
            status, data, _ = reservation(runtime, "p1", "A")
            assert data["sourceVersion"] == data["reservationVersion"] == 12
            assert data["assignmentVersion"] == 7
        else:
            status, data, _ = condition(runtime, "p1", "1203")
            assert data["sourceVersion"] == 8
            assert data["cleaned"] and not data["inspected"]
        assert status == 200
        observed = datetime.fromisoformat(data["observedAt"])
        if compose:
            assert before <= observed <= runtime.clock
            runtime.origin -= timedelta(minutes=1)
        else:
            assert observed == old.replace(tzinfo=timezone.utc)
        assert row["observed_at"] == old
