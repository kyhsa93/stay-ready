import os
from types import SimpleNamespace
from collections import Counter

import pytest

CASES = {
    "X01": (
        dict(competing=[409, 201], same=[200, 201], commands=["q2"]),
        dict(commands=["q1", "q2"]),
        lambda r: sorted(r.competing) == [201, 409]
        and sorted(r.same) == [200, 201]
        and r.commands == [["q1", "q2"][r.competing.index(201)]],
    ),
    "X02": (
        dict(proposals=["q1"], cross=[404, 404], writes=[]),
        dict(cross=[200, 201]),
        lambda r: "q2" not in r.proposals and r.cross == [404, 404] and not r.writes,
    ),
    "X03": (
        dict(ids=["a", "b", "c"], wrong=[404, 403]),
        dict(ids=["a", "a", "a"]),
        lambda r: len(set(r.ids)) == 3 and r.wrong == [404, 403],
    ),
    "X04": (
        dict(before=["A"], after=["B"], batch=[["A"], ["B"]]),
        dict(after=["A"]),
        lambda r: r.before == ["A"]
        and r.after == ["B"]
        and r.batch == [r.before, r.after],
    ),
    "X05": (
        dict(
            valid=[202] * 4,
            invalid=[400, 400, 400],
            writes=[],
            stale_lookup=1,
            versions=[13, 13],
        ),
        dict(invalid=[202, 400, 400]),
        lambda r: r.valid == [202] * 4
        and r.invalid == [400] * 3
        and not r.writes
        and r.stale_lookup
        and r.versions[0] == r.versions[1],
    ),
    "X06": (
        dict(codes=[202, 201], revoked=["g1"], success=1, other=[]),
        dict(other=["assign"]),
        lambda r: r.codes == [202, 201]
        and len(r.revoked) == r.success == 1
        and not r.other,
    ),
    "X07": (
        dict(codes=[201, 200, 201, 409], alerts=["d1", "d2"]),
        dict(alerts=["d1", "d1", "d2"]),
        lambda r: r.codes == [201, 200, 201, 409]
        and len(set(r.alerts)) == len(r.alerts) == 2,
    ),
    "X08": (
        dict(codes=[503, 409], status="unknown", retry=[], writes=[]),
        dict(retry=[1]),
        lambda r: r.codes == [503, 409]
        and r.status == "unknown"
        and not r.retry
        and not r.writes,
    ),
    "TC-01": (
        dict(status="ready", actions=[], commands=[], read=None),
        dict(commands=["send"]),
        lambda r: r.status == "ready"
        and not r.actions
        and not r.commands
        and r.read is None,
    ),
    "TC-02": (
        dict(
            priority="urgent",
            events=[
                "revoke",
                "approve",
                "assigned",
                "revoked",
                "grant",
                "send",
                "ready",
            ],
            rooms=[1205],
        ),
        dict(events=["approve", "assigned", "grant", "revoked", "send", "ready"]),
        lambda r: r.priority == "urgent"
        and r.rooms == [1205]
        and r.events[:2] == ["revoke", "approve"]
        and set(r.events[2:4]) == {"assigned", "revoked"}
        and r.events[4:] == ["grant", "send", "ready"],
    ),
    "TC-03": (
        dict(requeries=1, proposal="superseded", commands=[]),
        dict(commands=["assign"]),
        lambda r: r.requeries > 0 and r.proposal == "superseded" and not r.commands,
    ),
    "TC-04": (
        dict(
            priority="urgent",
            unknown=["revocation"],
            last="15:30",
            held=[],
            after=["grant", "send"],
        ),
        dict(held=["grant"]),
        lambda r: r.priority == "urgent"
        and r.last
        and "revocation" in r.unknown
        and not r.held
        and r.after == ["grant", "send"],
    ),
    "TC-05": (
        dict(log=["PUT", "GET", "recheck"], receipts=["n8"]),
        dict(log=["PUT", "PUT", "GET", "recheck"]),
        lambda r: r.log == ["PUT", "GET", "recheck"] and len(r.receipts) == 1,
    ),
    "TC-06": (
        dict(arrivals=["B"], queued="cancelled", after=[]),
        dict(after=["send"]),
        lambda r: "A" not in r.arrivals and r.queued == "cancelled" and not r.after,
    ),
    "TC-07": (
        dict(
            levels="normal normal watch watch urgent urgent".split(),
            alerts=[("14:00:01", "1203"), ("15:30:00", "1203")],
            fault="urgent",
            ready=[],
        ),
        dict(alerts=[("14:00:00", "1203")]),
        lambda r: r.levels == ["normal"] * 2 + ["watch"] * 2 + ["urgent"] * 2
        and r.fault == "urgent"
        and not r.ready
        and r.alerts == [("14:00:01", "1203"), ("15:30:00", "1203")],
    ),
    "TC-08": (
        dict(candidates=[[], [], [], [], []], notifications=[], priority="urgent"),
        dict(candidates=[[], [1205], [], [], []]),
        lambda r: len(r.candidates) == 5
        and not any(r.candidates)
        and not r.notifications
        and r.priority == "urgent",
    ),
    "TC-09": (
        dict(
            excluded=["A"],
            failures=["assignment", "condition", "access", "notice"],
            ready=[],
        ),
        dict(ready=["A"]),
        lambda r: "A" in r.excluded
        and not r.ready
        and r.failures == ["assignment", "condition", "access", "notice"],
    ),
    "TC-10": (
        dict(periodic="unmet", stale="unknown", last="15:20", restored="ready"),
        dict(stale="met"),
        lambda r: r.periodic == "unmet"
        and r.stale == "unknown"
        and r.last == "15:20"
        and r.restored == "ready",
    ),
    "TC-11": (
        dict(
            urgent=[["A"], ["B"]],
            totals=[2, 1],
            detail=["16:00", "condition", "recheck", "15:30", "fault"],
        ),
        dict(urgent=[["A", "B"], ["B"]]),
        lambda r: r.totals == [2, 1]
        and r.urgent == [["A"], ["B"]]
        and r.detail == ["16:00", "condition", "recheck", "15:30", "fault"],
    ),
    "TC-12": (
        dict(transient=["retry", "send", "recheck"], unknown=[], permanent=[]),
        dict(unknown=["retry"]),
        lambda r: r.transient == ["retry", "send", "recheck"]
        and not r.unknown
        and not r.permanent,
    ),
    "TC-13": (
        dict(ids=["today"], total=1, targets=["today"]),
        dict(ids=["yesterday", "today"]),
        lambda r: r.total == len(r.ids) == 1
        and "today" in r.ids
        and set(r.targets) <= set(r.ids),
    ),
    "TC-14": (
        dict(before_tick=["excluded", "assignment", "condition", "access", "ready"]),
        dict(before_tick=["ready"] * 5),
        lambda r: r.before_tick
        == ["excluded", "assignment", "condition", "access", "ready"],
    ),
    "TC-15": (
        dict(reasons=["cleaning", "inspection", "room-mismatch"], ready=[]),
        dict(ready=[1203]),
        lambda r: not r.ready
        and r.reasons == ["cleaning", "inspection", "room-mismatch"],
    ),
    "TC-16": (
        dict(failed_night=2, proposal=1205, before=[], after=["check", "assign-A"]),
        dict(before=["assign-A"]),
        lambda r: r.failed_night == 2
        and r.proposal == 1205
        and not r.before
        and r.after == ["check", "assign-A"],
    ),
    "TC-17": (
        dict(events=["lookup", "send", "ready"], rooms=[1205]),
        dict(rooms=[1203]),
        lambda r: r.events == ["lookup", "send", "ready"] and r.rooms == [1205],
    ),
    "TC-18": (
        dict(permanent=[], unknown=[], priority="urgent", resolved=["grant", "send"]),
        dict(permanent=["retry"]),
        lambda r: not r.permanent
        and not r.unknown
        and r.priority == "urgent"
        and r.resolved == ["grant", "send"],
    ),
    "TC-19": (
        dict(ontime=["A", "B"], eligible=["A", "B", "C"], wrong=["A"], missed=["C"]),
        dict(eligible=["A", "B", "C", "D"]),
        lambda r: len(r.ontime) == 2
        and len(r.eligible) == 3
        and "D" not in r.eligible
        and len(r.wrong) == len(r.missed) == 1
        and set(r.wrong).isdisjoint(r.missed),
    ),
    "TC-20": (
        dict(failures=["assignment", "assignment"], proposals=[1205, 1205], before=[]),
        dict(proposals=[1205, 1203]),
        lambda r: r.failures == ["assignment"] * 2
        and r.proposals == [1205] * 2
        and not r.before,
    ),
    "TC-21": (
        dict(rechecked=["fault", "inspection"], retained=[], commands=[]),
        dict(retained=[1205]),
        lambda r: set(r.rechecked) == {"fault", "inspection"}
        and not r.retained
        and not r.commands,
    ),
    "TC-22": (
        dict(receipts=[(1, 1203), (2, 1205)], current=2),
        dict(receipts=[(1, 1203), (2, 1205), (2, 1205)]),
        lambda r: r.current == 2
        and Counter(r.receipts) == {(1, 1203): 1, (2, 1205): 1},
    ),
    "TC-23": (
        dict(retry="cancelled", after=[], arrivals=[]),
        dict(after=["retry"]),
        lambda r: r.retry == "cancelled" and not r.after and "A" not in r.arrivals,
    ),
    "TC-24": (
        dict(urgent=[["A"], []], revoke=["A"], rooms=[1205], other_changes=[]),
        dict(revoke=["A", "B"]),
        lambda r: r.urgent == [["A"], []]
        and r.revoke == ["A"]
        and r.rooms == [1205]
        and not r.other_changes,
    ),
    "TC-25": (
        dict(
            final="inspection", history=["inspection"], notices=["n8"], restored="ready"
        ),
        dict(final="ready"),
        lambda r: r.final == "inspection"
        and r.final in r.history
        and len(r.notices) == 1
        and r.restored == "ready",
    ),
    "TC-26": (
        dict(
            successes=["assign", "revoke", "grant", "send"],
            lookups=["grant", "assign", "send", "revoke"],
        ),
        dict(successes=["assign", "revoke", "grant", "send", "send"]),
        lambda r: Counter(r.successes)
        == Counter(r.lookups)
        == Counter(["assign", "revoke", "grant", "send"]),
    ),
    "TC-27": (
        dict(
            stage="awaiting-confirmations",
            pending=[],
            active=["revoke", "grant", "send"],
            empty=["grant", "send"],
            unavailable=[],
        ),
        dict(unavailable=["grant"]),
        lambda r: r.stage == "awaiting-confirmations"
        and not r.pending
        and not r.unavailable
        and r.active == ["revoke"] + r.empty
        and r.empty == ["grant", "send"],
    ),
    "TC-28": (
        dict(original=0, retries=[1], success=1, memo=[], room=["grant", "send"]),
        dict(retries=[1, 1]),
        lambda r: not r.original
        and r.retries == [1]
        and r.success == 1
        and not r.memo
        and r.room == ["grant", "send"],
    ),
    "TC-29": (
        dict(cancel_first=[], handoff_first=["succeeded"], after=[]),
        dict(cancel_first=["handoff"]),
        lambda r: not r.cancel_first
        and not r.after
        and r.handoff_first == ["succeeded"],
    ),
    "TC-30": (
        dict(
            codes=[201, 200, 201, 404],
            ids=["a", "a", "b"],
            results=["unknown", "excluded"],
        ),
        dict(ids=["a", "b", "c"]),
        lambda r: r.codes == [201, 200, 201, 404]
        and r.ids[0] == r.ids[1] != r.ids[2]
        and r.results == ["unknown", "excluded"],
    ),
    "TC-31": (
        dict(stages=["rechecking", "blocked", "completed", "completed"], sent=1),
        dict(stages=["rechecking", "completed", "completed", "blocked"]),
        lambda r: r.stages == ["rechecking", "blocked", "completed", "completed"]
        and r.sent == 1,
    ),
    "TC-32": (
        dict(old="superseded", approvals=["q1", "q2"], assigned=1206, notices=[1206]),
        dict(notices=[1205]),
        lambda r: r.old == "superseded"
        and len(r.approvals) == 2
        and r.assigned != 1205
        and r.notices == [r.assigned],
    ),
    "TC-33": (
        dict(rollback=[], delivery=["e1", "e1"], effects=1),
        dict(delivery=["e1", "e2"]),
        lambda r: not r.rollback
        and len(r.delivery) == 2
        and len(set(r.delivery)) == r.effects == 1,
    ),
    "TC-34": (
        dict(alerts=["delay1", "delay2"]),
        dict(alerts=["delay1", "delay1"]),
        lambda r: len(r.alerts) == len(set(r.alerts)) == 2,
    ),
    "TC-35": (
        dict(metrics=[(2, 3), (40, 100), (1, 2), (1, 2), (1, 2)]),
        dict(metrics=[(2, 4), (40, 100), (1, 2), (1, 2), (2, 2)]),
        lambda r: r.metrics == [(2, 3), (40, 100)] + [(1, 2)] * 3,
    ),
    "TC-36": (
        dict(codes=[403, 404, 404, 403]),
        dict(codes=[403, 404, 200, 403]),
        lambda r: r.codes == [403, 404, 404, 403],
    ),
    "TC-37": (
        dict(rooms=[1205], found=["old"], partial="unknown", commands=[]),
        dict(partial="empty"),
        lambda r: r.rooms == [1205]
        and r.found == ["old"]
        and r.partial == "unknown"
        and not r.commands,
    ),
    "TC-38": (
        dict(
            states="scheduled in-flight unknown transient-failure permanent-failure succeeded cancelled".split()
        ),
        dict(states=["scheduled"] * 7),
        lambda r: r.states
        == [
            "scheduled",
            "in-flight",
            "unknown",
            "transient-failure",
            "permanent-failure",
            "succeeded",
            "cancelled",
        ],
    ),
    "TC-39": (
        dict(codes=[202, 202, 503, 202, 403, 409], duplicates=0, inbox=1, effects=1),
        dict(effects=2),
        lambda r: r.codes == [202, 202, 503, 202, 403, 409]
        and r.inbox == r.effects == 1
        and not r.duplicates,
    ),
    "TC-40": (
        dict(
            facts=[("pms", "e"), ("housekeeping", "e")],
            first=[0, 1],
            resumed=[1, 0],
            types=7,
        ),
        dict(resumed=[0, 0, 1]),
        lambda r: len(set(r.facts)) == 2
        and sorted(r.first) == [0, 1]
        and r.resumed == r.first[::-1]
        and r.types == 7,
    ),
    "TC-41": (
        dict(codes=[401, 403, 400, 400, 400, 202, 409], after429=1, changes=[]),
        dict(after429=2),
        lambda r: r.codes == [401, 403, 400, 400, 400, 202, 409]
        and r.after429 == 1
        and not r.changes,
    ),
    "TC-42": (
        dict(
            late="blocked",
            matching="resumed",
            reason="assignment-superseded",
            commands=[],
        ),
        dict(late="completed"),
        lambda r: r.late == "blocked"
        and r.matching == "resumed"
        and r.reason == "assignment-superseded"
        and not r.commands,
    ),
    "TC-43": (
        dict(
            scans=[1, 2, 1, 2],
            early=[],
            actions=["wait", "reuse", "stop", "same-key", "hold"],
        ),
        dict(scans=[1, 2, 2]),
        lambda r: r.scans == [1, 2, 1, 2]
        and not r.early
        and r.actions == ["wait", "reuse", "stop", "same-key", "hold"],
    ),
    "TC-44": (
        dict(codes=[200, 404, 200, 409], original="a", replayed="a", effects=[]),
        dict(replayed="b"),
        lambda r: r.codes == [200, 404, 200, 409]
        and r.original == r.replayed
        and not r.effects,
    ),
    "TC-45": (
        dict(auto=["p1"], missed=["p2"], false_alerts=["B"]),
        dict(missed=["p1"]),
        lambda r: r.auto == ["p1"] and r.missed == ["p2"] and len(r.false_alerts) == 1,
    ),
    "TC-46": (
        dict(grant="succeeded", sent=1, cancelled="excluded", commands=[]),
        dict(grant="pending"),
        lambda r: r.grant == "succeeded"
        and r.sent == 1
        and r.cancelled == "excluded"
        and not r.commands,
    ),
    "TC-47": (
        dict(
            first="superseded",
            replacement="c2",
            latest="c2",
            second="completed",
            extra=[],
        ),
        dict(replacement="c1"),
        lambda r: r.first == "superseded"
        and r.replacement == r.latest
        and r.second == "completed"
        and not r.extra,
    ),
    "TC-48": (
        dict(
            failed="candidate-source-unknown",
            invalid="no-eligible-room",
            restored=[1205],
            commands=[],
        ),
        dict(failed="no-eligible-room"),
        lambda r: r.failed == "candidate-source-unknown"
        and r.invalid == "no-eligible-room"
        and r.restored == [1205]
        and not r.commands,
    ),
    "TC-49": (
        dict(
            success="completed",
            failed=["superseded", "rechecking", "completed"],
            sent=1,
        ),
        dict(sent=2),
        lambda r: r.success == "completed"
        and r.failed == ["superseded", "rechecking", "completed"]
        and r.sent == 1,
    ),
    "TC-50": (
        dict(codes=[503, 201, 409, 200], new_commands=[0, 1, 0, 0]),
        dict(new_commands=[0, 1, 0, 1]),
        lambda r: r.codes == [503, 201, 409, 200] and r.new_commands == [0, 1, 0, 0],
    ),
}


@pytest.mark.parametrize("case", CASES)
def test_observation(case):
    record, violation, accepts = CASES[case]
    profile = os.environ.get("SR_SAMPLE", "valid")
    assert profile in ("valid", "invalid")
    observed = SimpleNamespace(
        **(record | violation if profile == "invalid" else record)
    )
    if case == "X01":
        assert not accepts(SimpleNamespace(**(record | dict(commands=["q1"]))))
    if case == "TC-40":
        assert not accepts(SimpleNamespace(**(record | dict(resumed=[0, 1]))))
    assert accepts(observed), (case, observed)
