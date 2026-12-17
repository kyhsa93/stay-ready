import json
import os
from http.client import HTTPConnection

from .runtime import PORTS


def check():
    token = json.loads(os.environ["E2E_TOKENS"])["worker"]
    for service, port in PORTS.items():
        connection = HTTPConnection("127.0.0.1", port, timeout=2)
        try:
            connection.request("GET", "/__ready", headers={"Authorization": "Bearer " + token})
            response = connection.getresponse()
            if response.status != 200 or json.load(response) != {"service": service}:
                raise SystemExit(1)
        finally:
            connection.close()


if __name__ == "__main__":
    check()
