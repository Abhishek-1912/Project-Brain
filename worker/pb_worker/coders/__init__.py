"""The coding slot. Phase 7 has one coder, our own agent. A later Claude Code coder plugs in here and reports through
the same steps, model calls and final report."""

from dataclasses import dataclass
from typing import Any, Protocol

from ..backend import Claim
from ..commands import Runner
from ..git_ops import GitOps
from ..workspace import Workspace


@dataclass
class CoderContext:
    claim: Claim
    workspace: Workspace
    git: GitOps
    backend: Any
    runner: Runner
    toolbox: Any = None


class Coder(Protocol):
    def run(self, ctx: CoderContext) -> dict: ...


def coder_named(name: str) -> Coder:
    if name == "project-brain":
        from .project_brain import ProjectBrainCoder

        return ProjectBrainCoder()
    raise ValueError(f"Unknown coder: {name}")
