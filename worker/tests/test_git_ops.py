from pb_worker.git_ops import GitOps


def test_clones_commits_and_pushes_only_the_run_branch(tmp_path, remote, git_cmd):
    ops = GitOps(tmp_path / "work", str(remote), "ghs_secret_token", "pb/abc-login")
    ops.clone()
    (ops.root / "src").mkdir()
    (ops.root / "src" / "Login.java").write_text("class Login {}\n")

    sha = ops.commit_and_push("backend: add login")

    assert sha == git_cmd(remote, "rev-parse", "refs/heads/pb/abc-login")
    assert git_cmd(remote, "rev-parse", "refs/heads/main") != sha
    assert git_cmd(remote, "log", "-1", "--format=%s", "pb/abc-login") == "backend: add login"
    assert ops.head() == sha


def test_nothing_to_commit_returns_none(tmp_path, remote):
    ops = GitOps(tmp_path / "work", str(remote), "ghs_secret_token", "pb/abc-login")
    ops.clone()

    assert ops.commit_and_push("nothing") is None


def test_the_token_is_never_written_into_git(tmp_path, remote):
    ops = GitOps(tmp_path / "work", str(remote), "ghs_secret_token", "pb/abc-login")
    ops.clone()
    (ops.root / "a.txt").write_text("a\n")
    ops.commit_and_push("a")

    config = (ops.root / ".git" / "config").read_text()
    assert "ghs_secret_token" not in config
    for path in (ops.root / ".git").rglob("*"):
        if path.is_file() and path.suffix not in (".pack", ".idx"):
            assert b"ghs_secret_token" not in path.read_bytes()


def test_github_urls_carry_no_secret():
    ops = GitOps("/tmp/x", "https://github.com/acme/shop.git", "ghs_secret_token", "pb/abc-login")

    assert "ghs_secret_token" not in ops.remote_url()
    assert ops.commit_url("acme", "shop", "abc123") == "https://github.com/acme/shop/commit/abc123"
