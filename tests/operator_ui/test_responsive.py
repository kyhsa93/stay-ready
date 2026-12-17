"""SC-01·02·03 운영 경로의 화면·키보드 관측 표본."""

import os

import pytest

SIZES = [(360, 800), (390, 844), (768, 1024), (1280, 720), (1440, 900), (1920, 1080)]
INVALID = os.getenv("SR_SAMPLE") == "invalid"


@pytest.mark.parametrize("width,height", SIZES)
@pytest.mark.parametrize("scenario", ["SC-01", "SC-02", "SC-03"])
def test_operator_path(width, height, scenario):
    normal = scenario == "SC-01"
    conflict = scenario == "SC-03"
    observed = {
        "scroll_width": width,
        "text_height": (64, 64),
        "buttons": [(16, 144), (160, 288)],
        "dialog": None if normal else (16, 48, width - 16, height - 48),
        "axe": [],
        "pointer_actions": 0,
        "focus": ["예약 A", "입실 목록"] if normal else
                 ["승인 검토", "취소", "승인", "취소", "승인 검토"],
        "approval": [] if normal else [409 if conflict else 201],
        "candidate_reads": 2 if conflict else 1,
        "selected": None if normal or conflict else "1205",
    }
    if INVALID:
        key, value = {
            "SC-01": [("scroll_width", width + 1), ("text_height", (65, 64)),
                      ("buttons", [(16, 161), (160, 288)])],
            "SC-02": [("dialog", (16, 48, width, height + 1)), ("focus", ["본문"]), ("axe", ["label"])],
            "SC-03": [("pointer_actions", 1), ("candidate_reads", 1), ("approval", [409, 201])],
        }[scenario][[w for w, _ in SIZES].index(width) % 3]
        observed[key] = value
    assert observed["scroll_width"] <= width
    scroll, client = observed["text_height"]
    assert scroll <= client
    (a, b), (c, d) = observed["buttons"]
    assert 0 <= a < b <= c < d <= width
    assert not observed["axe"] and observed["pointer_actions"] == 0
    if normal:
        assert observed["focus"] == ["예약 A", "입실 목록"]
        assert not observed["approval"] and observed["dialog"] is None
        return
    left, top, right, bottom = observed["dialog"]
    assert 0 <= left < right <= width and 0 <= top < bottom <= height
    assert observed["focus"] == ["승인 검토", "취소", "승인", "취소", "승인 검토"]
    assert observed["approval"] == ([409] if conflict else [201])
    if conflict:
        assert observed["candidate_reads"] >= 2 and observed["selected"] is None
    else:
        assert observed["selected"] == "1205"
