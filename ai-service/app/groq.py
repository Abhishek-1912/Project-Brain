import json
import os

import httpx
from pydantic import BaseModel

from .provider import ChatMessage, ChatResult, ProviderError, ProviderResult, ToolCall, ToolSpec

DEFAULT_MODEL = "openai/gpt-oss-120b"
BASE_URL = "https://api.groq.com/openai/v1"
TIMEOUT_SECONDS = 60.0
# gpt-oss counts its reasoning in this cap. Larger designs need room, so GROQ_MAX_OUTPUT_TOKENS can raise it.
DEFAULT_MAX_OUTPUT_TOKENS = 8192


class GroqProvider:
    name = "groq"

    def __init__(self, client: httpx.Client, model: str, max_output_tokens: int = DEFAULT_MAX_OUTPUT_TOKENS) -> None:
        self.client = client
        self.model = model
        self.max_output_tokens = max_output_tokens

    def generate_json(self, system: str, document: str, schema: type[BaseModel]) -> ProviderResult:
        body = {
            "model": self.model,
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": document},
            ],
            # Best-effort schema mode: strict mode would need every field required. Pydantic checks the result.
            "response_format": {
                "type": "json_schema",
                "json_schema": {
                    "name": schema.__name__,
                    "strict": False,
                    "schema": schema.model_json_schema(by_alias=True),
                },
            },
            # The same document should be read the same way each time.
            "temperature": 0,
            "reasoning_effort": "low",
            "include_reasoning": False,
            "max_completion_tokens": self.max_output_tokens,
        }
        choice, input_tokens, output_tokens = self._complete(body)
        try:
            if choice.get("finish_reason") != "stop":
                raise ValueError
            data = json.loads(choice["message"]["content"])
        except (ValueError, KeyError, TypeError, AttributeError):
            raise ProviderError("INVALID_OUTPUT", input_tokens, output_tokens) from None
        return ProviderResult(data=data, model=self.model, input_tokens=input_tokens, output_tokens=output_tokens)

    def chat(self, messages: list[ChatMessage], tools: list[ToolSpec], max_output_tokens: int) -> ChatResult:
        body = {
            "model": self.model,
            "messages": [_message(message) for message in messages],
            "reasoning_effort": "low",
            "include_reasoning": False,
            "max_completion_tokens": max_output_tokens,
        }
        if tools:
            body["tools"] = [
                {
                    "type": "function",
                    "function": {
                        "name": tool.name,
                        "description": tool.description,
                        "parameters": tool.input_schema,
                    },
                }
                for tool in tools
            ]
        choice, input_tokens, output_tokens = self._complete(body)
        try:
            reply = choice["message"]
            calls = [_tool_call(call) for call in reply.get("tool_calls") or []]
            content = reply.get("content") or ""
            if choice.get("finish_reason") not in ("stop", "tool_calls") or not (calls or content):
                raise ValueError
        except (ValueError, KeyError, TypeError, AttributeError):
            raise ProviderError("INVALID_OUTPUT", input_tokens, output_tokens) from None
        return ChatResult(
            message=ChatMessage(role="assistant", content=content, tool_calls=calls),
            model=self.model,
            input_tokens=input_tokens,
            output_tokens=output_tokens,
        )

    def _complete(self, body: dict) -> tuple[dict, int, int]:
        """Sends one completion and returns its first choice with the tokens it used."""
        # Errors are replaced, because provider messages can quote the request.
        try:
            response = self.client.post("/chat/completions", json=body)
        except httpx.TimeoutException:
            raise ProviderError("PROVIDER_TIMEOUT") from None
        except httpx.HTTPError:
            raise ProviderError("PROVIDER_ERROR") from None
        if response.status_code != 200:
            raise ProviderError(_error_code(response)) from None
        try:
            payload = response.json()
            usage = payload.get("usage") or {}
            input_tokens = int(usage.get("prompt_tokens") or 0)
            output_tokens = int(usage.get("completion_tokens") or 0)
            choice = payload["choices"][0]
        except (ValueError, KeyError, IndexError, TypeError, AttributeError):
            raise ProviderError("INVALID_OUTPUT") from None
        return choice, input_tokens, output_tokens


def _message(message: ChatMessage) -> dict:
    if message.role == "tool":
        return {"role": "tool", "tool_call_id": message.tool_call_id, "content": message.content}
    sent: dict = {"role": message.role, "content": message.content}
    if message.tool_calls:
        sent["tool_calls"] = [
            {
                "id": call.id,
                "type": "function",
                "function": {"name": call.name, "arguments": json.dumps(call.arguments)},
            }
            for call in message.tool_calls
        ]
    return sent


def _tool_call(call: dict) -> ToolCall:
    arguments = json.loads(call["function"]["arguments"] or "{}")
    if not isinstance(arguments, dict):
        raise ValueError
    return ToolCall(id=call["id"], name=call["function"]["name"], arguments=arguments)


def _error_code(response: httpx.Response) -> str:
    if response.status_code == 429:
        return "RATE_LIMITED"
    if response.status_code == 413:
        # Groq refuses a single request larger than the account's token limits; retrying cannot help.
        return "TEXT_TOO_LONG"
    if response.status_code in (498, 503):
        return "PROVIDER_BUSY"
    if response.status_code in (408, 504):
        return "PROVIDER_TIMEOUT"
    try:
        error = response.json().get("error") or {}
        # Groq reports output that failed its JSON schema check, or a malformed tool call, this way. Both deserve
        # the one retry.
        if response.status_code == 400 and error.get("code") in ("json_validate_failed", "tool_use_failed"):
            return "INVALID_OUTPUT"
    except (ValueError, AttributeError):
        pass
    return "PROVIDER_ERROR"


def get_groq_provider(model: str | None = None) -> GroqProvider:
    key = os.environ.get("GROQ_API_KEY")
    if not key:
        raise ProviderError("PROVIDER_ERROR")
    client = httpx.Client(
        base_url=BASE_URL,
        headers={"Authorization": f"Bearer {key}"},
        timeout=TIMEOUT_SECONDS,
    )
    try:
        max_output_tokens = int(os.environ.get("GROQ_MAX_OUTPUT_TOKENS") or DEFAULT_MAX_OUTPUT_TOKENS)
    except ValueError:
        raise ProviderError("PROVIDER_ERROR") from None
    return GroqProvider(client, model or os.environ.get("GROQ_MODEL") or DEFAULT_MODEL, max_output_tokens)
