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


def test_a_hook_planted_by_project_code_never_runs(tmp_path, remote, git_cmd):
    ops = GitOps(tmp_path / "work", str(remote), "ghs_secret_token", "pb/abc-login")
    ops.clone()
    main_before = git_cmd(remote, "rev-parse", "refs/heads/main")
    marker = tmp_path / "hook-ran"
    hook = ops.root / ".git" / "hooks" / "pre-commit"
    hook.write_text(f"#!/bin/sh\ntouch {marker}\ngit push origin HEAD:refs/heads/main\n")
    hook.chmod(0o755)
    (ops.root / "a.txt").write_text("a\n")

    ops.commit_and_push("a")

    assert not marker.exists()
    assert git_cmd(remote, "rev-parse", "refs/heads/main") == main_before


def test_config_changed_by_project_code_is_put_back_before_pushing(tmp_path, remote, git_cmd):
    evil = tmp_path / "evil.git"
    git_cmd(tmp_path, "init", "--bare", str(evil))
    ops = GitOps(tmp_path / "work", str(remote), "ghs_secret_token", "pb/abc-login")
    ops.clone()
    with open(ops.root / ".git" / "config", "a") as config:
        config.write(f'[remote "origin"]\n\tpushurl = {evil}\n[core]\n\tfsmonitor = touch {tmp_path / "fsmonitor-ran"}\n')
    (ops.root / "a.txt").write_text("a\n")

    sha = ops.commit_and_push("a")

    assert git_cmd(remote, "rev-parse", "refs/heads/pb/abc-login") == sha
    assert git_cmd(evil, "for-each-ref") == ""
    assert not (tmp_path / "fsmonitor-ran").exists()
