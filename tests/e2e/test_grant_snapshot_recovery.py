"""TC-37/43: the caller must discard incomplete access-grant snapshots."""

import pytest

from test_webhooks import CASES, envelope, seed_arrival, send


@pytest.mark.parametrize("failure", [409, 503])
def test_restart_incomplete_grant_scan(env, failure):
    seed_arrival(env)
    env.sql(
        "UPDATE mock_access_grant SET revoked_at=UTC_TIMESTAMP(), revoke_key='prior' "
        "WHERE grant_id='g-old'"
    )

    def insert_grant(grant_id, revoked):
        env.sql(
            "INSERT INTO mock_access_grant VALUES "
            "('p1',%s,'A',7,'1203',%s,%s,'2026-12-16 06:01:00',%s,1)",
            (
                grant_id,
                grant_id,
                grant_id + "-revoked" if revoked else None,
                "2026-12-16 06:02:00" if revoked else None,
            ),
        )

    insert_grant("g-first", True)
    env.control("app", "set-grant-page-size", limit=1)
    env.control("access", "fail-grant-continuation", status=failure, holdRetry=True)
    assert send(env, envelope(CASES[3])).status_code == 202
    env.control("access", "await-grant-continuation-failure")
    (proposal,) = env.until(
        lambda: env.sql(
            "SELECT change_id,proposal_id,expected_reservation_version FROM room_proposal WHERE status='pending' AND room_id='1205'"
        )
    )
    change = "/api/v1/properties/p1/room-changes/" + proposal["change_id"]
    approval = change + "/proposals/" + proposal["proposal_id"] + "/approval"
    assert (
        env.request(
            "app",
            "PUT",
            approval,
            json={
                "expectedReservationVersion": proposal["expected_reservation_version"]
            },
        ).status_code
        == 201
    )
    env.until(
        lambda: env.sql(
            "SELECT confirmed_assignment_version FROM change_case WHERE change_id=%s AND confirmed_assignment_version > 7",
            (proposal["change_id"],),
        )
    )
    # 승인과 배정은 완료됐다. 실패한 목록 스캔의 재시도만 정지한 상태다.
    env.control("app", "drain-runnable-work")
    assert not env.sql(
        "SELECT operation_key FROM operation WHERE kind IN "
        "('access-grant','guest-notice')"
    )
    insert_grant("z-active", False)
    env.control("access", "release-grant-scan")
    env.until(
        lambda: env.sql(
            "SELECT grant_id FROM mock_access_grant "
            "WHERE grant_id='z-active' AND revoked_at IS NOT NULL"
        )
    )
    calls = env.control("access", "grant-list-request-log", reservationId="A")
    failed = next(i for i, call in enumerate(calls) if call["status"] == failure)
    assert failed > 0
    assert (
        calls[failed - 1]["nextCursor"]
        and calls[failed]["cursor"] == calls[failed - 1]["nextCursor"]
    )
    fresh = calls[failed + 1]
    assert (
        fresh["cursor"] is None
        and fresh["snapshotId"] != calls[failed - 1]["snapshotId"]
    )
    pages = [
        call
        for call in calls[failed + 1 :]
        if call["snapshotId"] == fresh["snapshotId"]
    ]
    assert fresh["snapshotId"] and len(pages) == 3
    assert sorted(grant for page in pages for grant in page["grantIds"]) == [
        "g-first",
        "g-old",
        "z-active",
    ]
    assert all(
        right["cursor"] == left["nextCursor"] for left, right in zip(pages, pages[1:])
    )
    assert pages[-1]["nextCursor"] is None and "z-active" in pages[-1]["grantIds"]
    assert all("z-active" not in page["grantIds"] for page in pages[:-1])
    env.until(
        lambda: env.sql(
            "SELECT change_id FROM change_case WHERE change_id=%s AND stage='completed'",
            (proposal["change_id"],),
        )
    )
    assert env.sql(
        "SELECT room_id FROM mock_access_grant WHERE property_id='p1' AND reservation_id='A' AND revoked_at IS NULL"
    ) == [{"room_id": "1205"}]
    assert env.sql(
        "SELECT room_id FROM mock_guest_notice WHERE property_id='p1' AND reservation_id='A' AND notice_kind='room-change' AND status='succeeded'"
    ) == [{"room_id": "1205"}]
