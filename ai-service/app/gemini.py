import json
import os
import uuid

from google import genai
from google.genai import errors, types
from pydantic import BaseModel

from .provider import ChatMessage, ChatResult, ProviderError, ProviderResult, ToolCall, ToolSpec

DEFAULT_MODEL = "gemini-3.8-flash"
TIMEOUT_MILLISECONDS = 60_000
MAX_OUTPUT_TOKENS = 32_768
# Marks a tool call id made up here, for a reply that had none, so it is not sent back to Gemini.
INVENTED_ID = "local-call-"


class GeminiProvider:
    name = "gemini"

    def __init__(self, client, model: str) -> None:
        self.client = client
        self.model = model

    def generate_json(self, system: str, document: str, schema: type[BaseModel]) -> ProviderResult:
        config = types.GenerateContentConfig(
            system_instruction=system,
            response_mime_type="application/json",
            response_json_schema=schema.model_json_schema(by_alias=True),
            temperature=0,
            max_output_tokens=MAX_OUTPUT_TOKENS,
        )
        response, input_tokens, output_tokens = self._send(document, config)
        try:
            data = _parse(response)
        except ProviderError as error:
            raise ProviderError(error.code, input_tokens, output_tokens) from None
        return ProviderResult(
            data=data, model=self.model, input_tokens=input_tokens, output_tokens=output_tokens
        )

    def chat(self, messages: list[ChatMessage], tools: list[ToolSpec], max_output_tokens: int) -> ChatResult:
        system = "\n\n".join(message.content for message in messages if message.role == "system")
        declarations = [
            types.FunctionDeclaration(
                name=tool.name, description=tool.description, parameters_json_schema=tool.input_schema
            )
            for tool in tools
        ]
        config = types.GenerateContentConfig(
            system_instruction=system or None,
            tools=[types.Tool(function_declarations=declarations)] if declarations else None,
            temperature=0.2,
            max_output_tokens=max_output_tokens,
        )
        response, input_tokens, output_tokens = self._send(_contents(messages), config)
        try:
            candidate = response.candidates[0]
            if candidate.finish_reason != types.FinishReason.STOP:
                raise ValueError
            parts = candidate.content.parts or []
            calls = [
                ToolCall(
                    id=part.function_call.id or f"{INVENTED_ID}{uuid.uuid4().hex}",
                    name=part.function_call.name,
                    arguments=dict(part.function_call.args or {}),
                )
                for part in parts
                if part.function_call
            ]
            content = "".join(part.text for part in parts if part.text and not part.thought)
            if not (calls or content):
                raise ValueError
        except (IndexError, TypeError, ValueError, AttributeError):
            raise ProviderError("INVALID_OUTPUT", input_tokens, output_tokens) from None
        return ChatResult(
            message=ChatMessage(
                role="assistant", content=content, tool_calls=calls, provider_data=candidate.content
            ),
            model=self.model,
            input_tokens=input_tokens,
            output_tokens=output_tokens,
        )

    def _send(self, contents, config) -> tuple[object, int, int]:
        """Returns the response with the tokens it used, including thinking."""
        # Errors are replaced, because provider messages can quote the request.
        try:
            response = self.client.models.generate_content(
                model=self.model, contents=contents, config=config
            )
        except errors.APIError as error:
            raise ProviderError(_error_code(error.code)) from None
        except Exception as error:
            timed_out = isinstance(error, TimeoutError) or "timeout" in type(error).__name__.lower()
            raise ProviderError("PROVIDER_TIMEOUT" if timed_out else "PROVIDER_ERROR") from None

        input_tokens = _count(response, "prompt_token_count")
        output_tokens = _count(response, "candidates_token_count") + _count(
            response, "thoughts_token_count"
        )
        return response, input_tokens, output_tokens


def _error_code(status: int | None) -> str:
    if status == 429:
        return "RATE_LIMITED"
    if status == 503:
        return "PROVIDER_BUSY"
    return "PROVIDER_ERROR"


def _contents(messages: list[ChatMessage]) -> list[types.Content]:
    contents: list[types.Content] = []
    names: dict[str, str] = {}
    results: types.Content | None = None
    for message in messages:
        if message.role == "system":
            continue
        if message.role == "tool":
            identifier = message.tool_call_id or ""
            part = types.Part(
                function_response=types.FunctionResponse(
                    id=None if identifier.startswith(INVENTED_ID) else identifier,
                    name=names.get(identifier, ""),
                    response={"result": message.content},
                )
            )
            # The results of one turn go back together.
            if results is None:
                results = types.Content(role="user", parts=[])
                contents.append(results)
            results.parts.append(part)
            continue
        results = None
        names.update({call.id: call.name for call in message.tool_calls})
        if message.role == "user":
            contents.append(types.Content(role="user", parts=[types.Part(text=message.content)]))
        elif message.provider_data is not None:
            contents.append(message.provider_data)
        else:
            parts = [types.Part(text=message.content)] if message.content else []
            parts += [
                types.Part(
                    function_call=types.FunctionCall(id=call.id, name=call.name, args=call.arguments)
                )
                for call in message.tool_calls
            ]
            contents.append(types.Content(role="model", parts=parts))
    return contents


def _parse(response):
    try:
        if response.candidates[0].finish_reason != types.FinishReason.STOP:
            raise ValueError
        return json.loads(response.text)
    except (IndexError, TypeError, ValueError, AttributeError):
        raise ProviderError("INVALID_OUTPUT") from None


def _count(response, field: str) -> int:
    return getattr(response.usage_metadata, field, None) or 0


def get_gemini_provider(model: str | None = None) -> GeminiProvider:
    key = os.environ.get("GEMINI_API_KEY")
    if not key:
        raise ProviderError("PROVIDER_ERROR")
    client = genai.Client(api_key=key, http_options=types.HttpOptions(timeout=TIMEOUT_MILLISECONDS))
    return GeminiProvider(client, model or os.environ.get("GEMINI_MODEL") or DEFAULT_MODEL)


def export_provider_data(content) -> dict | None:
    """A Gemini turn as plain JSON, so a worker can hand it back on its next call. Thought signatures survive."""
    if content is None:
        return None
    return content.model_dump(mode="json", exclude_none=True)


def restore_provider_data(data: dict | None):
    if data is None:
        return None
    return types.Content.model_validate(data)
