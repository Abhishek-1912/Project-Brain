"""The worker's only connection to Project Brain: claim, steps, heartbeats, model calls and the final report."""

import threading
from dataclasses import dataclass, field

import httpx


class RunEnded(Exception):
    """Project Brain no longer accepts this run, so the worker stops."""


class CapReached(Exception):
    """A token cap, the budget or the step cap was reached."""


class BackendError(Exception):
    def __init__(self, code: str) -> None:
        super().__init__(code)
        self.code = code


@dataclass(frozen=True)
class Claim:
    run_token: str = field(repr=False)
    github_token: str = field(repr=False)
    owner: str
    name: str
    clone_url: str
    branch: str
    goal: str
    acceptance_criteria: list[str]
    inputs: dict
    role_prompt: str = field(repr=False)
    playbook: str = field(repr=False)
    rejection_comments: list[str]
    time_seconds: int
    max_steps: int
    command_seconds: int
    token_cap: int
    allowed_tools: list[str]
    provider: str
    model: str
    mode: str = "DEVELOP"
    base_sha: str | None = None


class BackendClient:
    def __init__(self, base_url: str, run_id: str, transport=None) -> None:
        self.run_id = run_id
        self._http = httpx.Client(base_url=base_url.rstrip("/"), timeout=30, transport=transport)
        self._token: str | None = None
        self._stop = threading.Event()

    def claim(self, ticket: str) -> Claim:
        body = self._post("/api/v1/worker/claim", {"runId": self.run_id, "ticket": ticket}, auth=False)
        caps, repo, contract = body["caps"], body["repo"], body["contract"]
        self._token = body["runToken"]
        return Claim(
            run_token=body["runToken"], github_token=body["githubToken"], owner=repo["owner"], name=repo["name"],
            clone_url=repo["cloneUrl"], branch=body["branch"], goal=contract["goal"],
            acceptance_criteria=list(contract["acceptanceCriteria"]), inputs=contract.get("inputs") or {},
            role_prompt=body["rolePrompt"], playbook=body.get("playbook") or "",
            rejection_comments=list(body.get("rejectionComments") or []), time_seconds=caps["timeSeconds"],
            max_steps=caps["maxSteps"], command_seconds=caps["commandSeconds"], token_cap=body["tokenCap"],
            allowed_tools=list(body["allowedTools"]), provider=body["provider"], model=body["model"],
            mode=body.get("mode") or "DEVELOP", base_sha=body.get("baseSha"),
        )

    def step(self, report: dict) -> None:
        self._post(f"/api/v1/worker/runs/{self.run_id}/steps", report)

    def heartbeat(self) -> None:
        self._post(f"/api/v1/worker/runs/{self.run_id}/heartbeat", None)

    def model(self, messages: list[dict], tools: list[dict], max_output_tokens: int) -> dict:
        return self._post(f"/api/v1/worker/runs/{self.run_id}/model",
                          {"messages": messages, "tools": tools, "maxOutputTokens": max_output_tokens}, timeout=150)

    def finish(self, report: dict) -> None:
        self._post(f"/api/v1/worker/runs/{self.run_id}/finish", report, timeout=120)

    def start_heartbeat(self, interval_seconds: int = 30) -> None:
        def beat():
            while not self._stop.wait(interval_seconds):
                try:
                    self.heartbeat()
                except RunEnded:
                    return
                except Exception:  # noqa: BLE001 - a missed beat is retried next interval
                    continue

        threading.Thread(target=beat, name="heartbeat", daemon=True).start()

    def stop_heartbeat(self) -> None:
        self._stop.set()

    def _post(self, path: str, body, auth: bool = True, timeout: float = 30):
        headers = {"Authorization": f"Bearer {self._token}"} if auth and self._token else {}
        try:
            response = self._http.post(path, json=body, headers=headers, timeout=timeout)
        except httpx.HTTPError:
            raise BackendError("BACKEND_UNREACHABLE") from None
        if response.status_code == 401:
            raise RunEnded()
        if response.status_code == 409:
            raise CapReached(_code(response) or "STEP_CAP")
        if response.status_code >= 400:
            raise BackendError(_code(response) or f"HTTP_{response.status_code}")
        return response.json() if response.content else None


def _code(response: httpx.Response) -> str | None:
    try:
        return response.json().get("code")
    except ValueError:
        return None
