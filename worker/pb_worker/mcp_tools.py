"""Project Brain's MCP read tools, reached with the run's own token, for the synchronous coder. A small event loop
runs in its own thread so the async MCP client can be opened, used and closed in one task."""

import asyncio
import threading
from typing import Any

import httpx2
from mcp.client.client import Client
from mcp.client.streamable_http import streamable_http_client

TIMEOUT_SECONDS = 30.0


class SyncToolbox:
    def __init__(self, url: str, token: str, allowed: list[str]) -> None:
        self._allowed = set(allowed)
        self._loop = asyncio.new_event_loop()
        self._thread = threading.Thread(target=self._loop.run_forever, name="mcp", daemon=True)
        self._thread.start()
        self._http = None
        self._client = None
        self._specs: list[dict] = []
        self._await(self._open(url, token))

    def specs(self) -> list[dict]:
        return list(self._specs)

    def call(self, name: str, arguments: dict[str, Any]) -> str:
        if name not in self._allowed:
            raise PermissionError(name)
        return self._await(self._call(name, arguments))

    def close(self) -> None:
        try:
            self._await(self._close())
        finally:
            self._loop.call_soon_threadsafe(self._loop.stop)

    def _await(self, coroutine):
        return asyncio.run_coroutine_threadsafe(coroutine, self._loop).result(timeout=TIMEOUT_SECONDS * 3)

    async def _open(self, url: str, token: str) -> None:
        self._http = httpx2.AsyncClient(headers={"Authorization": f"Bearer {token}"}, timeout=TIMEOUT_SECONDS)
        self._client = Client(streamable_http_client(url, http_client=self._http), mode="legacy", cache=None)
        await self._client.__aenter__()
        listed = await self._client.list_tools()
        self._specs = [{"name": t.name, "description": t.description or "", "parameters": t.input_schema}
                       for t in listed.tools if t.name in self._allowed]

    async def _call(self, name: str, arguments: dict[str, Any]) -> str:
        result = await self._client.call_tool(name, arguments)
        text = "".join(block.text for block in result.content if block.type == "text")
        if result.is_error:
            raise RuntimeError("refused")
        return text

    async def _close(self) -> None:
        if self._client is not None:
            await self._client.__aexit__(None, None, None)
        if self._http is not None:
            await self._http.aclose()
