"""SC-37·43 병렬 조회 이력의 합성 검산."""

import pytest

from test_grant_snapshot_recovery import assert_restart, before_revocation


def page(snapshot, number, status=200):
    return dict(
        method="GET",
        path="/grants",
        status=status,
        reservationId="A",
        snapshotId=snapshot if status == 200 else None,
        cursor=f"{snapshot}.{number}" if number else None,
        nextCursor=f"{snapshot}.{number + 1}" if number < 2 and status == 200 else None,
        grantIds=[["g-first", "g-old", "z-active"][number]] if status == 200 else [],
    )


@pytest.mark.parametrize("failure", [409, 503])
def test_interleaved_scans(failure):
    calls = [page("old", 0), page("parallel", 0), page("old", 1, failure), page("partial", 0)]
    complete = [page("fresh", i) for i in range(3)]
    revoke = dict(method="PUT", path="/access-revocations/key")
    assert_restart(before_revocation(calls + complete + [revoke]), failure)
    for invalid in [
        complete[:2],
        complete[:2] + [page("other", 2)],
        [complete[0], dict(complete[1], cursor="wrong"), complete[2]],
        complete[:2] + [dict(complete[2], nextCursor="more")],
        complete[:2] + [dict(complete[2], grantIds=["g-old"])],
        complete[:2] + [revoke, complete[2]],
    ]:
        with pytest.raises(pytest.fail.Exception):
            assert_restart(before_revocation(calls + invalid + [revoke]), failure)
