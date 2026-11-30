import json

import pytest

from pb_worker.commands import CommandRefused, Runner, detect, parse_counts


def test_maven_wrapper_is_preferred(tmp_path):
    (tmp_path / "pom.xml").write_text("<project/>")
    (tmp_path / "mvnw").write_text("#!/bin/sh\n")

    found = detect(tmp_path)

    assert found.test == ["./mvnw", "-q", "-B", "test"]
    assert found.lint is None


def test_gradle_is_found(tmp_path):
    (tmp_path / "gradlew").write_text("#!/bin/sh\n")

    assert detect(tmp_path).test == ["./gradlew", "test"]


def test_npm_scripts_are_found(tmp_path):
    (tmp_path / "package.json").write_text(json.dumps({"scripts": {"test": "vitest run", "lint": "eslint .", "build": "vite build"}}))

    found = detect(tmp_path)

    assert found.test == ["npm", "run", "test"]
    assert found.lint == ["npm", "run", "lint"]
    assert found.build == ["npm", "run", "build"]


@pytest.mark.parametrize(
    "argv",
    [["curl", "https://evil.example"], ["bash", "-c", "ls"], ["npm", "run", "deploy"], ["./mvnw", "deploy"]],
)
def test_commands_outside_the_allowlist_are_refused(tmp_path, argv):
    (tmp_path / "package.json").write_text(json.dumps({"scripts": {"test": "vitest run", "deploy": "x"}}))
    runner = Runner(tmp_path, detect(tmp_path), timeout_seconds=10)

    with pytest.raises(CommandRefused):
        runner.run(argv)


def test_an_allowed_command_runs_and_keeps_the_tail(tmp_path):
    (tmp_path / "package.json").write_text(json.dumps({"scripts": {"test": "node -e \"console.log('ok')\""}}))
    runner = Runner(tmp_path, detect(tmp_path), timeout_seconds=60)

    result = runner.run(["npm", "run", "test"])

    assert result.exit_code == 0
    assert "ok" in result.output_tail
    assert result.timed_out is False


def test_a_command_past_its_time_is_stopped(tmp_path):
    (tmp_path / "package.json").write_text(json.dumps({"scripts": {"test": "node -e \"setTimeout(()=>{}, 60000)\""}}))
    runner = Runner(tmp_path, detect(tmp_path), timeout_seconds=1)

    result = runner.run(["npm", "run", "test"])

    assert result.timed_out is True
    assert result.exit_code != 0


def test_counts_from_maven():
    output = "[INFO] Results:\n[ERROR] Tests run: 12, Failures: 1, Errors: 1, Skipped: 2\n"

    assert parse_counts(output) == (8, 2, 12)


def test_counts_from_vitest():
    assert parse_counts(" Tests  3 failed | 12 passed (15)\n") == (12, 3, 15)


def test_counts_from_jest():
    assert parse_counts("Tests:       1 failed, 11 passed, 12 total\n") == (11, 1, 12)


def test_no_counts_when_unknown():
    assert parse_counts("BUILD SUCCESSFUL\n") == (None, None, None)


def test_a_process_left_behind_by_a_command_is_stopped(tmp_path):
    import os
    import time

    from pb_worker.commands import StackCommands

    pid_file = tmp_path / "child.pid"
    command = ["sh", "-c", f"sleep 30 >/dev/null 2>&1 & echo $! > {pid_file}"]
    runner = Runner(tmp_path, StackCommands(test=command), timeout_seconds=30)

    result = runner.run(command)

    assert result.exit_code == 0
    child = int(pid_file.read_text())
    time.sleep(0.3)
    try:
        os.kill(child, 0)
        alive = True
        os.kill(child, 9)
    except ProcessLookupError:
        alive = False
    assert not alive
