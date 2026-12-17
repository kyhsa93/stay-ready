import json
import os
import sys
from datetime import datetime, timezone

from .run_log import DEFAULTS


def summarize(run_id, records, facts, new_notices):
    selected = [r for r in records if r.get("runId") == run_id]
    start, = [r for r in selected if r["kind"] == "run"]
    settings = {k: v for k, v in start["settings"].items() if k in DEFAULTS or k == "SIM_CLOCK_ORIGIN"}
    plans = {r["sequence"]: r for r in selected if r["kind"] == "plan"}
    events = []
    seen = set()
    for row in selected:
        if row["kind"] != "committed":
            continue
        seq = row["sequence"]
        key = row["producer"], row["eventId"]
        fact = facts[key]
        if seq in seen or plans[seq]["producer"] != key[0] or fact["sourceVersion"] != row["sourceVersion"]:
            raise ValueError("계획과 원본의 순번, 발신자 또는 버전이 다릅니다")
        seen.add(seq)
        events.append(dict(sequence=seq, producer=key[0], eventId=key[1],
                           scheduledAt=plans[seq].get("scheduledAt"),
                           sourceVersion=row["sourceVersion"], attempts=fact["attempts"],
                           receivedAt=fact["receivedAt"], processed=fact["processed"],
                           deliveredAt=fact.get("deliveredAt"), retries=fact.get("retries", 0),
                           quarantined=fact.get("quarantined", 0)))
    arrivals = sorted((e for e in events if e["receivedAt"]), key=lambda e: e["receivedAt"])
    for order, event in enumerate(arrivals, start=1):
        event["arrivalOrder"] = order
    failed = sum(r["kind"] == "skipped" for r in selected)
    return dict(runId=run_id, settings=settings, version=start.get("version"),
                startedAt=start.get("startedAt"), generated=len(plans), committed=len(events),
                attempts=sum(e["attempts"] for e in events),
                repeatAttempts=sum(max(0, e["attempts"] - 1) for e in events),
                received=len(arrivals),
                processed=sum(len(e["processed"]) for e in events),
                failed=failed, waiting=len(plans) - failed - len(events)
                + sum(not e["receivedAt"] or len(e["processed"]) < 2 for e in events),
                newNotices=new_notices, events=events)


def utc(value):
    return value.replace(tzinfo=timezone.utc).isoformat() if value else None


def inspect(runtime, records):
    start = next(r for r in reversed(records) if r["kind"] == "run")
    since = datetime.fromisoformat(start["startedAt"]).astimezone(timezone.utc).replace(tzinfo=None)
    keys = {(r["producer"], r["eventId"]) for r in records
            if r["kind"] == "committed" and r["runId"] == start["runId"]}
    facts = {}
    with runtime.transaction() as db:
        db.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
        db.execute("""SELECT COUNT(*) AS n FROM mock_guest_notice WHERE notice_kind <> 'initial'
                      AND status='succeeded' AND dispatched_at >= %s""", (since,))
        notices = db.fetchone()["n"]
        db.execute("""SELECT o.producer,o.event_id,o.delivery_attempts,o.delivered_at,i.received_at,
                        JSON_UNQUOTE(JSON_EXTRACT(o.envelope_json,'$.sourceVersion')) AS version,
                        r.subscriber,t.attempts,t.quarantined_at
                      FROM event_outbox o LEFT JOIN event_inbox i USING(producer,event_id)
                      LEFT JOIN subscriber_receipt r USING(producer,event_id)
                      LEFT JOIN (
                          SELECT producer,event_id,SUM(attempts) attempts,COUNT(quarantined_at) quarantined_at
                          FROM subscriber_retry GROUP BY producer,event_id
                      ) t USING(producer,event_id)
                      WHERE o.producer IN ('pms','housekeeping') AND o.created_at >= %s
                      ORDER BY o.created_at,r.subscriber""", (since,))
        for item in db.fetchall():
            key = item["producer"], item["event_id"]
            if key not in keys:
                continue
            if key not in facts:
                facts[key] = dict(attempts=item["delivery_attempts"], sourceVersion=int(item["version"]),
                                  deliveredAt=utc(item["delivered_at"]), receivedAt=utc(item["received_at"]),
                                  processed=[], retries=int(item["attempts"] or 0),
                                  quarantined=item["quarantined_at"] or 0)
            if item["subscriber"]:
                facts[key]["processed"].append(item["subscriber"])
    return summarize(start["runId"], records, facts, notices)


if __name__ == "__main__":
    from .runtime import Runtime

    try:
        rows = [json.loads(line) for line in sys.stdin if line.startswith("{")]
        print(json.dumps(inspect(Runtime(os.environ), rows)))
    except Exception:
        sys.exit("실행 로그와 모의 DB의 사건 식별자, 버전, 시각을 확인하세요.")
