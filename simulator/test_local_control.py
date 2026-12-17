import json

import pytest

from simulator.local_control import reset, reset_dirs
from tests.random_generation import Run


@pytest.mark.parametrize("override", [{"Driver": "remote"}, {"Options": {"type": "bind"}}])
def test_reset_rejects_nonlocal_mount(override):
    def run(argv):
        assert argv[1:3] == ["volume", "inspect"]
        return json.dumps([dict(Name=argv[-1], Labels={
            "com.docker.compose.project": "sample",
            "com.docker.compose.volume": "simulation-data",
        }, **override)])

    with pytest.raises(ValueError):
        reset("sample", "random", run)


def test_reset_rejects_link(tmp_path):
    data, other = tmp_path / "data", tmp_path / "other"
    data.mkdir()
    other.mkdir()
    (data / "demo").symlink_to(other)
    origin = tmp_path / "demo.origin"
    origin.touch()
    with pytest.raises(ValueError):
        reset_dirs("demo", data, tmp_path)
    assert other.is_dir() and origin.is_file()


def test_pause_during_state_read():
    run = Run()
    control = run.worker.control

    def pause(*args):
        run.worker.pause()
        return control(*args)

    run.worker.control = pause
    run.advance(0, 1, 2)
    assert not run.writes
    run.worker.control = control
    run.worker.resume()
    run.advance(3)
    assert len(run.writes) == 1
