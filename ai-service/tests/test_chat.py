"""Tool-calling model calls, used by agents. Provider HTTP is faked."""

import json
from types import SimpleNamespace

import httpx
import pytest
from google.genai import errors, types

from app.gemini import GeminiProvider
from app.groq import GroqProvider
from app.provider import ChatMessage, ProviderError, ToolCall, ToolSpec
from app.providers import get_provider_for

TOOL = ToolSpec(
    name="list_tasks",
    description="List a project's tasks",
    input_schema={"type": "object", "properties": {"projectId": {"type": "string"}}, "required": ["projectId"]},
)

HISTORY = [
    ChatMessage(role="system", content="System rules"),
    ChatMessage(role="user", content="Do the task"),
    ChatMessage(
        role="assistant",
        content="",
        tool_calls=[ToolCall(id="call-1", name="list_tasks", arguments={"projectId": "p1"})],
    ),
    ChatMessage(role="tool", content="Two tasks", tool_call_id="call-1"),
]


def groq_reply(content=None, tool_calls=None, finish="tool_calls", prompt_tokens=200, completion_tokens=40):
    message = {"role": "assistant", "content": content}
    if tool_calls is not None:
        message["tool_calls"] = tool_calls
    return {
        "choices": [{"index": 0, "finish_reason": finish, "message": message}],
        "usage": {"prompt_tokens": prompt_tokens, "completion_tokens": completion_tokens},
    }


def groq_call(arguments='{"projectId":"p1"}', name="list_tasks", identifier="call-9"):
    return {"id": identifier, "type": "function", "function": {"name": name, "arguments": arguments}}


