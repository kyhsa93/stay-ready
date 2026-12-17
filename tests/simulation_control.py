"""SC-06·39의 생성기 일시정지와 프로젝트별 초기화 격리."""

import json

import pytest

from tests.random_generation import Run


def test_pause_resume():
    active = Run()
    active.advance(0, 1)
    active.worker.pause()
    active.advance(2, 3, 60)
    assert len(active.writes) == 1
    assert any(row["kind"] == "committed" for row in active.logs)
    active.worker.resume()
    active.advance(61, 62, 63)
    replay = Run()
    replay.advance(0, 1, 2, 3)
    assert [w[1:] for w in active.writes] == [w[1:] for w in replay.writes]
    assert [r["sequence"] for r in active.logs if r["kind"] == "plan"] == [1, 2, 3]


@pytest.mark.parametrize("project,mode", [
    ("", "demo"), ("-a", "demo"), ("../p", "demo"), ("tc340", ""),
    ("tc340", "../mysql-data"), ("tc340", "demo,random"), ("tc340", "default"),
])
def test_explicit_scope(project, mode):
    from simulator.local_control import reset

    with pytest.raises(ValueError):
        reset(project, mode, lambda argv: pytest.fail(str(argv)))


@pytest.mark.parametrize("owner,busy", [("elsewhere", False), ("tc340", True), ("tc340", False)])
def test_volume_ownership(owner, busy):
    from simulator.local_control import reset

    inspected = set()
    mutations = []

    def docker(argv):
        assert argv[0] == "docker"
        if argv[1:3] == ["volume", "inspect"]:
            name = argv[-1]
            key = name.removeprefix("tc340_")
            assert key in {"simulation-data", "mode-data"}
            inspected.add(key)
            return json.dumps([{"Name": name, "Labels": {
                "com.docker.compose.project": owner,
                "com.docker.compose.volume": key,
            }}])
        if argv[1] == "ps":
            return "container-id\n" if busy else ""
        assert argv[1] == "run"
        mutations.append(" ".join(argv))
        return ""

    if busy or owner != "tc340":
        with pytest.raises(ValueError):
            reset("tc340", "random", docker)
        assert not mutations
    else:
        reset("tc340", "random", docker)
        assert inspected == {"simulation-data", "mode-data"}
        command, = mutations
        for name in ("tc340_simulation-data", "tc340_mode-data", "random"):
            assert name in command
        assert "mysql-data" not in command


def test_reset_only_selected_mode(tmp_path):
    from simulator.local_control import reset_dirs

    data, origins = tmp_path / "simulation", tmp_path / "mode"
    data.mkdir()
    origins.mkdir()
    for mode in ("random", "chaos", "demo"):
        (data / mode).mkdir()
        (data / mode / "marker").write_text(mode)
        (origins / (mode + ".origin")).write_text(mode)
    reset_dirs("random", data, origins)
    assert not (data / "random" / "marker").exists()
    assert not (origins / "random.origin").exists()
    for mode in ("chaos", "demo"):
        assert (data / mode / "marker").read_text() == mode
        assert (origins / (mode + ".origin")).read_text() == mode
