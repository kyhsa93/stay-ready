"""SC-01·02·11·13 가상 숙박 데이터 초기화 전 규모 검증."""

import subprocess
import sys
from pathlib import Path

import pytest


@pytest.mark.parametrize("properties,rooms,reservations", [
    ("0", "100", "80"),
    ("11", "100", "80"),
    ("3", "1", "1"),
    ("3", "501", "80"),
    ("3", "100", "0"),
    ("3", "500", "500"),
    ("3", "100", "100"),
    ("3", "10", "11"),
    ("", "100", "80"),
    ("3", "10.5", "5"),
])
def test_invalid_scale_before_database(properties, rooms, reservations):
    result = subprocess.run(
        [sys.executable, "-B", "-m", "simulator.seed"],
        cwd=Path(__file__).resolve().parents[1],
        env={
            "SIM_PROPERTY_COUNT": properties,
            "SIM_ROOM_COUNT": rooms,
            "SIM_RESERVATION_COUNT": reservations,
            "SIM_SEED": "tc331",
            "MYSQL_HOST": "127.0.0.1",
            "MYSQL_PORT": "0",
            "MYSQL_USER": "sample",
            "MYSQL_PWD": "sample",
            "MYSQL_DATABASE": "sample",
        },
        capture_output=True,
        text=True,
        timeout=5,
    )
    assert "No module named" not in result.stderr, "초기화 명령이 구현되지 않았습니다"
    assert result.returncode > 0, "잘못된 데이터 규모로 초기화를 진행했습니다"
    assert "Traceback" not in result.stderr
    assert any(
        word in result.stderr
        for word in ("SIM_PROPERTY_COUNT", "SIM_ROOM_COUNT", "SIM_RESERVATION_COUNT", "규모")
    ), result.stderr
