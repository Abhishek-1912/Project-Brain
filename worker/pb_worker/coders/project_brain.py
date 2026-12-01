"""Project Brain's own coding agent: plan, work with file and command tools in small committed steps, run the checks,
check each acceptance criterion, then report. Built as a small LangGraph graph with its state in memory only."""

import json
import re
import time
from typing import Any, TypedDict

from langgraph.graph import END, StateGraph

from .. import prompts
from ..backend import BackendError, CapReached
from ..commands import CommandRefused, CommandResult
from ..workspace import PathRefused, is_test_path
from . import CoderContext

MAX_OUTPUT_TOKENS = 4000
TIME_MARGIN_SECONDS = 60
COMMAND_NAMES = ("test", "lint", "build", "install")

FILE_TOOLS = [
    {"name": "list_files", "description": "List the repository's files.", "parameters": {"type": "object", "properties": {}}},
    {"name": "read_file", "description": "Read one file.",
     "parameters": {"type": "object", "properties": {"path": {"type": "string"}}, "required": ["path"]}},
    {"name": "search_code", "description": "Find lines containing this text.",
     "parameters": {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]}},
    {"name": "write_file", "description": "Create or replace one file with this text.",
     "parameters": {"type": "object", "properties": {"path": {"type": "string"}, "text": {"type": "string"}},
                    "required": ["path", "text"]}},
    {"name": "delete_file", "description": "Delete one file.",
     "parameters": {"type": "object", "properties": {"path": {"type": "string"}}, "required": ["path"]}},
    {"name": "run_command", "description": "Run one of the repository's own commands: test, lint, build or install.",
     "parameters": {"type": "object", "properties": {"command": {"type": "string", "enum": list(COMMAND_NAMES)}},
                    "required": ["command"]}},
]


class Stop(Exception):
    def __init__(self, outcome: str, code: str | None = None, reason: str | None = None) -> None:
        super().__init__(code or outcome)
        self.outcome, self.code, self.reason = outcome, code, reason


class State(TypedDict, total=False):
    messages: list[dict]
    summary: str
    checks: list[dict]
    criteria: list[dict]
    testCases: list[dict]


class Steps:
    """Numbers and reports each step as it happens. Past the cap, the run stops."""

    def __init__(self, ctx: CoderContext) -> None:
        self.ctx = ctx
        self.count = 0
        self.started = time.monotonic()

    def record(self, kind: str, summary: str, outcome: str = "OK", tool: str | None = None, link: str | None = None,
               tokens: tuple[int, int] = (0, 0), began: float | None = None) -> None:
        number = self.count + 1
        if number > self.ctx.claim.max_steps:
            raise Stop("LIMIT_REACHED", "STEP_CAP")
        try:
            self.ctx.backend.step({
                "step": number, "kind": kind, "toolName": tool, "summary": summary[:300], "link": link,
                "inputTokens": tokens[0], "outputTokens": tokens[1],
                "durationMs": int((time.monotonic() - (began or time.monotonic())) * 1000), "outcome": outcome,
            })
        except CapReached:
            raise Stop("LIMIT_REACHED", "STEP_CAP") from None
        self.count = number

    def check_time(self) -> None:
        if time.monotonic() - self.started > self.ctx.claim.time_seconds - TIME_MARGIN_SECONDS:
            raise Stop("LIMIT_REACHED", "TIME_CAP")


