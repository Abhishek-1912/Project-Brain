"""The worker's entry point: claim the run, clone its branch, let the coder work, and report how it ended."""

import logging
import os
from pathlib import Path

from .backend import BackendClient, BackendError, RunEnded
from .coders import CoderContext, coder_named
from .commands import Runner, detect
from .git_ops import GitOps
from .workspace import Workspace

log = logging.getLogger("pb_worker")


def prepare(claim, root: Path) -> CoderContext:
    git = GitOps(root, claim.clone_url, claim.github_token, claim.branch)
    git.clone()
    toolbox = None
    if claim.allowed_tools:
        from .mcp_tools import SyncToolbox

        try:
            toolbox = SyncToolbox(os.environ["PB_BACKEND_URL"].rstrip("/") + "/mcp", claim.run_token,
                                  claim.allowed_tools)
        except Exception:  # noqa: BLE001 - the coder still works with files alone
            log.warning("Project tools are not available for this run.")
    return CoderContext(claim=claim, workspace=Workspace(root, test_only=claim.mode == "QA"), git=git, backend=None,
                        runner=Runner(root, detect(root), timeout_seconds=claim.command_seconds), toolbox=toolbox)


def run(backend_factory=BackendClient, coder=None, prepare=prepare, workdir="/work") -> None:
    run_id = os.environ["PB_RUN_ID"]
    backend = backend_factory(os.environ["PB_BACKEND_URL"], run_id)
    # The ticket works once; it leaves the environment before any project code can run.
    ticket = os.environ.pop("PB_TICKET", "")
    try:
        claim = backend.claim(ticket)
    except RunEnded:
        return
    except BackendError as error:
        # Without a claim there is no run to report on; Project Brain's watchdog ends it.
        log.error("Could not claim the run: %s", error.code)
        return
    backend.start_heartbeat()
    try:
        ctx = prepare(claim, Path(workdir) / "repo")
        if ctx is not None:
            ctx.backend = backend
        chosen = coder or coder_named(os.environ.get("PB_CODER", "project-brain"))
        report = chosen.run(ctx)
        backend.finish(report)
    except RunEnded:
        return
    except Exception as error:  # noqa: BLE001 - every other failure is reported, without its text
        log.error("The worker failed: %s", type(error).__name__)
        try:
            backend.finish({"outcome": "FAILED", "errorCode": "WORKER_ERROR", "reason": None, "headSha": "0000000",
                            "summary": "", "checks": [], "criteriaReport": []})
        except Exception:  # noqa: BLE001 - Project Brain's watchdog ends the run anyway
            pass
    finally:
        backend.stop_heartbeat()


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    run()
