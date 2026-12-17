from random import Random

import pytest

from simulator.generator import transport
from simulator.planning import plan


def test_assignment_releases_previous_room_and_preserves_local_day():
    booking = dict(propertyId="p1", reservationId="A", reservationVersion=1,
                   status="confirmed", roomId="a", requiredRoomGrade="A",
                   checkInAt="2026-12-16T23:50:00-05:00", checkOutDate="2026-12-18")
    dates = ["2026-12-16", "2026-12-18"]
    rooms = [dict(propertyId="p1", roomId=room, grade="A", outOfService=room == "c",
                  occupied=[dates] if room == "a" else []) for room in "abc"]
    state = dict(reservations=[booking], rooms=rooms)
    rng = Random(1)
    _, _, change = plan(state, [1, 0, 0, 0], rng)
    assert change["checkInAt"] == "2026-12-16T23:20:00-05:00"
    _, _, move = plan(state, [0, 0, 1, 0], rng)
    assert move["roomId"] == "b" and move["expectedReservationVersion"] == 2
    assert rooms[0]["occupied"] == [] and rooms[1]["occupied"] == [dates]
    plan(state, [0, 1, 0, 0], rng)
    assert rooms[1]["occupied"] == []
    assert plan(state, [1, 1, 1, 0], rng) is None


def test_worker_token_cannot_be_sent_to_another_host():
    with pytest.raises(ValueError, match="E2E_URLS"):
        transport({"SIM_NETWORK": "compose", "E2E_URLS": '{"pms":"http://backend:8080"}'})
