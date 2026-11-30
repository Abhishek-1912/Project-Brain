"""The only commands the agent may run: the repository's own build, test and lint commands, found from its files."""

import json
import os
import re
import signal
import subprocess
from dataclasses import dataclass
from pathlib import Path

OUTPUT_TAIL = 4000


class CommandRefused(Exception):
    """Not one of the repository's own commands."""


@dataclass(frozen=True)
class StackCommands:
    test: list[str] | None = None
    lint: list[str] | None = None
    build: list[str] | None = None
    install: list[str] | None = None

    def allowed(self) -> list[list[str]]:
        return [c for c in (self.test, self.lint, self.build, self.install) if c]


@dataclass(frozen=True)
class CommandResult:
    exit_code: int
    passed: int | None
    failed: int | None
    total: int | None
    output_tail: str
    timed_out: bool


def detect(root) -> StackCommands:
    root = Path(root)
    if (root / "mvnw").exists() or (root / "pom.xml").exists():
        maven = "./mvnw" if (root / "mvnw").exists() else "mvn"
        return StackCommands(test=[maven, "-q", "-B", "test"], build=[maven, "-q", "-B", "-DskipTests", "package"])
    if (root / "gradlew").exists() or (root / "build.gradle").exists() or (root / "build.gradle.kts").exists():
        gradle = "./gradlew" if (root / "gradlew").exists() else "gradle"
        return StackCommands(test=[gradle, "test"], build=[gradle, "build", "-x", "test"])
    package = root / "package.json"
    if package.exists():
        try:
            scripts = json.loads(package.read_text()).get("scripts") or {}
        except (ValueError, AttributeError):
            scripts = {}
        script = lambda name: ["npm", "run", name] if name in scripts else None  # noqa: E731
        install = ["npm", "ci"] if (root / "package-lock.json").exists() else ["npm", "install"]
        return StackCommands(test=script("test"), lint=script("lint"), build=script("build"), install=install)
    return StackCommands()


class Runner:
    def __init__(self, root, commands: StackCommands, timeout_seconds: int) -> None:
        self.root = Path(root)
        self.commands = commands
        self.timeout_seconds = timeout_seconds

    def run(self, argv: list[str]) -> CommandResult:
        if list(argv) not in self.commands.allowed():
            raise CommandRefused(" ".join(argv))
        env = {**os.environ, "CI": "true"}
        process = subprocess.Popen(
            argv, cwd=self.root, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True
        )
        try:
            output, _ = process.communicate(timeout=self.timeout_seconds)
            timed_out = False
        except subprocess.TimeoutExpired:
            _stop_group(process.pid)
            output, _ = process.communicate()
            timed_out = True
        # Nothing the command started may keep running, for example to change .git or read git's environment later.
        _stop_group(process.pid)
        _stop_strays()
        text = (output or b"").decode("utf-8", errors="replace")
        passed, failed, total = parse_counts(text)
        exit_code = process.returncode if not timed_out else -9
        return CommandResult(exit_code, passed, failed, total, text[-OUTPUT_TAIL:], timed_out)


def _stop_group(group: int) -> None:
    try:
        os.killpg(group, signal.SIGKILL)
    except (ProcessLookupError, PermissionError):
        pass


def _stop_strays() -> None:
    """In the container the worker is process 1, so every other process was started by a command. Stop them all."""
    if os.getpid() != 1:
        return
    for entry in os.listdir("/proc"):
        if entry.isdigit() and int(entry) != 1:
            try:
                os.kill(int(entry), signal.SIGKILL)
            except (ProcessLookupError, PermissionError):
                pass


_MAVEN = re.compile(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)(?!.*--)")
_VITEST = re.compile(r"Tests\s+(?:(\d+) failed\s*\|\s*)?(\d+) passed(?:\s*\|\s*\d+ skipped)?\s*\((\d+)\)")
_JEST = re.compile(r"Tests:\s+(?:(\d+) failed,\s*)?(?:\d+ skipped,\s*)?(\d+) passed,\s*(\d+) total")


def parse_counts(output: str) -> tuple[int | None, int | None, int | None]:
    """(passed, failed, total) from Maven Surefire, Vitest or Jest output, or Nones when unknown."""
    maven = [m for m in _MAVEN.finditer(output) if " in " not in output[m.start():output.find("\n", m.start())]]
    if maven:
        run, failures, errors, skipped = (int(x) for x in maven[-1].groups())
        return run - failures - errors - skipped, failures + errors, run
    for pattern in (_VITEST, _JEST):
        found = list(pattern.finditer(output))
        if found:
            failed, passed, total = found[-1].groups()
            return int(passed), int(failed or 0), int(total)
    return None, None, None
