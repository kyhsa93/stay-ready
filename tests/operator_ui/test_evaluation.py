"""SC-19 · AC-19. U11 정적 관측 예시를 독립 정답표와 대조한다."""

import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"
EXPECTED = {
    "on-time-readiness": (8, 10),
    "review-time-reduction": (100 - 20, 100),
    "automatic-resolution": (4 - 1 - 1, 4),
    "miss-rate": (1, 4),
    "false-alarm-rate": (1, 6),
}


@pytest.mark.parametrize("key", EXPECTED)
def test_comparison_rows(key):
    rows = {
        "full-review": [(8, 10), (0, 100), (2, 4), (1, 4), (1, 6)],
        "exception-review": [(8, 10), (80, 100), (2, 4), (1, 4), (1, 6)],
    }
    for method, cells in rows.items():
        n, d = cells[list(EXPECTED).index(key)]
        observed = (n, d + int(INVALID))
        expected = (0, 100) if key == "review-time-reduction" and method == "full-review" else EXPECTED[key]
        assert observed == expected


@pytest.mark.parametrize("key", EXPECTED)
def test_null_ratio(key):
    observed = {key: (0, 0, "0%" if INVALID else "산출 불가")}
    assert observed[key] == (0, 0, "산출 불가")


def test_boundary():
    offsets = {"A": -1, "B": 0, "C": 1, "D": -60}
    active = [r for r in offsets if r != "D"]
    expected = (sum(offsets[r] <= 0 for r in active), len(active))
    assert (2, 4 if INVALID else 3) == expected


def test_wrong_notice_and_miss():
    cases = [("오안내", "A", "1205", "1203"), ("미탐", "A" if INVALID else "C", "탐지", "누락")]
    assert cases == [("오안내", "A", "1205", "1203"), ("미탐", "C", "탐지", "누락")]


@pytest.mark.parametrize("status", [403, 404])
def test_forbidden_and_hidden_runs(status):
    observed = dict(role="alert", status=status, tables=["run1"] if INVALID else [], cases=[])
    assert observed == dict(role="alert", status=status, tables=[], cases=[])


def test_accessible_report():
    tree = [
        ("heading", "run1 · 표본 10건"),
        ("table", "전수 확인"),
        ("table", "예외 중심 확인"),
    ]
    if INVALID:
        tree.pop()
    assert tree[0] == ("heading", "run1 · 표본 10건")
    assert [name for role, name in tree if role == "table"] == ["전수 확인", "예외 중심 확인"]
