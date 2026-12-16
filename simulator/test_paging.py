from concurrent.futures import ThreadPoolExecutor

import pytest

from simulator.paging import Snapshots


@pytest.mark.parametrize(
    "resource", ["reservations", "available-rooms", "grants", "notices"]
)
def test_isolated_pages(resource):
    store = Snapshots()
    source = dict(
        items=[{"id": "A"}, {"id": "B"}],
        sourceVersion=1,
        observedAt="2026-12-16T15:30:00+09:00",
    )
    args = ("p1", resource, {"grade": "standard"})
    status, first, _ = store.page(*args, lambda: source, limit="1")
    assert status == 200
    source["items"][1]["id"] = "C"
    source["sourceVersion"] = 2
    cursor = first["nextCursor"]

    def resume():
        return store.page(*args, lambda: pytest.fail("원본 재조회"), cursor=cursor)

    with ThreadPoolExecutor(4) as pool:
        futures = [pool.submit(resume) for _ in range(4)]
        _, fresh, _ = store.page(*args, lambda: source, limit=1)
        for future in futures:
            code, last, _ = future.result()
            assert code == 200
            assert last["snapshotId"] == first["snapshotId"] != fresh["snapshotId"]
            assert last["sourceVersion"] == 1
            assert first["items"] + last["items"] == [{"id": "A"}, {"id": "B"}]
            assert last["nextCursor"] is None
            last["items"][0]["id"] = "D"

    for scope in [
        ("p2", resource, args[2]),
        ("p1", "other", args[2]),
        ("p1", resource, {}),
    ]:
        assert store.page(*scope, None, cursor=cursor)[0] == 400
    assert Snapshots().page(*args, None, cursor=cursor)[0] == 400
    store.expire(first["snapshotId"])
    status, error, _ = resume()
    assert status == 409 and error["code"] == "snapshot-expired"
    assert store.page(*args, None, cursor=fresh["nextCursor"])[1]["items"] == [
        {"id": "C"}
    ]


def test_limits_and_eviction():
    store = Snapshots(1)
    args = ("p1", "grants", {})

    def records():
        return {"items": list(range(100))}

    first = store.page(*args, records)[1]
    assert first["items"] == list(range(50))
    assert store.page(*args, records, limit=100)[1]["nextCursor"] is None
    assert store.page(*args, lambda: {"items": []})[1]["items"] == []
    store.page(*args, records, limit=1)
    assert store.page(*args, None, cursor=first["nextCursor"])[0] == 409
    for limit in (0, 101, "", "-1", "x"):
        assert store.page(*args, None, limit=limit)[0] == 400
    for cursor in ("", "not-a-cursor", first["nextCursor"].replace(".50.", ".51.")):
        assert store.page(*args, None, cursor=cursor)[0] == 400
