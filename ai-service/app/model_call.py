"""One model call for a coding worker. Spring relays it, counts the tokens and enforces the caps."""

from typing import Any

from .gemini import export_provider_data, restore_provider_data
from .provider import AiProvider, ChatMessage, ProviderError, ToolCall, ToolSpec
from .schemas import ModelCallRequest, Usage

PROMPT_VERSION = "worker-relay-1"


def call_model(provider: AiProvider, request: ModelCallRequest) -> dict[str, Any]:
    messages = [_message(request.provider, message) for message in request.messages]
    tools = [ToolSpec(name=t.name, description=t.description, input_schema=t.parameters) for t in request.tools]
    try:
        result = provider.chat(messages, tools, request.max_output_tokens)
    except ProviderError as error:
        error.usage = Usage(
            provider=request.provider,
            model=request.model,
            prompt_version=PROMPT_VERSION,
            input_tokens=error.input_tokens,
            output_tokens=error.output_tokens,
        )
        raise
    usage = Usage(
        provider=request.provider,
        model=result.model,
        prompt_version=PROMPT_VERSION,
        input_tokens=result.input_tokens,
        output_tokens=result.output_tokens,
    )
    reply = result.message
    return {
        "message": {
            "role": "assistant",
            "content": reply.content,
            "toolCalls": [{"id": c.id, "name": c.name, "arguments": c.arguments} for c in reply.tool_calls],
            "providerData": _export(reply.provider_data),
        },
        "usage": usage.model_dump(by_alias=True),
    }


def _message(provider_name: str, message) -> ChatMessage:
    data = message.provider_data
    if data is not None and provider_name == "gemini":
        data = restore_provider_data(data)
    return ChatMessage(
        role=message.role,
        content=message.content,
        tool_calls=[ToolCall(id=c.id, name=c.name, arguments=c.arguments) for c in message.tool_calls],
        tool_call_id=message.tool_call_id,
        provider_data=data,
    )


def _export(data):
    if data is None:
        return None
    if hasattr(data, "model_dump"):
        return export_provider_data(data)
    return data if isinstance(data, dict) else None
