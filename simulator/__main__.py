import os
import signal
from threading import Event

from .live_examples import run
from .runtime import Runtime, running


def main():
    stop = Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    runtime = Runtime(os.environ)
    with running(runtime):
        if os.environ.get("SIM_NETWORK") == "compose" and "SIM_MODE" not in os.environ:
            run(runtime, stop)
        else:
            stop.wait()


if __name__ == "__main__":
    main()
