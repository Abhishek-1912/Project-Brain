"""File tools for the agent, limited to the cloned repository. Never .git and never GitHub workflow files."""

import os
import re
import shutil
import subprocess
from pathlib import Path, PurePosixPath

MAX_READ_BYTES = 200_000
MAX_LIST = 500
MAX_HITS = 100


TEST_FOLDERS = {"test", "tests", "__tests__"}
TEST_FILE = re.compile(r".+\.test\.[^/]+|.+\.spec\.[^/]+|.+Test\.java|.+Tests\.java|.+IT\.java")


class PathRefused(Exception):
    """The path leaves the repository or names a protected place."""


def is_test_path(path: str) -> bool:
    """The files a QA run may change. Project Brain applies the same rule in QaPaths.java."""
    if not path or path.startswith("/") or "\\" in path:
        return False
    parts = path.split("/")
    if any(part in ("", ".", "..") for part in parts):
        return False
    if parts[0] == ".git" or parts[:2] == [".github", "workflows"]:
        return False
    return _under_test_folder(parts[:-1]) or TEST_FILE.fullmatch(parts[-1]) is not None


def _under_test_folder(folders: list[str]) -> bool:
    """A folder named like tests below src/main is product code, such as a package called test."""
    for index, folder in enumerate(folders):
        if folders[index : index + 2] == ["src", "main"]:
            return False
        if folder in TEST_FOLDERS:
            return True
    return False


class Workspace:
    def __init__(self, root, test_only: bool = False) -> None:
        self.root = Path(root).resolve()
        # A QA run reads everything but changes tests only.
        self.test_only = test_only

    def _writable(self, path: str) -> Path:
        if self.test_only and not is_test_path(path):
            raise PathRefused(path)
        return self.safe_path(path)

    def safe_path(self, path: str) -> Path:
        if not path or "\\" in path or "\x00" in path:
            raise PathRefused(path)
        pure = PurePosixPath(path)
        if pure.is_absolute() or ".." in pure.parts:
            raise PathRefused(path)
        lowered = [part.lower() for part in pure.parts]
        if lowered and lowered[0] == ".git":
            raise PathRefused(path)
        # A changed workflow could reach the repository's secrets, and GitHub refuses it without extra permission.
        if lowered[:2] == [".github", "workflows"]:
            raise PathRefused(path)
        full = (self.root / pure).resolve()
        if full != self.root and self.root not in full.parents:
            raise PathRefused(path)
        return full

    def list_files(self, limit: int = MAX_LIST) -> list[str]:
        found = []
        for current, folders, files in os.walk(self.root):
            folders[:] = sorted(f for f in folders if f != ".git" and f != "node_modules")
            for name in sorted(files):
                found.append(Path(current, name).relative_to(self.root).as_posix())
                if len(found) >= limit:
                    return found
        return found

    def read(self, path: str, max_bytes: int = MAX_READ_BYTES) -> str:
        with open(self.safe_path(path), "rb") as handle:
            return handle.read(max_bytes).decode("utf-8", errors="replace")

    def write(self, path: str, text: str) -> None:
        full = self._writable(path)
        full.parent.mkdir(parents=True, exist_ok=True)
        if full.is_symlink():
            raise PathRefused(path)
        full.write_text(text, encoding="utf-8")

    def delete(self, path: str) -> None:
        full = self._writable(path)
        if full.is_file() or full.is_symlink():
            full.unlink()

    def search(self, pattern: str, limit: int = MAX_HITS) -> list[str]:
        """Lines matching a plain text pattern, as path:line:text."""
        if shutil.which("rg"):
            done = subprocess.run(
                ["rg", "--line-number", "--no-heading", "--fixed-strings", "--max-count", "5", "--glob", "!.git", "--",
                 pattern, "."],
                cwd=self.root, capture_output=True, text=True, timeout=30,
            )
            hits = [line.removeprefix("./") for line in done.stdout.splitlines()]
            return sorted(hits)[:limit]
        hits = []
        needle = re.escape(pattern)
        for relative in self.list_files(limit=5000):
            try:
                lines = (self.root / relative).read_text(encoding="utf-8", errors="replace").splitlines()
            except OSError:
                continue
            for number, line in enumerate(lines, start=1):
                if re.search(needle, line):
                    hits.append(f"{relative}:{number}:{line}")
                    if len(hits) >= limit:
                        return hits
        return hits
