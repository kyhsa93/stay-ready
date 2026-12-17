import json
import os
from pathlib import Path
from urllib.parse import urlsplit

import pytest
from playwright.sync_api import sync_playwright

ROOT = "https://operator.test"
BASE = "/api/v1/properties/"
ARRIVAL = "ga/arrivals/A"
CHANGE = "ga/room-changes/C"
APPROVAL = CHANGE + "/proposals/P/approval"
CHECK = ARRIVAL + "/readiness-checks"
RESULT = "ga/reservations/A/readiness-checks/K"
PUT = ("PUT", APPROVAL, 201)
DETAIL = ("GET", ARRIVAL, 200)
HISTORY = ("GET", "ga/reservations/A/history", 200)
PROGRESS = ("GET", CHANGE, 200)
LIST = ("GET", "ga/arrivals", 200)
SUMMARY = ("GET", "ga/readiness-summary", 200)
POST = ("POST", CHECK, 201)
REPLAY = ("POST", CHECK, 200)
READ = ("GET", RESULT, 200)
CASES = {
    "ready": ("예약 A 상세", [DETAIL, HISTORY],
              "1203호 준비 완료 · 15:29 예약 배정 정비 출입 안내 충족 · 안내 발송 기록"),
    "empty": ("긴급 필터", [("GET", "ga/arrivals?priority=urgent", 200)], "조건에 맞는 예약이 없습니다 · 필터 해제"),
    "approved": ("1205호로 변경 승인", [PUT, PROGRESS, DETAIL, HISTORY],
                 "승인 15:32 · 배정 및 이전 권한 회수 확인 · 새 권한 준비 · 안내 발송 · 15:34 재검증 1205호 준비 완료"),
    "taken": ("1205호로 변경 승인", [("PUT", APPROVAL, 409), DETAIL, PROGRESS],
              "기존 제안 사용 불가 · 선택 해제 · 대체 가능한 객실이 없습니다"),
    "lost": ("1205호로 변경 승인", [("PUT", APPROVAL, 0), ("GET", APPROVAL, 200), PROGRESS],
             "승인 기록 확인 · 1205호 배정 진행 중"),
    "revoke": ("변경 상태 조회", [DETAIL, PROGRESS],
               "긴급 · 배정 성공 · 이전 권한 회수 미확인 15:33 · 새 권한과 안내 보류"),
    "cancel": ("취소 후 목록 복귀", [SUMMARY, LIST], "당일 대상 0건 · 조건에 맞는 예약이 없습니다"),
    "switch": ("지점 나 선택", [SUMMARY, LIST, ("GET", "na/readiness-summary", 200), ("GET", "na/arrivals", 200)],
               "지점 나 전체 1건 긴급 1건 · 예약 N"),
    "expired": ("재검사 및 같은 요청 복구", [POST, REPLAY, READ], "검사 완료 · 미준비 · 출입 미확인"),
    "excluded": ("재검사", [POST, READ], "검사 완료 · 예약 취소로 대상 제외"),
}
EXPECTED = {
    "ready": ("1203호", "준비 완료", "15:29", "예약", "배정", "정비", "출입", "안내"),
    "empty": ("조건에 맞는 예약이 없습니다", "필터 해제"),
    "approved": ("배정", "회수 확인", "새 권한 준비", "안내 발송", "15:34", "1205호 준비 완료"),
    "taken": ("사용 불가", "선택 해제", "대체 가능한 객실이 없습니다"),
    "lost": ("승인 기록 확인", "배정 진행 중"),
    "revoke": ("긴급", "회수 미확인", "15:33", "안내 보류"),
    "cancel": ("당일 대상 0건", "예약이 없습니다"),
    "switch": ("지점 나", "전체 1건", "긴급 1건", "예약 N"),
    "expired": ("미준비", "출입 미확인"),
    "excluded": ("예약 취소", "대상 제외"),
}
SIZES = [(360, 800), (390, 844), (768, 1024), (1280, 720), (1440, 900), (1920, 1080)]
CAPTURE = os.getenv("SR_CAPTURE_DIR")
FAULT = os.getenv("SR_SAMPLE", "valid")


@pytest.fixture(scope="module")
def browser():
    with sync_playwright() as playwright:
        instance = playwright.chromium.launch()
        yield instance
        instance.close()


