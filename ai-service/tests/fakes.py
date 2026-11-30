"""A scripted model, a fake toolbox and a fake MCP server, so agent tests never leave the machine."""

import copy
import json

import httpx2

from app.agent.mcp_tools import ToolCallError
from app.provider import ChatMessage, ChatResult, ToolCall, ToolSpec

ALL_TOOL_NAMES = [
    "list_projects",
    "search_knowledge",
    "get_architecture",
    "list_stories",
    "list_tasks",
    "list_job_roles",
    "list_notes",
    "create_task",
]


def text(content, input_tokens=100, output_tokens=50):
    return ChatResult(
        message=ChatMessage(role="assistant", content=content),
        model="fake-model",
        input_tokens=input_tokens,
        output_tokens=output_tokens,
    )


def calls(*requested, input_tokens=100, output_tokens=50):
    """Each requested call is a (name, arguments) pair."""
    return ChatResult(
        message=ChatMessage(
            role="assistant",
            content="",
            tool_calls=[
                ToolCall(id=f"call-{index}-{name}", name=name, arguments=arguments)
                for index, (name, arguments) in enumerate(requested)
            ],
        ),
        model="fake-model",
        input_tokens=input_tokens,
        output_tokens=output_tokens,
    )


def plan():
    return text("1. Read the contract\n2. Draft the work")


def work(**fields):
    body = {
        "summary": "Booking drafted",
        "plan": ["Add a booking route"],
        "files": [{"path": "src/Booking.java", "language": "java", "content": "class Booking {}"}],
    }
    return text(json.dumps({**body, **fields}))


def checked(*met):
    return text(json.dumps({"criteria": [{"met": value, "reason": f"Reason {i}"} for i, value in enumerate(met)]}))


class FakeProvider:
    name = "groq"
    model = "fake-model"

    def __init__(self, *outcomes, events=None):
        self.outcomes = list(outcomes)
        self.calls = []
        # Shared with the test, to see which events had already been sent when a model call began.
        self.events = events

    def chat(self, messages, tools, max_output_tokens):
        self.calls.append(
            {
                "messages": copy.copy(list(messages)),
                "tools": [tool.name for tool in tools],
                "max_output_tokens": max_output_tokens,
                "events_sent": len(self.events) if self.events is not None else None,
            }
        )
        outcome = self.outcomes.pop(0)
        if callable(outcome):
            outcome = outcome()
        if isinstance(outcome, Exception):
            raise outcome
        return outcome

    def prompt(self, call=0):
        return "\n".join(message.content for message in self.calls[call]["messages"])


class FakeToolbox:
    def __init__(self, results=None, listed=None, on_wait=None):
        self.results = results or {}
        self.listed = listed or ALL_TOOL_NAMES
        self.calls = []
        self.opened = None
        self.closed = False

    async def open(self, url, token):
        self.opened = (url, token)

    async def list_tools(self):
        return [ToolSpec(name=name, description=name, input_schema={"type": "object"}) for name in self.listed]

    async def call(self, name, arguments):
        self.calls.append((name, arguments))
        result = self.results.get(name, "{}")
        if isinstance(result, list):
            result = result.pop(0)
        if isinstance(result, Exception):
            raise result
        return result

    async def close(self):
        self.closed = True


def tool_failure(message):
    return ToolCallError(message)


class FakeMcpServer:
    """Enough of a stateless MCP server over HTTP for the real client to talk to."""

    def __init__(self, statuses=(), tool_result=None):
        # HTTP statuses to answer the next requests with, before behaving normally again.
        self.statuses = list(statuses)
        self.tool_result = tool_result or {"content": [{"type": "text", "text": "Two tasks"}], "isError": False}
        self.requests = []

    def transport(self):
        return httpx2.MockTransport(self.handle)

    def methods(self):
        return [json.loads(request.content)["method"] for request in self.requests if request.content]

    def handle(self, request):
        self.requests.append(request)
        if request.method != "POST":
            return httpx2.Response(405)
        message = json.loads(request.content)
        if "id" not in message:
            return httpx2.Response(202)
        if self.statuses:
            status = self.statuses.pop(0)
            if status is not None:
                return httpx2.Response(
                    status,
                    headers={"content-type": "application/problem+json", "retry-after": "60"},
                    content=b'{"title":"Refused"}',
                )
        method = message["method"]
        if method == "initialize":
            result = {
                "protocolVersion": message["params"]["protocolVersion"],
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "project-brain", "version": "0"},
            }
        elif method == "tools/list":
            result = {
                "tools": [
                    {
                        "name": "list_tasks",
                        "description": "List tasks",
                        "inputSchema": {"type": "object", "properties": {"projectId": {"type": "string"}}},
                    }
                ]
            }
        elif method == "tools/call":
            result = self.tool_result
        else:
            return httpx2.Response(
                200, json={"jsonrpc": "2.0", "id": message["id"], "error": {"code": -32601, "message": "No"}}
            )
        return httpx2.Response(200, json={"jsonrpc": "2.0", "id": message["id"], "result": result})
