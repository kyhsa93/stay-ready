import json
import os
import sys
from http.client import HTTPConnection

from tools.e2e.start import endpoints


def control(message, env):
    port = endpoints(env)[message["service"]]
    token = json.loads(env["E2E_TOKENS"])["worker"]
    if not token or not isinstance(message["details"], dict) or not message["action"]:
        raise ValueError("제어 인자와 인증 정보를 확인하세요")
    connection = HTTPConnection("127.0.0.1", port, timeout=16)
    try:
        connection.request(
            "POST",
            "/__control",
            body=json.dumps(message),
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {token}",
            },
        )
        response = connection.getresponse()
        if not 200 <= response.status < 300:
            raise RuntimeError(f"제어 요청 실패 HTTP {response.status}")
        body = response.read()
        return json.loads(body) if body else None
    finally:
        connection.close()


if __name__ == "__main__":
    print(json.dumps(control(json.load(sys.stdin), os.environ)))
