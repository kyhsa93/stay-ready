import os
import sys
from pathlib import Path

from tools.e2e.start import endpoints, supervise


def main():
    env = dict(os.environ, E2E_CONTROL_ENABLED="1")
    port = endpoints(env)["app"]
    jars = [
        path for path in Path("backend/build/libs").glob("backend-*.jar")
        if not path.name.endswith("-plain.jar")
    ]
    if len(jars) != 1:
        raise SystemExit("backend에서 ./gradlew clean bootJar를 실행하세요")
    supervise(
        [
            [sys.executable, "-B", "-m", "simulator"],
            [
                "java",
                "-XX:TieredStopAtLevel=1",
                "-Xmx384m",
                "-jar",
                str(jars[0]),
                "--STAYREADY_SECRET_SOURCE=test",
                "--server.address=127.0.0.1",
                f"--server.port={port}",
            ],
        ],
        env,
    )


if __name__ == "__main__":
    main()