class ProjectBrainCoder:
    def run(self, ctx: CoderContext) -> dict:
        steps = Steps(ctx)
        tools = FILE_TOOLS + (ctx.toolbox.specs() if ctx.toolbox else [])
        graph = StateGraph(State)
        graph.add_node("plan", lambda state: self._plan(ctx, steps, state))
        graph.add_node("work", lambda state: self._work(ctx, steps, state, tools))
        graph.add_node("checks", lambda state: self._checks(ctx, steps, state))
        qa = ctx.claim.mode == "QA"
        graph.add_node("self_check", lambda state: (self._qa_cases if qa else self._self_check)(ctx, steps, state))
        graph.set_entry_point("plan")
        graph.add_edge("plan", "work")
        graph.add_edge("work", "checks")
        graph.add_edge("checks", "self_check")
        graph.add_edge("self_check", END)
        try:
            state = graph.compile().invoke({"messages": self._start(ctx, steps)})
        except Stop as stop:
            return self._report(ctx, stop.outcome, stop.code, stop.reason, {})
        return self._report(ctx, "SUCCEEDED", None, None, state)

    def _start(self, ctx: CoderContext, steps: Steps) -> list[dict]:
        claim = ctx.claim
        qa = prompts.QA if claim.mode == "QA" else None
        system = "\n\n".join(p for p in (prompts.FRAMEWORK, qa, claim.role_prompt, claim.playbook) if p)
        task = [f"Task goal: {claim.goal}", "Acceptance criteria:"] + [f"- {c}" for c in claim.acceptance_criteria]
        if claim.rejection_comments:
            task += ["Earlier reviews rejected this work with these comments:"] + [
                f"- {c}" for c in claim.rejection_comments]
        inputs = self._inputs(ctx, steps)
        if inputs:
            task += ["Linked project information:", *inputs]
        return [{"role": "system", "content": system}, {"role": "user", "content": "\n".join(task)}]

    def _inputs(self, ctx: CoderContext, steps: Steps) -> list[str]:
        if not ctx.toolbox:
            return []
        wanted = ctx.claim.inputs or {}
        lookups = []
        if wanted.get("storyIds"):
            lookups.append(("list_stories", {"projectId": None}))
        if wanted.get("architectureSections"):
            lookups.append(("get_architecture", {}))
        if wanted.get("noteIds"):
            lookups.append(("list_notes", {}))
        lookups += [("search_knowledge", {"query": q}) for q in wanted.get("searches") or []]
        found = []
        for name, arguments in lookups:
            if name in ctx.claim.allowed_tools:
                found.append(prompts.data(self._mcp(ctx, steps, name, {k: v for k, v in arguments.items() if v})))
        return found

    def _plan(self, ctx: CoderContext, steps: Steps, state: State) -> State:
        messages = state["messages"] + [{"role": "user", "content": prompts.PLAN}]
        reply = self._ask(ctx, steps, messages, [], "planned the work")
        return {"messages": messages + [reply, {"role": "user", "content": prompts.WORK}]}

    def _work(self, ctx: CoderContext, steps: Steps, state: State, tools: list[dict]) -> State:
        messages = list(state["messages"])
        while True:
            steps.check_time()
            reply = self._ask(ctx, steps, messages, tools, "decided the next step")
            messages.append(reply)
            if reply.get("toolCalls"):
                changed = False
                for call in reply["toolCalls"]:
                    result, wrote = self._use(ctx, steps, call)
                    changed = changed or wrote
                    messages.append({"role": "tool", "toolCallId": call["id"], "content": prompts.data(result)})
                if changed:
                    self._commit(ctx, steps, "agent: " + _short(reply.get("content") or "update files"))
                continue
            answer = _json(reply.get("content") or "")
            if isinstance(answer.get("needsInput"), str):
                raise Stop("NEEDS_INPUT", None, answer["needsInput"][:1000])
            if isinstance(answer.get("done"), dict):
                return {"messages": messages, "summary": str(answer["done"].get("summary", ""))[:2000]}
            messages.append({"role": "user", "content": prompts.REPAIR})

    def _checks(self, ctx: CoderContext, steps: Steps, state: State) -> State:
        self._commit(ctx, steps, "agent: final changes")
        checks = []
        for name in ("test", "lint"):
            argv = getattr(ctx.runner.commands, name)
            if not argv:
                continue
            began = time.monotonic()
            result = ctx.runner.run(argv)
            steps.record("CHECK", f"checked {name}: {_counts(result)}", "OK" if result.exit_code == 0 else "ERROR",
                         began=began)
            checks.append({"name": name, "command": " ".join(argv), "passed": result.passed, "total": result.total,
                           "failed": result.failed if result.failed is not None else (0 if result.exit_code == 0 else None),
                           "outputTail": result.output_tail})
        return {"checks": checks}

    def _self_check(self, ctx: CoderContext, steps: Steps, state: State) -> State:
        criteria = ctx.claim.acceptance_criteria
        report = [{"criterion": c, "met": False, "reason": "The agent did not report on this."} for c in criteria]
        checks = "\n".join(f"{c['name']}: {c['outputTail'][-1500:]}" for c in state.get("checks") or [])
        messages = state["messages"] + [{"role": "user", "content": (prompts.data(checks) + "\n" if checks else "")
                                         + prompts.self_check(criteria)}]
        answer = _json(self._ask(ctx, steps, messages, [], "checked the acceptance criteria").get("content") or "")
        for i, entry in enumerate(answer.get("criteria") or []):
            if i < len(report) and isinstance(entry, dict):
                report[i]["met"] = bool(entry.get("met"))
                report[i]["reason"] = str(entry.get("reason", ""))[:1000]
        return {"criteria": report}

    def _qa_cases(self, ctx: CoderContext, steps: Steps, state: State) -> State:
        messages = state["messages"] + [{"role": "user", "content": prompts.qa_cases(ctx.claim.acceptance_criteria)}]
        answer = _json(self._ask(ctx, steps, messages, [], "wrote manual test cases").get("content") or "")
        cases = []
        for entry in answer.get("testCases") or []:
            if isinstance(entry, dict) and str(entry.get("title", "")).strip() and len(cases) < 50:
                cases.append({"title": str(entry["title"]).strip()[:200],
                              "steps": str(entry.get("steps") or "")[:4000] or None,
                              "expectedResult": str(entry.get("expectedResult") or "")[:4000] or None})
        return {"testCases": cases}

    def _ask(self, ctx: CoderContext, steps: Steps, messages: list[dict], tools: list[dict], summary: str) -> dict:
        began = time.monotonic()
        try:
            answer = ctx.backend.model(messages, tools, MAX_OUTPUT_TOKENS)
        except CapReached as cap:
            raise Stop("LIMIT_REACHED", str(cap) if str(cap) in ("TOKEN_CAP", "BUDGET") else "TOKEN_CAP") from None
        except BackendError as error:
            raise Stop("FAILED", error.code if re.fullmatch(r"[A-Z_]{1,40}", error.code) else "PROVIDER_ERROR") from None
        usage = answer.get("usage") or {}
        steps.record("MODEL", summary, tokens=(usage.get("inputTokens", 0), usage.get("outputTokens", 0)), began=began)
        message = answer["message"]
        return {"role": "assistant", "content": message.get("content") or "", "toolCalls": message.get("toolCalls") or [],
                "providerData": message.get("providerData")}

    def _use(self, ctx: CoderContext, steps: Steps, call: dict) -> tuple[str, bool]:
        """Runs one tool call and records it. Returns the result for the model and whether files changed."""
        name, args, began = call.get("name"), call.get("arguments") or {}, time.monotonic()
        ws = ctx.workspace
        try:
            if name == "list_files":
                steps.record("TOOL", "listed files", tool=name, began=began)
                return "\n".join(ws.list_files()), False
            if name == "read_file":
                text = ws.read(str(args.get("path", "")))
                steps.record("TOOL", f"read {args.get('path')}", tool=name, began=began)
                return text, False
            if name == "search_code":
                hits = ws.search(str(args.get("text", "")))
                steps.record("TOOL", f"searched the code: {len(hits)} lines", tool=name, began=began)
                return "\n".join(hits), False
            if name == "write_file":
                ws.write(str(args.get("path", "")), str(args.get("text", "")))
                steps.record("FILE_WRITE", f"wrote {args.get('path')}", began=began)
                return "Written.", True
            if name == "delete_file":
                ws.delete(str(args.get("path", "")))
                steps.record("FILE_DELETE", f"deleted {args.get('path')}", began=began)
                return "Deleted.", True
            if name == "run_command":
                return self._command(ctx, steps, str(args.get("command", ""))), False
            if ctx.toolbox and name in ctx.claim.allowed_tools:
                return self._mcp(ctx, steps, name, args), False
        except PathRefused:
            steps.record("FILE_WRITE" if name in ("write_file", "delete_file") else "TOOL",
                         f"refused: {args.get('path')}", "DENIED", tool=None if name.endswith("_file") else name,
                         began=began)
            return "Refused: that path is outside what you may read or change.", False
        except (OSError, UnicodeError):
            steps.record("TOOL", f"could not use {name}", "ERROR", tool=name, began=began)
            return "That did not work.", False
        steps.record("TOOL", f"refused tool: {name}", "DENIED", tool=str(name)[:100], began=began)
        return "Refused: that tool is not available.", False

    def _command(self, ctx: CoderContext, steps: Steps, name: str) -> str:
        began = time.monotonic()
        argv = getattr(ctx.runner.commands, name, None) if name in COMMAND_NAMES else None
        if not argv:
            steps.record("COMMAND", f"refused command: {name[:60]}", "DENIED", began=began)
            return "Refused: that command is not available in this repository."
        try:
            result = ctx.runner.run(argv)
        except CommandRefused:
            steps.record("COMMAND", f"refused command: {name}", "DENIED", began=began)
            return "Refused."
        steps.record("COMMAND", f"ran {name}: {_counts(result)}", "OK" if result.exit_code == 0 else "ERROR",
                     began=began)
        return f"exit code {result.exit_code}\n{result.output_tail}"

    def _mcp(self, ctx: CoderContext, steps: Steps, name: str, args: dict) -> str:
        began = time.monotonic()
        try:
            result = ctx.toolbox.call(name, args)
            steps.record("TOOL", f"looked up {name}", tool=name, began=began)
            return result
        except Exception:  # noqa: BLE001 - a refused lookup is reported, the run goes on
            steps.record("TOOL", f"could not look up {name}", "ERROR", tool=name, began=began)
            return "The lookup failed."

    def _commit(self, ctx: CoderContext, steps: Steps, message: str) -> None:
        began = time.monotonic()
        # A QA run pushes test files only, whatever its commands changed on disk.
        sha = ctx.git.commit_and_push(message[:72], allow=is_test_path if ctx.claim.mode == "QA" else None)
        if sha:
            steps.record("COMMIT", f"committed {sha[:7]}", link=ctx.git.commit_url(ctx.claim.owner, ctx.claim.name, sha),
                         began=began)

    @staticmethod
    def _report(ctx: CoderContext, outcome: str, code: str | None, reason: str | None, state: dict) -> dict:
        try:
            # Commands run after the last push may commit; a QA run reports what it actually pushed.
            head = ctx.git.pushed_head() if ctx.claim.mode == "QA" else ctx.git.head()
        except Exception:  # noqa: BLE001 - a run that never cloned still reports
            head = "0000000"
        report = {"outcome": outcome, "errorCode": code, "reason": reason, "headSha": head,
                  "summary": state.get("summary") or "", "checks": state.get("checks") or [],
                  "criteriaReport": state.get("criteria") or []}
        if ctx.claim.mode == "QA":
            report["testCases"] = state.get("testCases") or []
        return report


def _counts(result: CommandResult) -> str:
    if result.timed_out:
        return "timed out"
    if result.passed is not None:
        return f"{result.passed} passed, {result.failed} failed"
    return f"exit {result.exit_code}"


def _short(text: str) -> str:
    line = text.strip().splitlines()[0] if text.strip() else "update files"
    return line[:60]


def _json(content: str) -> dict[str, Any]:
    match = re.search(r"\{.*\}", content, re.DOTALL)
    if not match:
        return {}
    try:
        value = json.loads(match.group(0))
    except ValueError:
        return {}
    return value if isinstance(value, dict) else {}
