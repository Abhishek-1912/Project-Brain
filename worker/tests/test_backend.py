import httpx
import pytest

from pb_worker.backend import BackendClient, BackendError, CapReached, RunEnded

CLAIM = {
    "runToken": "pb_run_secret",
    "githubToken": "ghs_secret",
    "githubTokenExpiresAt": "2999-01-01T00:00:00Z",
    "repo": {"owner": "acme", "name": "shop", "cloneUrl": "https://github.com/acme/shop.git"},
    "branch": "pb/abc-login",
    "contract": {"goal": "Add login", "acceptanceCriteria": ["Works"], "inputs": {}},
    "rolePrompt": "Write code.",
    "playbook": "",
    "rejectionComments": [],
    "caps": {"timeSeconds": 1200, "maxSteps": 40, "commandSeconds": 300},
    "tokenCap": 60000,
    "allowedTools": ["list_tasks"],
    "provider": "groq",
    "model": "cheap",
}


def client(handler):
    return BackendClient("http://backend.test", "run-1", transport=httpx.MockTransport(handler))


def test_claim_then_uses_the_run_token():
    seen = []

    def handler(request):
        seen.append(request)
        if request.url.path == "/api/v1/worker/claim":
            return httpx.Response(200, json=CLAIM)
        return httpx.Response(204)

    backend = client(handler)
    claim = backend.claim("pbw_ticket")
    backend.heartbeat()

    assert claim.branch == "pb/abc-login"
    assert claim.max_steps == 40
    assert seen[0].headers.get("authorization") is None
    assert seen[1].headers["authorization"] == "Bearer pb_run_secret"
    assert "pb_run_secret" not in repr(claim)
    assert "ghs_secret" not in repr(claim)


def test_unauthorized_means_the_run_ended():
    backend = client(lambda request: httpx.Response(401))

    with pytest.raises(RunEnded):
        backend.claim("pbw_ticket")


def test_a_token_cap_refusal_is_cap_reached():
    def handler(request):
        if request.url.path.endswith("/claim"):
            return httpx.Response(200, json=CLAIM)
        return httpx.Response(409, json={"code": "TOKEN_CAP"})

    backend = client(handler)
    backend.claim("t")

    with pytest.raises(CapReached):
        backend.model([{"role": "user", "content": "hi"}], [], 100)


def test_other_errors_are_backend_errors():
    def handler(request):
        if request.url.path.endswith("/claim"):
            return httpx.Response(200, json=CLAIM)
        return httpx.Response(502, json={"code": "RATE_LIMITED"})

    backend = client(handler)
    backend.claim("t")

    with pytest.raises(BackendError) as error:
        backend.model([{"role": "user", "content": "hi"}], [], 100)
    assert error.value.code == "RATE_LIMITED"


def test_a_claim_carries_the_qa_mode_and_base_commit():
    body = dict(CLAIM, mode="QA", baseSha="abc1234")
    claim = client(lambda request: httpx.Response(200, json=body)).claim("pbw_ticket")
    assert claim.mode == "QA"
    assert claim.base_sha == "abc1234"


def test_an_older_claim_is_a_develop_run():
    claim = client(lambda request: httpx.Response(200, json=CLAIM)).claim("pbw_ticket")
    assert claim.mode == "DEVELOP"
    assert claim.base_sha is None
