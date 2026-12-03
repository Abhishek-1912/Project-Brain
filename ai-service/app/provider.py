from dataclasses import dataclass, field
from typing import Any, Literal, Protocol

from pydantic import BaseModel

from .schemas import Usage

ERROR_STATUS = {
    "RATE_LIMITED": 429,
    "PROVIDER_TIMEOUT": 504,
    "PROVIDER_ERROR": 502,
    "PROVIDER_BUSY": 503,
    "INVALID_OUTPUT": 502,
    "TEXT_TOO_LONG": 422,
}


class ProviderError(Exception):
    """Carries only a safe code, never provider text that could quote a document."""

    def __init__(self, code: str, input_tokens: int = 0, output_tokens: int = 0) -> None:
        super().__init__(code)
        self.code = code
        self.status = ERROR_STATUS[code]
        self.input_tokens = input_tokens
        self.output_tokens = output_tokens
        self.usage: Usage | None = None


@dataclass(frozen=True)
class ProviderResult:
    data: Any
    model: str
    input_tokens: int
    output_tokens: int


@dataclass(frozen=True)
class ToolCall:
    id: str
    name: str
    arguments: dict[str, Any]


@dataclass(frozen=True)
class ToolSpec:
    name: str
    description: str
    input_schema: dict[str, Any]


@dataclass(frozen=True)
class ChatMessage:
    role: Literal["system", "user", "assistant", "tool"]
    content: str
    tool_calls: list[ToolCall] = field(default_factory=list)
    tool_call_id: str | None = None
    # The provider's own form of a reply, sent back unchanged on the next turn. Only that provider reads it.
    provider_data: Any = field(default=None, repr=False, compare=False)


@dataclass(frozen=True)
class ChatResult:
    message: ChatMessage
    model: str
    input_tokens: int
    output_tokens: int


class AiProvider(Protocol):
    name: str

    def generate_json(self, system: str, document: str, schema: type[BaseModel]) -> ProviderResult: ...

    def chat(self, messages: list[ChatMessage], tools: list[ToolSpec], max_output_tokens: int) -> ChatResult: ...
