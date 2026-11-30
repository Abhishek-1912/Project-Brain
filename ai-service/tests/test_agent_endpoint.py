import json

import pytest

from app.agent.runner import toolbox_factory
from app.main import app
from app.providers import provider_factory

from fakes import FakeProvider, FakeToolbox, checked, plan, work

REQUEST = {
    "runId": "run-1",
    "projectId": "project-1",
    "provider": "groq",
    "model": "openai/gpt-oss-20b",
    "rolePrompt": "SECRET-ROLE-PROMPT",
    "playbook": "",
    "allowedTools": ["list_tasks"],
    "outputKind": "DRAFT_CODE",
    "contract": {"goal": "Let guests book", "acceptanceCriteria": ["Saved"], "inputs": {}},
    "rejectionComments": [],
    "tokenCap": 100000,
    "stepCap": 20,
    "timeCapSeconds": 600,
    "mcpUrl": "http://backend.test/mcp",
    "mcpToken": "pb_secret-run-token",
}


@pytest.fixture
def use_fakes():
    def install(*outcomes):
        provider = FakeProvider(*outcomes)
        app.dependency_overrides[provider_factory] = lambda: lambda name, model: provider
        app.dependency_overrides[toolbox_factory] = lambda: lambda on_wait: FakeToolbox()
        return provider

    yield install
    app.dependency_overrides.clear()


def test_streams_one_json_object_per_line(client, auth_headers, use_fakes):
    use_fakes(plan(), work(), checked(True))

    response = client.post("/v1/agent/run", json=REQUEST, headers=auth_headers)

    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/x-ndjson")
    events = [json.loads(line) for line in response.text.splitlines()]
    assert [event["type"] for event in events] == ["step", "step", "step", "result"]
    assert events[-1]["status"] == "SUBMITTED"
    assert "pb_secret-run-token" not in response.text
    assert "SECRET-ROLE-PROMPT" not in response.text


def test_needs_the_service_token(client, use_fakes):
    provider = use_fakes(plan())

    response = client.post("/v1/agent/run", json=REQUEST)

    assert response.status_code == 401
    assert provider.calls == []


@pytest.mark.parametrize(
    "change",
    [{"stepCap": 0}, {"timeCapSeconds": 0}, {"tokenCap": -1}, {"outputKind": "PULL_REQUEST"}, {"mcpToken": ""},
     {"extra": "pb_secret-run-token"}],
)
def test_invalid_request_is_refused_without_echoing_it(client, auth_headers, use_fakes, change):
    use_fakes(plan())

    response = client.post("/v1/agent/run", json={**REQUEST, **change}, headers=auth_headers)

    assert response.status_code == 422
    assert response.json() == {"code": "INVALID_REQUEST"}


def test_unconfigured_provider_ends_with_a_failed_result(client, auth_headers, monkeypatch):
    monkeypatch.delenv("GROQ_API_KEY", raising=False)

    response = client.post("/v1/agent/run", json=REQUEST, headers=auth_headers)

    events = [json.loads(line) for line in response.text.splitlines()]
    assert len(events) == 1
    assert (events[0]["status"], events[0]["errorCode"]) == ("FAILED", "PROVIDER_ERROR")
    assert events[0]["usage"]["inputTokens"] == 0