def groq(handler):
    requests = []

    def record(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return handler(request)

    client = httpx.Client(base_url="https://groq.test/openai/v1", transport=httpx.MockTransport(record))
    return GroqProvider(client, "openai/gpt-oss-20b", max_output_tokens=8192), requests


def test_groq_sends_tools_and_history_in_openai_format():
    provider, requests = groq(lambda request: httpx.Response(200, json=groq_reply(tool_calls=[groq_call()])))

    provider.chat(HISTORY, [TOOL], 1000)

    body = json.loads(requests[0].content)
    assert body["model"] == "openai/gpt-oss-20b"
    assert body["max_completion_tokens"] == 1000
    assert body["tools"] == [
        {
            "type": "function",
            "function": {
                "name": "list_tasks",
                "description": "List a project's tasks",
                "parameters": TOOL.input_schema,
            },
        }
    ]
    assert body["messages"] == [
        {"role": "system", "content": "System rules"},
        {"role": "user", "content": "Do the task"},
        {
            "role": "assistant",
            "content": "",
            "tool_calls": [
                {
                    "id": "call-1",
                    "type": "function",
                    "function": {"name": "list_tasks", "arguments": '{"projectId": "p1"}'},
                }
            ],
        },
        {"role": "tool", "tool_call_id": "call-1", "content": "Two tasks"},
    ]


def test_groq_without_tools_sends_none():
    provider, requests = groq(lambda request: httpx.Response(200, json=groq_reply(content="Done", finish="stop")))

    result = provider.chat([ChatMessage(role="user", content="Hi")], [], 500)

    assert "tools" not in json.loads(requests[0].content)
    assert result.message.content == "Done"
    assert result.message.tool_calls == []


def test_groq_turns_tool_calls_into_tool_calls_and_counts_tokens():
    provider, _ = groq(lambda request: httpx.Response(200, json=groq_reply(tool_calls=[groq_call()])))

    result = provider.chat(HISTORY, [TOOL], 1000)

    assert result.message.role == "assistant"
    assert result.message.content == ""
    assert result.message.tool_calls == [ToolCall(id="call-9", name="list_tasks", arguments={"projectId": "p1"})]
    assert (result.model, result.input_tokens, result.output_tokens) == ("openai/gpt-oss-20b", 200, 40)


@pytest.mark.parametrize(
    "payload",
    [
        groq_reply(tool_calls=[groq_call(arguments="not json")]),
        groq_reply(tool_calls=[groq_call(arguments="[1]")]),
        groq_reply(content="cut", finish="length"),
        groq_reply(content=None, finish="stop"),
    ],
)
def test_groq_unusable_reply_is_invalid_and_keeps_tokens(payload):
    provider, _ = groq(lambda request: httpx.Response(200, json=payload))

    with pytest.raises(ProviderError) as caught:
        provider.chat(HISTORY, [TOOL], 1000)

    assert caught.value.code == "INVALID_OUTPUT"
    assert (caught.value.input_tokens, caught.value.output_tokens) == (200, 40)


@pytest.mark.parametrize(
    "status, body, code",
    [
        (429, {}, "RATE_LIMITED"),
        (413, {}, "TEXT_TOO_LONG"),
        (400, {"error": {"code": "tool_use_failed", "message": "secret text"}}, "INVALID_OUTPUT"),
        (500, {}, "PROVIDER_ERROR"),
    ],
)
def test_groq_errors_use_safe_codes(status, body, code):
    provider, _ = groq(lambda request: httpx.Response(status, json=body))

    with pytest.raises(ProviderError) as caught:
        provider.chat(HISTORY, [TOOL], 1000)

    assert caught.value.code == code
    assert "secret" not in str(caught.value)


def test_groq_timeout():
    def timeout(request):
        raise httpx.ReadTimeout("slow", request=request)

    provider, _ = groq(timeout)

    with pytest.raises(ProviderError) as caught:
        provider.chat(HISTORY, [TOOL], 1000)

    assert caught.value.code == "PROVIDER_TIMEOUT"


class FakeModels:
    def __init__(self, *outcomes):
        self.outcomes = list(outcomes)
        self.calls = []

    def generate_content(self, model, contents, config):
        self.calls.append({"model": model, "contents": list(contents), "config": config})
        outcome = self.outcomes.pop(0)
        if isinstance(outcome, Exception):
            raise outcome
        return outcome


def gemini_reply(*parts, finish=types.FinishReason.STOP):
    return SimpleNamespace(
        candidates=[SimpleNamespace(finish_reason=finish, content=types.Content(role="model", parts=list(parts)))],
        usage_metadata=SimpleNamespace(prompt_token_count=100, candidates_token_count=20, thoughts_token_count=7),
    )


def function_part(identifier=None):
    return types.Part(
        function_call=types.FunctionCall(id=identifier, name="list_tasks", args={"projectId": "p1"}),
        thought_signature=b"signature",
    )


def gemini(*outcomes):
    models = FakeModels(*outcomes)
    return GeminiProvider(SimpleNamespace(models=models), "gemini-test"), models


def test_gemini_sends_function_declarations_and_history():
    provider, models = gemini(gemini_reply(types.Part(text="Done")))

    provider.chat(HISTORY, [TOOL], 900)

    call = models.calls[0]
    config = call["config"]
    assert config.system_instruction == "System rules"
    assert config.max_output_tokens == 900
    declaration = config.tools[0].function_declarations[0]
    assert declaration.name == "list_tasks"
    assert declaration.parameters_json_schema == TOOL.input_schema
    user, model, answer = call["contents"]
    assert (user.role, user.parts[0].text) == ("user", "Do the task")
    assert model.role == "model"
    assert model.parts[0].function_call.name == "list_tasks"
    assert model.parts[0].function_call.args == {"projectId": "p1"}
    assert answer.role == "user"
    assert answer.parts[0].function_response.name == "list_tasks"
    assert answer.parts[0].function_response.id == "call-1"
    assert answer.parts[0].function_response.response == {"result": "Two tasks"}


def test_gemini_turns_function_calls_into_tool_calls_and_counts_tokens():
    thought = types.Part(text="private reasoning", thought=True)
    provider, _ = gemini(gemini_reply(thought, function_part("abc")))

    result = provider.chat(HISTORY[:2], [TOOL], 900)

    assert result.message.content == ""
    assert result.message.tool_calls == [ToolCall(id="abc", name="list_tasks", arguments={"projectId": "p1"})]
    assert (result.model, result.input_tokens, result.output_tokens) == ("gemini-test", 100, 27)


def test_gemini_replays_its_own_reply_and_leaves_out_invented_ids():
    """Gemini refuses a follow-up that drops the thought signature, so its own content is sent back unchanged."""
    provider, models = gemini(gemini_reply(function_part()), gemini_reply(types.Part(text="Done")))
    first = provider.chat(HISTORY[:2], [TOOL], 900)
    call = first.message.tool_calls[0]
    assert call.id

    second = provider.chat(
        [*HISTORY[:2], first.message, ChatMessage(role="tool", content="Two tasks", tool_call_id=call.id)],
        [TOOL],
        900,
    )

    _user, model, answer = models.calls[1]["contents"]
    assert model.parts[0].thought_signature == b"signature"
    assert answer.parts[0].function_response.id is None
    assert answer.parts[0].function_response.name == "list_tasks"
    assert second.message.content == "Done"


def test_gemini_groups_results_of_one_turn():
    calls = [ToolCall(id="a", name="list_tasks", arguments={}), ToolCall(id="b", name="list_notes", arguments={})]
    provider, models = gemini(gemini_reply(types.Part(text="Done")))

    provider.chat(
        [
            ChatMessage(role="user", content="Go"),
            ChatMessage(role="assistant", content="Looking", tool_calls=calls),
            ChatMessage(role="tool", content="1", tool_call_id="a"),
            ChatMessage(role="tool", content="2", tool_call_id="b"),
        ],
        [],
        900,
    )

    _user, model, answers = models.calls[0]["contents"]
    assert [part.text for part in model.parts if part.text] == ["Looking"]
    assert [part.function_response.name for part in answers.parts] == ["list_tasks", "list_notes"]
    assert not models.calls[0]["config"].tools


@pytest.mark.parametrize(
    "outcome",
    [
        gemini_reply(types.Part(text="cut"), finish=types.FinishReason.MAX_TOKENS),
        gemini_reply(finish=types.FinishReason.STOP),
    ],
)
def test_gemini_unusable_reply_is_invalid_and_keeps_tokens(outcome):
    provider, _ = gemini(outcome)

    with pytest.raises(ProviderError) as caught:
        provider.chat(HISTORY[:2], [TOOL], 900)

    assert caught.value.code == "INVALID_OUTPUT"
    assert (caught.value.input_tokens, caught.value.output_tokens) == (100, 27)


def test_gemini_rate_limit():
    provider, _ = gemini(errors.ClientError(429, {"error": {"message": "secret text"}}))

    with pytest.raises(ProviderError) as caught:
        provider.chat(HISTORY[:2], [TOOL], 900)

    assert caught.value.code == "RATE_LIMITED"


def test_provider_for_a_run_uses_the_requested_model(monkeypatch):
    monkeypatch.setenv("GROQ_API_KEY", "test-key")
    monkeypatch.setenv("GROQ_MODEL", "from-environment")

    provider = get_provider_for("groq", "openai/gpt-oss-20b")

    assert (provider.name, provider.model) == ("groq", "openai/gpt-oss-20b")


@pytest.mark.parametrize("name", ["groq", "gemini", "unknown", ""])
def test_unconfigured_provider_is_refused(monkeypatch, name):
    monkeypatch.delenv("GROQ_API_KEY", raising=False)
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)

    with pytest.raises(ProviderError) as caught:
        get_provider_for(name, "some-model")

    assert caught.value.code == "PROVIDER_ERROR"
