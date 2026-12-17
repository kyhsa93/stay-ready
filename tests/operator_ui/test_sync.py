"""#296 U02~U05의 상태와 접근성 트리에서 확인할 가상 관측 예시."""

import os

import pytest

INVALID = os.getenv("SR_SAMPLE") == "invalid"


@pytest.mark.parametrize("change", ["SC-02 승인 후 재검증", "SC-30 재검사 중 만료"])
@pytest.mark.parametrize("late", ["U02", "U03", "U04", "U05"])
def test_after_change_and_return(change, late):
    """상세와 이력을 확인하고 목록으로 복귀한 후 변경 전 요청이 도착한다."""
    approved = change.startswith("SC-02")
    before = {
        "U02": (1, 0 if approved else 1),
        "U03": {"A": "미준비" if approved else "준비 완료"},
        "U04": ("A", "1203", "미준비" if approved else "준비 완료"),
        "U05": ("A", "15:30"),
    }
    observed = {
        "U02": (1, int(approved)),
        "U03": {"A": "준비 완료" if approved else "미준비"},
        "U04": ("A", "1205", "준비 완료") if approved else ("A", "1203", "미준비"),
        "U05": ("A", "15:34" if approved else "15:33"),
    }
    if INVALID:
        observed[late] = before[late]
    rows = observed["U03"]
    assert observed["U02"] == (len(rows), list(rows.values()).count("준비 완료"))
    assert observed["U04"] == ("A", "1205" if approved else "1203", rows["A"])
    assert observed["U05"] == ("A", "15:34" if approved else "15:33")


@pytest.mark.parametrize("source", ["SC-06 변경 중 취소", "SC-30 검사 결과 제외"])
@pytest.mark.parametrize("late", ["긴급 목록", "상세 조작", "이력"])
def test_cancelled_stays_excluded(source, late):
    stale = {"긴급 목록": ["A"], "상세 조작": ["승인", "재검사"], "이력": ["배정"]}
    tree = {"긴급 목록": [], "상세 조작": [], "이력": ["취소", "배정"]}
    if INVALID:
        tree[late] = stale[late]
    assert not tree["긴급 목록"], source
    assert not tree["상세 조작"]
    assert tree["이력"] == ["취소", "배정"]


@pytest.mark.parametrize("transition", ["SC-11 지점 전환", "SC-13 현지 자정"])
def test_previous_scope_response(transition):
    old = ("가", "12-16", 2, ["A"], "A", "A")
    current = ("나", "12-16", 1, ["N"], "N", "N") if transition.startswith("SC-11") else (
        "가", "12-17", 1, ["B"], "B", "B"
    )
    frames = [current, old if INVALID else current, current]
    assert all(frame == current for frame in frames)
