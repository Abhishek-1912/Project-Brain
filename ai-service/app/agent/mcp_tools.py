"""Project Brain's MCP endpoint, reached with the run's own token. The agent has no other way to act."""

import asyncio
from collections.abc import Awaitable, Callable
from typing import Any

import httpx2
from mcp.client.client import Client
from mcp.client.streamable_http import streamable_http_client
from mcp.shared.exceptions import MCPError

from ..provider import ToolSpec

TIMEOUT_SECONDS = 30.0
# The server's rate limit is per rolling minute.
MAX_WAIT_SECONDS = 60


class ToolboxError(Exception):
    """The connection to the tools is unusable. Carries only a safe code."""

    def __init__(self, code: str) -> None:
        super().__init__(code)
        self.code = code


class ToolCallError(Exception):
    """One tool call was refused or failed. The message is safe to give back to the model."""


class McpToolbox:
    """Open and close it in the same task."""

    def __init__(
        self,
        on_wait: Callable[[], None] | None = None,
        transport: httpx2.AsyncBaseTransport | None = None,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        self._on_wait = on_wait
        self._transport = transport
        self._sleep = sleep
        self._http: httpx2.AsyncClient | None = None
        self._client: Client | None = None
        self._status: int | None = None
        self._retry_after = MAX_WAIT_SECONDS

    async def open(self, url: str, token: str) -> None:
        async def connect() -> None:
            http = httpx2.AsyncClient(
                headers={"Authorization": f"Bearer {token}"},
                timeout=TIMEOUT_SECONDS,
                transport=self._transport,
                event_hooks={"response": [self._note]},
            )
            # The handshake every server version understands, with nothing cached between calls.
            client = Client(streamable_http_client(url, http_client=http), mode="legacy", cache=None)
            try:
                await client.__aenter__()
            except BaseException:
                await http.aclose()
                raise
            self._http, self._client = http, client

        await self._connected(connect)

    async def list_tools(self) -> list[ToolSpec]:
        result = await self._connected(lambda: self._client.list_tools())
        return [
            ToolSpec(name=tool.name, description=tool.description or "", input_schema=tool.input_schema)
            for tool in result.tools
        ]

    async def call(self, name: str, arguments: dict[str, Any]) -> str:
        try:
            result = await self._limited(lambda: self._client.call_tool(name, arguments))
        except MCPError:
            raise ToolCallError("The tool call was refused.") from None
        text = "".join(block.text for block in result.content if block.type == "text")
        if result.is_error:
            raise ToolCallError(text)
        return text

    async def close(self) -> None:
        client, http = self._client, self._http
        self._client = self._http = None
        try:
            if client is not None:
                await client.__aexit__(None, None, None)
        finally:
            if http is not None:
                await http.aclose()

    async def _note(self, response: httpx2.Response) -> None:
        self._status = response.status_code
        if response.status_code == 429:
            try:
                seconds = int(response.headers.get("retry-after", MAX_WAIT_SECONDS))
            except ValueError:
                seconds = MAX_WAIT_SECONDS
            self._retry_after = max(0, min(seconds, MAX_WAIT_SECONDS))

    async def _connected(self, operation):
        """For steps where any refusal means the tools cannot be used at all."""
        try:
            return await self._limited(operation)
        except MCPError:
            raise ToolboxError("TOOL_ERROR") from None

    async def _limited(self, operation):
        """Waits out the rate limit once. Raises MCPError only when the server answered and refused the request."""
        for attempt in range(2):
            self._status = None
            try:
                return await operation()
            except Exception as error:
                if self._status == 429:
                    if attempt:
                        raise ToolboxError("RATE_LIMITED") from None
                    await self._sleep(self._retry_after)
                    if self._on_wait:
                        self._on_wait()
                    continue
                if isinstance(error, MCPError) and self._status is not None and self._status < 400:
                    raise
                # Errors are replaced, because they can quote the request or the token.
                raise ToolboxError("TOOL_ERROR") from None
