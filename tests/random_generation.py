"""#334 모의 원본과 단조 시계를 이용한 random 생성기 인수 검사."""

import copy
from datetime import datetime

import pytest

from simulator import generator


def state():
    return dict(
        pending=0, failed=0,
        reservations=[dict(
            propertyId="p1", reservationId="A", status="confirmed", reservationVersion=12,
            checkInAt="2026-12-16T16:00:00+09:00", checkOutDate="2026-12-18",
            roomId="1203", requiredRoomGrade="standard",
        )],
        rooms=[dict(
            propertyId="p1", roomId=room, grade="standard", sourceVersion=7,
            cleaned=True, inspected=True, outOfService=False,
            occupied=[["2026-12-16", "2026-12-18"]] if room == "1203" else [],
        ) for room in ("1203", "1205")],
    )


class Run:
    def __init__(self, weights="1,0,0,0", **settings):
        self.data = state()
        self.logs = []
        self.writes = []
        self.stop = self.stop_on_read = self.offline = self.loss = False
        env = dict(SIM_MODE="random", SIM_SEED="tc334", E2E_CLOCK="2026-12-16T15:30:00+09:00",
                   EVENT_INTERVAL_MIN_SECONDS="1", EVENT_INTERVAL_MAX_SECONDS="1",
                   EVENT_MAX_PER_MINUTE="60", EVENT_MAX_COUNT="3", EVENT_TYPE_WEIGHTS=weights)
        env.update(settings)
        self.worker = generator.Generator(env, self.control, self.logs.append)

    def control(self, service, action, details):
        if action == "generator-state":
            assert service == "pms" and details == {}
            if self.offline:
                raise OSError("상태 조회 중단")
            self.stop |= self.stop_on_read
            return copy.deepcopy(self.data)
        assert (service, action) in {
            ("pms", "change-reservation"), ("pms", "change-assignment"),
            ("pms", "cancel-reservation"), ("housekeeping", "set-room-condition"),
        }
        self.writes.append((self.now, action, details.copy()))
        if self.loss:
            raise OSError("응답 유실")
        if service == "pms":
            row = self.data["reservations"][0]
            assert details["expectedReservationVersion"] == row["reservationVersion"]
            row["reservationVersion"] += 1
            row.update({k: v for k, v in details.items() if k in row})
            if action == "cancel-reservation":
                row["status"] = "cancelled"
            version = row["reservationVersion"]
        else:
            row = next(r for r in self.data["rooms"] if r["roomId"] == details["roomId"])
            assert details["expectedSourceVersion"] == row["sourceVersion"]
            fields = ("cleaned", "inspected", "outOfService")
            assert any(row[k] != details[k] for k in fields)
            row.update({k: details[k] for k in fields})
            row["sourceVersion"] += 1
            version = row["sourceVersion"]
        return dict(eventId=str(len(self.writes)), sourceVersion=version)

    def advance(self, *times):
        for self.now in times:
            self.worker.tick(self.now, lambda: self.stop)


@pytest.mark.parametrize("index,action", enumerate((
    "change-reservation", "cancel-reservation", "change-assignment", "set-room-condition",
)))
def test_single_weight(index, action):
    run = Run(",".join("1" if i == index else "0" for i in range(4)), EVENT_MAX_COUNT="1")
    run.advance(0, 1, 2, 61)
    assert [item[1] for item in run.writes] == [action]
    if index == 2:
        assert run.writes[0][2]["roomId"] == "1205"


def test_replay_and_intervals():
    def replay():
        run = Run("1,0,0,1", EVENT_INTERVAL_MIN_SECONDS="2", EVENT_INTERVAL_MAX_SECONDS="5")
        run.advance(*range(30))
        assert len(run.writes) == 3
        plans = [row for row in run.logs if row["kind"] == "plan"]
        assert [row["sequence"] for row in plans] == [1, 2, 3]
        previous = datetime.fromisoformat("2026-12-16T15:30:00+09:00")
        for row in plans:
            scheduled = datetime.fromisoformat(row["scheduledAt"])
            assert 2 <= (scheduled - previous).total_seconds() <= 5
            previous = scheduled
        return [(row["scheduledAt"], row["eventType"], row["target"], row["sourceVersion"]) for row in plans]
    assert replay() == replay()


def test_block_and_recover():
    run = Run()
    run.offline = True
    run.advance(0, 1)
    run.offline = False
    run.data.update(pending=100)
    run.advance(2, 3)
    run.data.update(pending=1, failed=1)
    run.advance(4, 5)
    assert not run.writes
    run.data.update(pending=0, failed=0)
    run.advance(6, 7, 8, 9)
    assert len(run.writes) == 3


def test_no_target_or_cancelled():
    run = Run("0,0,1,0")
    run.data["rooms"][1]["occupied"] = [["2026-12-17", "2026-12-19"]]
    run.advance(0, 1, 2)
    assert not run.writes
    cancel = Run("0,1,0,0")
    cancel.advance(0, 1, 2, 3)
    assert len(cancel.writes) == 1


def test_rate_and_count_include_lost_response():
    run = Run(EVENT_MAX_PER_MINUTE="2")
    run.loss = True
    run.advance(0, 1, 2, 3, 59, 60)
    assert len(run.writes) == 2
    run.advance(61, 62, 120, 180)
    assert len(run.writes) == 3
    assert run.writes[2][0] - run.writes[0][0] >= 60


def test_stop_during_read():
    run = Run()
    run.stop_on_read = True
    run.advance(0, 1, 2, 100)
    assert run.stop and not run.writes


def test_lost_request_uses_actual_version_after_recovery():
    run = Run()
    run.loss = True
    run.advance(0, 1)
    run.loss = False
    run.advance(2)
    assert run.writes[1][2]["expectedReservationVersion"] == 12


def test_external_cancellation_disables_further_changes():
    run = Run()
    run.advance(0, 1)
    run.data["reservations"][0]["status"] = "cancelled"
    run.advance(2, 3)
    assert len(run.writes) == 1
