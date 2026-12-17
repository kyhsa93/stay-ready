"""SC-01·11 동일 시각의 페이지 경계와 필터 조합을 요약에 대조한다."""

from test_operator import P, call


def test_same_time_filtered_pages(env):
    rows = [
        (f"tie:{i:04}", "urgent" if i % 7 == 0 else "normal",
         "ready" if i % 3 == 0 else "not-ready")
        for i in range(501)
    ]
    env.sql(
        "INSERT INTO arrival (property_id,reservation_id,priority,readiness,"
        "reservation_version,assignment_version,room_id,required_room_grade,"
        "check_in_at,check_in_date,check_out_date,reservation_status) VALUES "
        + ",".join(["('p1',%s,%s,%s,1,1,'1203','standard','2026-12-16 07:00:00.123456',"
                    "'2026-12-16','2026-12-18','confirmed')"] * len(rows)),
        tuple(field for row in rows for field in row),
    )
    summary = call(env, "GET", P + "/readiness-summary")
    assert summary.status_code == 200
    assert [summary.json()[k] for k in ("total", "ready", "notReady", "urgent")] == [501, 167, 334, 72]
    for priority, readiness in [
        (None, None), ("normal", None), ("urgent", None), (None, "not-ready"),
        ("urgent", "not-ready"), ("watch", None),
    ]:
        expected = [rid for rid, p, r in rows
                    if priority in (None, p) and readiness in (None, r)]
        params = {"limit": 31}
        if priority:
            params["priority"] = priority
        if readiness:
            params["readiness"] = readiness
        for start in range(0, max(1, len(expected)), 31):
            response = call(env, "GET", P + "/arrivals", params=params)
            assert response.status_code == 200
            page = response.json()
            assert [r["reservationId"] for r in page["items"]] == expected[start:start + 31]
            if start + 31 >= len(expected):
                assert page["nextCursor"] is None
            else:
                assert page["nextCursor"]
                params["cursor"] = page["nextCursor"]
                if start == 0 and priority == "urgent":
                    invalid = call(env, "GET", P + "/arrivals", params={**params, "priority": "normal"})
                    assert invalid.status_code == 400
