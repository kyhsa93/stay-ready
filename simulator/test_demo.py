from unittest.mock import Mock

from simulator.demo import start_demo


def test_demo_only_faults_initial_room_once():
    booking = dict(propertyId="p1", reservationId="A", roomId="1203", status="confirmed")
    room = dict(propertyId="p1", roomId="1203", sourceVersion=1, cleaned=True,
                inspected=True, outOfService=False)
    snapshot = dict(reservations=[booking], rooms=[room])
    control = Mock(side_effect=[snapshot, {"eventId": "fault"}, snapshot, snapshot, snapshot])
    assert start_demo(control) == "fault"
    control.assert_called_with("housekeeping", "set-room-condition", dict(
        propertyId="p1", roomId="1203", expectedSourceVersion=1,
        cleaned=True, inspected=True, outOfService=True,
    ))
    room.update(outOfService=True, sourceVersion=2)
    assert start_demo(control) is None
    room.update(outOfService=False, sourceVersion=3)
    assert start_demo(control) is None
    room.update(sourceVersion=1)
    booking.update(roomId="1205")
    assert start_demo(control) is None
    assert control.call_count == 5
