"""정지한 로컬 Compose 프로젝트의 지정된 시뮬레이션만 초기화한다."""

import argparse
import inspect
import json
import re
import shutil
import subprocess
from pathlib import Path


def reset_dirs(mode, data, origins):
    if mode not in ("demo", "random", "chaos"):
        raise ValueError("시뮬레이션 모드 필요")
    target = data / mode
    anchor = origins / f"{mode}.origin"
    if target.is_symlink() or anchor.is_symlink():
        raise ValueError("링크 초기화 거부")
    if not target.is_dir() or not anchor.is_file():
        raise ValueError("초기화할 모드 없음")
    shutil.rmtree(target)
    anchor.unlink()


def reset(project, mode, run):
    if not re.fullmatch("[a-z0-9][a-z0-9_-]*", project) or mode not in ("demo", "random", "chaos"):
        raise ValueError("프로젝트와 모드를 명시하세요")
    mounts = []
    for key, dest in (("simulation-data", "/simulation"), ("mode-data", "/origins")):
        name = f"{project}_{key}"
        volume, = json.loads(run(["docker", "volume", "inspect", name]))
        labels = volume.get("Labels") or {}
        if (volume.get("Name") != name or labels.get("com.docker.compose.project") != project
                or labels.get("com.docker.compose.volume") != key or volume.get("Options")
                or volume.get("Driver", "local") != "local"):
            raise ValueError("프로젝트 전용 로컬 볼륨 필요")
        if run(["docker", "ps", "-aq", "--filter", f"volume={name}"]).strip():
            raise ValueError("연결된 컨테이너를 먼저 내리세요")
        mounts.extend(["--mount", f"type=volume,source={name},target={dest},volume-nocopy"])
    code = ("import shutil, sys\nfrom pathlib import Path\n" + inspect.getsource(reset_dirs)
            + "\nreset_dirs(sys.argv[1], Path('/simulation'), Path('/origins'))")
    run(["docker", "run", "--rm", "--network=none", "--read-only", *mounts,
         "python:3.12-slim", "python", "-I", "-c", code, mode])


def docker(argv):
    return subprocess.run(argv, check=True, stdout=subprocess.PIPE, text=True).stdout


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project")
    parser.add_argument("mode", choices=("demo", "random", "chaos"))
    args = parser.parse_args()
    try:
        reset(args.project, args.mode, docker)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"초기화 실패. {error}\n")
