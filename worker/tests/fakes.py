"""A scripted Project Brain for coder tests: model replies come from a list, and every report is kept."""

import json

from pb_worker.backend import CapReached, Claim


def claim(**overrides):
    values = dict(
        run_token="pb_run", github_token="ghs_x", owner="acme", name="shop", clone_url="", branch="pb/abc-login",
        goal="Add a login page", acceptance_criteria=["A user can sign in"], inputs={}, role_prompt="You write code.",
        playbook="Small steps.", rejection_comments=[], time_seconds=1200, max_steps=40, command_seconds=60,
        token_cap=60000, allowed_tools=[], provider="groq", model="cheap",
    )
    values.update(overrides)
    return Claim(**values)


def text(content):
    return {"message": {"role": "assistant", "content": content, "toolCalls": [], "providerData": None},
            "usage": {"inputTokens": 10, "outputTokens": 5}}


def calls(*requested):
    return {"message": {"role": "assistant", "content": "", "providerData": None,
                        "toolCalls": [{"id": f"c{i}", "name": name, "arguments": args}
                                      for i, (name, args) in enumerate(requested)]},
            "usage": {"inputTokens": 10, "outputTokens": 5}}


def done(summary="Added the login page."):
    return text(json.dumps({"done": {"summary": summary}}))


def criteria(*met):
    return text(json.dumps({"criteria": [{"met": m, "reason": f"reason {i}"} for i, m in enumerate(met)]}))


class FakeBackend:
    def __init__(self, *replies):
        self.replies = list(replies)
        self.steps = []
        self.model_calls = []
        self.finished = None

    def step(self, report):
        if report["step"] > getattr(self, "step_cap", 10_000):
            raise CapReached("STEP_CAP")
        self.steps.append(report)

    def model(self, messages, tools, max_output_tokens):
        self.model_calls.append({"messages": json.loads(json.dumps(messages)), "tools": [t["name"] for t in tools]})
        reply = self.replies.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return reply

    def finish(self, report):
        self.finished = report

    def summaries(self):
        return [s["summary"] for s in self.steps]
