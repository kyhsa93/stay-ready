"""SC-11 기본 Compose 예약의 긴 이력과 키보드 탐색."""

import os

import pytest
from playwright.sync_api import expect, sync_playwright


@pytest.mark.parametrize("width,height", [(360, 800), (390, 844), (768, 1024),
                                          (1280, 720), (1440, 900), (1920, 1080)])
def test_history_scroll(width, height):
    origin = os.environ["HISTORY_ORIGIN"]
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        page = browser.new_page(viewport=dict(width=width, height=height), locale="ko-KR")

        def history(route):
            second = "cursor=next" in route.request.url
            entries = [dict(occurredAt=f"2026-12-16T15:{minute:02d}:00+09:00",
                            kind="recheck", result="ready", reason=None,
                            operationKey=None, roomChangeId=None)
                       for minute in (range(9, -1, -1) if second else range(59, 9, -1))]
            if not second:
                for entry, state in zip(entries[:3], ("succeeded", "in-flight", "scheduled")):
                    entry.update(kind="housekeeping-alert", result=state, operationKey="alert-1203")
            route.fulfill(json=dict(items=entries, nextCursor=None if second else "next"))

        page.route("**/reservations/SAMPLE-1203/history**", history)
        page.goto(origin + "/properties/p1/arrivals/SAMPLE-1203")
        panel = page.get_by_role("region", name="처리 이력")
        panel.get_by_text("이력 보기").click()
        rows = panel.get_by_role("listitem")
        expect(rows).to_have_count(50)
        for index, state in enumerate(("성공", "진행 중", "예정")):
            expect(rows.nth(index)).to_contain_text("정비 담당자 알림")
            expect(rows.nth(index)).to_contain_text(state)
        expect(panel).not_to_contain_text("housekeeping-alert")
        assert panel.bounding_box()["height"] <= height
        body_height = page.evaluate("document.documentElement.scrollHeight")
        panel.get_by_text("이력 닫기").focus()
        page.keyboard.press("Tab")
        page.wait_for_function("document.activeElement.contains(document.querySelector('ol time'))")
        page.keyboard.press("End")
        page.wait_for_function("document.activeElement.scrollTop > 0")
        page.keyboard.press("Tab")
        expect(panel.get_by_text("이전 기록 더 보기")).to_be_focused()
        page.keyboard.press("Enter")
        expect(rows).to_have_count(60)
        assert page.evaluate("document.documentElement.scrollHeight") == body_height
        rows.last.scroll_into_view_if_needed()
        expect(rows.last).to_be_in_viewport()
        expect(rows.last).to_contain_text("15:00")
        browser.close()
