import json
from random import Random
from threading import RLock


def log(row):
    print(json.dumps(row), flush=True)


class Chaos:
    def __init__(self, env, emit=log):
        self.enabled = env.get("SIM_MODE") == "chaos"
        self.rng = Random("chaos:" + env.get("SIM_SEED", "stayready"))
        self.faults = env.get("CHAOS_FAULTS", "none").split(",") if self.enabled else []
        self.remaining = set(self.faults) - {"none"}
        self.duplicate = float(env.get("WEBHOOK_DUPLICATE_PROBABILITY", "0.05")) if self.enabled else 0
        self.delay = float(env.get("WEBHOOK_DELAY_PROBABILITY", "0.10")) if self.enabled else 0
        self.lock = RLock()
        self.emit = emit
        self.sequence = 0
        self.queue = []
        self.held = None

    def record(self, fault, target):
        with self.lock:
            self.sequence += 1
            self.emit(dict(kind="fault", sequence=self.sequence, fault=fault, target=target))

    def take(self, fault, target):
        with self.lock:
            if fault not in self.remaining:
                return False
            self.remaining.remove(fault)
            self.record(fault, target)
            return True

    def finish(self):
        for fault in self.faults:
            self.take(fault, None)

    def delivery(self, event, now):
        if not self.enabled:
            return [event]
        key = tuple(event[k] for k in ("producer", "propertyId", "sourceId"))
        version = event["sourceVersion"]
        target = event["eventId"]
        packets = [event]
        if self.rng.random() < self.duplicate:
            packets.append(event)
            self.record("duplicate", target)
        due = now
        if self.rng.random() < self.delay:
            due += 30
            self.record("delay", target)
        if isinstance(version, int) and self.take("reverse", target):
            self.held = (key, version, now + 30, packets)
            return []
        self.release_expired(now)
        if self.held and self.held[0] == key and isinstance(version, int) and version > self.held[1]:
            packets.extend(self.held[3])
            self.held = None
        self.queue.append((due, packets))
        return self.ready(now)

    def release_expired(self, now):
        if self.held and self.held[2] <= now:
            self.queue.append(self.held[2:])
            self.held = None

    def ready(self, now):
        self.release_expired(now)
        result = [e for due, packets in self.queue if due <= now for e in packets]
        self.queue = [(due, packets) for due, packets in self.queue if due > now]
        return result
