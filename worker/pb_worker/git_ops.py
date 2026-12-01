"""Clone the run's branch and push small commits to it, and only to it. The token never touches git's files."""

import os
import shutil
import stat
import subprocess
import tempfile
from pathlib import Path

AUTHOR = ("Project Brain Agent", "agent@projectbrain.invalid")


class GitError(Exception):
    pass


class GitOps:
    def __init__(self, root, clone_url: str, token: str, branch: str) -> None:
        self.root = Path(root)
        self.clone_url = clone_url
        self._token = token
        self.branch = branch
        self._askpass = None
        self._config: bytes | None = None
        self._pushed: str | None = None

    def __repr__(self) -> str:
        return f"GitOps(branch={self.branch!r})"

    def remote_url(self) -> str:
        """GitHub URLs name the token's user but never carry the token, which git gets from an askpass helper."""
        if self.clone_url.startswith("https://github.com/"):
            return self.clone_url.replace("https://", "https://x-access-token@", 1)
        return self.clone_url

    def clone(self) -> None:
        self._git(None, "clone", "--depth", "50", "--single-branch", "--branch", self.branch, self.remote_url(),
                  str(self.root))
        self._git(self.root, "config", "user.name", AUTHOR[0])
        self._git(self.root, "config", "user.email", AUTHOR[1])
        # Project code runs in this folder and can change .git, so this copy is put back before every git call.
        # Read before the saved settings exist, so this call leaves the fresh .git folder alone.
        self._pushed = self.head()
        self._config = (self.root / ".git" / "config").read_bytes()

    def head(self) -> str:
        return self._git(self.root, "rev-parse", "HEAD")

    def pushed_head(self) -> str:
        """The last commit known to be on the run branch."""
        return self._pushed or self.head()

    def commit_and_push(self, message: str, allow=None) -> str | None:
        """Commits every change, or with allow only the paths it accepts, and pushes to the run branch. None when
        nothing changed."""
        if allow is None:
            self._git(self.root, "add", "-A")
        else:
            self._stage_only(allow)
        if not self._git(self.root, "diff", "--cached", "--name-only"):
            return None
        self._git(self.root, "commit", "-q", "-m", message)
        # The address is given here, so no setting in the repository can send the push anywhere else.
        self._git(self.root, "push", "-q", self.remote_url(), f"HEAD:refs/heads/{self.branch}")
        self._pushed = self.head()
        return self._pushed

    def _stage_only(self, allow) -> None:
        # Project code may have staged or committed on its own, so start again from what was last pushed. The files
        # stay as they are; only the allowed ones can leave.
        self._git(self.root, "reset", "-q", "--mixed", self.pushed_head())
        changed = self._git(self.root, "diff", "--name-only", "--no-renames", "-z")
        new = self._git(self.root, "ls-files", "--others", "--exclude-standard", "-z")
        wanted = [path for path in f"{changed}\0{new}".split("\0") if path and allow(path)]
        if wanted:
            self._git(self.root, "--literal-pathspecs", "add", "-A", "--", *wanted)

    @staticmethod
    def commit_url(owner: str, name: str, sha: str) -> str:
        return f"https://github.com/{owner}/{name}/commit/{sha}"

    def _git(self, cwd, *args: str) -> str:
        self._reset_git_folder()
        env = {**os.environ, "GIT_TERMINAL_PROMPT": "0", "GIT_ASKPASS": self._askpass_script(),
               "PB_GIT_TOKEN": self._token, "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1"}
        # No hook or file-system monitor may run while git holds the token.
        safe = ["-c", "core.hooksPath=" + os.devnull, "-c", "core.fsmonitor=false"]
        done = subprocess.run(["git", *safe, *args], cwd=cwd, env=env, capture_output=True, text=True, timeout=300)
        if done.returncode != 0:
            # git's message can include the URL but never the token, which is only in this process's environment.
            raise GitError(f"git {next(a for a in args if not a.startswith('-'))} failed")
        return done.stdout.strip()

    def _reset_git_folder(self) -> None:
        """Puts back the settings saved at clone time and removes any hooks project code planted."""
        if self._config is None:
            return
        git_dir = self.root / ".git"
        (git_dir / "config").write_bytes(self._config)
        hooks = git_dir / "hooks"
        if hooks.is_symlink() or hooks.is_file():
            hooks.unlink()
        elif hooks.exists():
            shutil.rmtree(hooks)

    def _askpass_script(self) -> str:
        if self._askpass is None:
            folder = tempfile.mkdtemp(prefix="pb-askpass-")
            path = Path(folder, "askpass.sh")
            path.write_text('#!/bin/sh\nprintf "%s" "$PB_GIT_TOKEN"\n')
            path.chmod(stat.S_IRWXU)
            self._askpass = str(path)
        return self._askpass
