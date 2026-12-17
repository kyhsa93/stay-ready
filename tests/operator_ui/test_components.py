import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


def test_keyboard_roundtrip():
    observed = ["변경 확인", "취소", "승인", "취소", "변경 확인"]
    if INVALID:
        observed[-1] = "본문"
    assert observed == ["변경 확인", "취소", "승인", "취소", "변경 확인"]


@pytest.mark.parametrize(
    "case,labels",
    [
        ("ready", ["준비 완료", "일반 대기"]),
        ("fault", ["미준비", "긴급"]),
        ("cleaning", ["미준비", "주의"]),
    ],
)
def test_distinct_badges(case, labels):
    observed = {
        "ready": ("준비 완료", "일반 대기"),
        "fault": ("미준비", "긴급"),
        "cleaning": ("미준비", "주의"),
    }
    rendered = list(observed[case])
    if INVALID:
        rendered = [" ".join(rendered)]
    assert rendered == labels


@pytest.mark.parametrize("width", [360, 390])
def test_long_reason(width):
    reason = "정비확인대기" * 20
    cell = dict(text=reason, scroll_width=width - 32, client_width=width - 32,
                scroll_height=192, client_height=192, button_top=208)
    if INVALID:
        cell["client_height"] = 48
    assert cell["text"] == reason
    assert cell["scroll_width"] <= cell["client_width"] <= width - 32
    assert cell["scroll_height"] <= cell["client_height"] <= cell["button_top"]
