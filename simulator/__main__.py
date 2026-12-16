import os
import signal
from threading import Event

from .runtime import Runtime, running


def main():
    stop = Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    with running(Runtime(os.environ)):
        stop.wait()


if __name__ == "__main__":
    main()