def play(page, action, requests, screen):
    delayed = []
    observed = []

    def serve(route):
        request = route.request
        url = urlsplit(request.url)
        path = url.path + (f"?{url.query}" if url.query else "")
        if path == "/":
            route.fulfill(content_type="text/html", body=f"""
                <!doctype html><html lang="ko"><meta charset="utf-8">
                <style>body{{margin:24px;color:#172b40;font:16px/1.5 sans-serif}}
                main{{max-width:640px}}button{{background:#005cac;color:white;
                padding:12px 18px;font:inherit;border:0;border-radius:8px}}</style>
                <main><p>2026년 12월 16일 · 가상 예시</p><h1>입실 운영</h1>
                <button>{action}</button><p role="status"></p></main></html>""")
            return
        method, _, status = requests[len(observed)]
        headers = {}
        if method == "POST":
            headers["Location"] = BASE + RESULT
        observed.append((request.method, path, request.headers.get("idempotency-key"),
                         request.post_data, status, headers.get("Location")))
        if action == "지점 나 선택" and path == BASE + "ga/arrivals":
            delayed.append(route)
            return
        if status == 0:
            route.abort()
        else:
            route.fulfill(status=status, headers=headers, json={})
        if delayed and path == BASE + "na/arrivals":
            delayed.pop().fulfill(json={"reservationId": "A"})

    page.route("**/*", serve)
    page.goto(ROOT)
    page.evaluate("""([rows, prefix, text]) => {
        document.querySelector('button').onclick = async event => {
            event.target.remove()
            const pending = []
            for (const [method, path] of rows) {
                const options = {method}
                if (method === 'POST') options.headers = {'Idempotency-Key': 'mock-check-01'}
                if (method === 'PUT') options.body = JSON.stringify({expectedReservationVersion:12})
                const result = fetch(prefix + path, options).catch(() => null)
                if (path === 'ga/arrivals' && rows.some(row => row[1] === 'na/arrivals')) pending.push(result)
                else await result
            }
            await Promise.all(pending)
            document.querySelector('[role=status]').textContent = text
        }
    }""", [requests, BASE, screen])
    page.get_by_role("button", name=action).press("Enter")
    page.wait_for_function("document.querySelector('[role=status]').textContent.length > 0")
    return observed


@pytest.mark.parametrize("size", SIZES if CAPTURE else [SIZES[0]])
@pytest.mark.parametrize("case", CASES)
def test_operator(browser, case, size):
    page = browser.new_page(viewport=dict(zip(("width", "height"), size)),
                            locale="ko-KR", timezone_id="Asia/Seoul", color_scheme="light")
    try:
        action, rows, screen = CASES[case]
        actual = play(page, action, rows + rows[-1:] if FAULT == "duplicate" else rows,
                      "잘못된 예약" if FAULT == "invalid" else screen)
        if CAPTURE:
            folder = Path(CAPTURE)
            folder.mkdir(parents=True, exist_ok=True)
            name = f"{case}-{size[0]}"
            page.screenshot(path=folder / f"{name}.png", full_page=True)
            (folder / f"{name}.aria").write_text(page.locator("body").aria_snapshot())
        text = page.get_by_role("status").inner_text()
        for phrase in EXPECTED[case]:
            assert phrase in text
        assert "고객 열람" not in text
        if case == "empty":
            assert actual[0][1] == BASE + "ga/arrivals?priority=urgent"
        if case == "taken":
            assert "선점" not in text
        if case in ("switch", "cancel"):
            assert "예약 A" not in text
        if case not in ("ready", "approved"):
            assert "준비 완료" not in text
        assert [m for m, *_ in actual if m != "GET"] == {
            "approved": ["PUT"], "taken": ["PUT"], "lost": ["PUT"],
            "expired": ["POST", "POST"], "excluded": ["POST"],
        }.get(case, [])
        assert page.get_by_role("button", name="승인").count() == 0
        assert [(m, p, s) for m, p, _, _, s, _ in actual] == [(m, BASE + p, s) for m, p, s in rows]
        for method, _, key, body, _, location in actual:
            if method == "PUT":
                assert json.loads(body) == {"expectedReservationVersion": 12}
            if method == "POST":
                assert key == "mock-check-01" and body is None
                assert location == BASE + RESULT
    finally:
        page.close()
