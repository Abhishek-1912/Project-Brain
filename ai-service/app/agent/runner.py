"""Runs one agent and streams a line for each step, then exactly one result line."""

import asyncio
import json
import logging
import os
import time
from collections.abc import AsyncIterator, Callable
from contextlib import suppress

from langsmith import tracing_context

from ..provider import ProviderError
from ..schemas import AgentRunRequest
from .graph import MAX_OUTPUT_TOKENS, Limits, Stop, build_graph
from .mcp_tools import McpToolbox, ToolboxError
from .prompts import AGENT_VERSION

log = logging.getLogger(__name__)


def toolbox_factory() -> Callable[..., McpToolbox]:
    """For the route, so tests can replace the tools."""
    return McpToolbox


async def stream_run(
    request: AgentRunRequest,
    factory,
    toolbox_factory,
    sleep=asyncio.sleep,
    clock=time.monotonic,
) -> AsyncIterator[str]:
    # Each entry is a line, and for a step the signal that it has been sent.
    queue: asyncio.Queue[tuple[dict, asyncio.Event | None]] = asyncio.Queue()

    async def publish(event: dict) -> None:
        sent = asyncio.Event()
        queue.put_nowait((event, sent))
        # The step is on its way before the next call spends anything.
        await sent.wait()

    limits = Limits(
        request.token_cap,
        request.step_cap,
        request.time_cap_seconds,
        publish=publish,
        publish_now=lambda event: queue.put_nowait((event, asyncio.Event())),
        clock=clock,
        sleep=sleep,
        max_output_tokens=_max_output_tokens(),
    )
    limits.usage = lambda: {
        "provider": request.provider,
        "model": limits.model or request.model,
        "promptVersion": AGENT_VERSION,
        "inputTokens": limits.input_tokens,
        "outputTokens": limits.output_tokens,
    }

    async def produce() -> None:
        outcome = await _execute(request, limits, factory, toolbox_factory)
        result = {"type": "result", **outcome, "steps": limits.steps, "usage": limits.usage()}
        queue.put_nowait((result, None))

    task = asyncio.create_task(produce())
    try:
        while True:
            event, sent = await queue.get()
            yield json.dumps(event, ensure_ascii=False) + "\n"
            if sent is None:
                break
            sent.set()
    finally:
        # Reached early only when the caller stops reading, which ends the run.
        if not task.done():
            task.cancel()
        with suppress(asyncio.CancelledError):
            await task


async def _execute(request: AgentRunRequest, limits: Limits, factory, toolbox_factory) -> dict:
    """The run's outcome. Never raises, except when cancelled, and never repeats prompts, results or the token."""
    toolbox = None
    try:
        provider = factory(request.provider, request.model)
        toolbox = toolbox_factory(on_wait=limits.tool_wait)
        # Prompts hold project text, so nothing may send them to a tracing service, whatever the environment says.
        with tracing_context(enabled=False):
            async with asyncio.timeout(request.time_cap_seconds):
                await toolbox.open(request.mcp_url, request.mcp_token.get_secret_value())
                state = await build_graph(provider, toolbox, limits).ainvoke({"request": request})
        return {"status": "SUBMITTED", "submission": state["submission"]}
    except Stop as stop:
        outcome = {"status": stop.status, "errorCode": stop.code, "reason": stop.reason}
        return {key: value for key, value in outcome.items() if value is not None}
    except (ProviderError, ToolboxError) as error:
        return {"status": "FAILED", "errorCode": error.code}
    except TimeoutError:
        return {
            "status": "LIMIT_REACHED",
            "errorCode": "TIME_CAP",
            "reason": "The time limit for this run was reached.",
        }
    except Exception as error:
        log.error("Agent run %s failed: %s", request.run_id, type(error).__name__)
        return {"status": "FAILED", "errorCode": "INTERNAL_ERROR"}
    finally:
        if toolbox is not None:
            try:
                await toolbox.close()
            except Exception as error:
                log.warning("Agent run %s could not close its tools: %s", request.run_id, type(error).__name__)


def _max_output_tokens() -> int:
    """AGENT_MAX_OUTPUT_TOKENS raises or lowers the room for one reply, for example to fit a free-tier limit."""
    try:
        return max(256, int(os.environ.get("AGENT_MAX_OUTPUT_TOKENS") or MAX_OUTPUT_TOKENS))
    except ValueError:
        return MAX_OUTPUT_TOKENS
