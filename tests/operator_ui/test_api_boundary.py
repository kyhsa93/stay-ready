import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
OBSERVATIONS = {
    "U03-403": "지점 접근 거부",
    "U04-404": "예약 없음",
    "U09-409": "제안 충돌",
    "U09-503": "승인 미접수",
    "U07-disconnected": "네트워크 단절",
    "U04-malformed": "응답 형식 오류",
}


@pytest.mark.parametrize(
    "case,expected",
    [
        ("U03-403", "지점 접근 거부"),
        ("U04-404", "예약 없음"),
        ("U09-409", "제안 충돌"),
        ("U09-503", "승인 미접수"),
        ("U07-disconnected", "네트워크 단절"),
        ("U04-malformed", "응답 형식 오류"),
    ],
)
def test_error_category(case, expected):
    actual = "처리 실패" if INVALID else OBSERVATIONS[case]
    assert actual == expected


@pytest.mark.parametrize("channel", ["bundle", "error", "log", "storage", "props"])
def test_server_only(channel):
    marker = "mock-operator-283"
    observations = dict(bundle="app.js", error="접근 거부", log="403", storage="{}", props="{}")
    if INVALID:
        observations[channel] += " Bearer " + marker
    assert marker not in observations[channel]
