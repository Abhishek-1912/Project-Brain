"""One model call for a coding worker, relayed by Spring. The service holds the keys; the worker never does."""

import pytest
from google.genai import types

from app.gemini import export_provider_data, restore_provider_data
from app.main import app
from app.provider import ChatMessage, ChatResult, ProviderError, ToolCall
from app.providers import provider_factory

from fakes import FakeProvider, calls, text

REQUEST = {
    "provider": "groq",
    "model": "openai/gpt-oss-20b",
    "messages": [
        {"role": "system", "content": "You write code."},
        {"role": "user", "content": "Add a login route."},
        {
            "role": "assistant",
            "content": "",
            "toolCalls": [{"id": "call-1", "name": "read_file", "arguments": {"path": "src/a.ts"}}],
        },
        {"role": "tool", "content": "file text", "toolCallId": "call-1"},
    ],
    "tools": [{"name": "read_file", "description": "Read a file", "parameters": {"type": "object"}}],
    "maxOutputTokens": 4000,
}


@pytest.fixture
def use_model():
    def install(*outcomes):
        provider = FakeProvider(*outcomes)
        app.dependency_overrides[provider_factory] = lambda: lambda name, model: provider
        return provider

    yield install
    app.dependency_overrides.clear()


def test_a_text_reply_comes_back_with_its_usage(client, auth_headers, use_model):
    provider = use_model(text("Done.", input_tokens=120, output_tokens=30))

    response = client.post("/v1/model/call", json=REQUEST, headers=auth_headers)

    assert response.status_code == 200
    body = response.json()
    assert body["message"] == {"role": "assistant", "content": "Done.", "toolCalls": [], "providerData": None}
    assert body["usage"]["inputTokens"] == 120
    assert body["usage"]["outputTokens"] == 30
    assert body["usage"]["provider"] == "groq"
    assert body["usage"]["model"] == "fake-model"
    sent = provider.calls[0]
    assert [m.role for m in sent["messages"]] == ["system", "user", "assistant", "tool"]
    assert sent["messages"][2].tool_calls == [ToolCall(id="call-1", name="read_file", arguments={"path": "src/a.ts"})]
    assert sent["messages"][3].tool_call_id == "call-1"
    assert sent["tools"] == ["read_file"]
    assert sent["max_output_tokens"] == 4000


def test_tool_calls_come_back(client, auth_headers, use_model):
    use_model(calls(("write_file", {"path": "src/b.ts", "text": "x"})))

    response = client.post("/v1/model/call", json=REQUEST, headers=auth_headers)

    assert response.json()["message"]["toolCalls"] == [
        {"id": "call-0-write_file", "name": "write_file", "arguments": {"path": "src/b.ts", "text": "x"}}
    ]


def test_a_provider_error_is_a_safe_code_with_its_usage(client, auth_headers, use_model):
    use_model(ProviderError("RATE_LIMITED", 10, 0))

    response = client.post("/v1/model/call", json=REQUEST, headers=auth_headers)

    assert response.status_code == 429
    assert response.json()["code"] == "RATE_LIMITED"
    assert response.json()["usage"]["inputTokens"] == 10


def test_needs_the_service_token(client, use_model):
    use_model(text("Done."))

    assert client.post("/v1/model/call", json=REQUEST).status_code == 401


def test_an_unknown_role_is_refused(client, auth_headers, use_model):
    use_model(text("Done."))
    bad = {**REQUEST, "messages": [{"role": "admin", "content": "x"}]}

    assert client.post("/v1/model/call", json=bad, headers=auth_headers).status_code == 422


def test_provider_data_is_passed_back_on_the_next_call(client, auth_headers, use_model):
    reply = ChatResult(
        message=ChatMessage(role="assistant", content="Hi", provider_data={"opaque": "gemini-turn"}),
        model="fake-model",
        input_tokens=1,
        output_tokens=1,
    )
    provider = use_model(reply, text("Again."))

    first = client.post("/v1/model/call", json=REQUEST, headers=auth_headers).json()
    assert first["message"]["providerData"] == {"opaque": "gemini-turn"}

    again = {**REQUEST, "messages": REQUEST["messages"] + [first["message"], {"role": "user", "content": "More"}]}
    client.post("/v1/model/call", json=again, headers=auth_headers)
    assert provider.calls[1]["messages"][4].provider_data == {"opaque": "gemini-turn"}


def test_gemini_turns_survive_a_round_trip_as_json():
    content = types.Content(
        role="model",
        parts=[types.Part(function_call=types.FunctionCall(id="c1", name="read_file", args={"path": "a"}),
                          thought_signature=b"\x01\x02signature")],
    )

    restored = restore_provider_data(export_provider_data(content))

    assert restored == content
