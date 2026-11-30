import subprocess
from pathlib import Path

import pytest


def git(cwd, *args):
    return subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()


@pytest.fixture
def remote(tmp_path):
    """A bare repository with main and a run branch pb/abc-login, standing in for GitHub."""
    bare = tmp_path / "remote.git"
    git(tmp_path, "init", "--bare", "-b", "main", str(bare))
    seed = tmp_path / "seed"
    git(tmp_path, "clone", str(bare), str(seed))
    git(seed, "config", "user.email", "seed@example.test")
    git(seed, "config", "user.name", "Seed")
    (seed / "README.md").write_text("hello\n")
    git(seed, "add", "-A")
    git(seed, "commit", "-m", "first")
    git(seed, "push", "origin", "HEAD:refs/heads/main")
    git(seed, "push", "origin", "HEAD:refs/heads/pb/abc-login")
    return bare


@pytest.fixture
def git_cmd():
    return git
