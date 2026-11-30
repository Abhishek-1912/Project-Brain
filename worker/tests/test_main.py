import os

from pb_worker import main
from pb_worker.backend import RunEnded

from fakes import claim


class Backend:
    def __init__(self):
        self.finished = None
        self.ticket_seen = None

    def claim(self, ticket):
        self.ticket_seen = ticket
        return claim(clone_url="https://github.com/acme/shop.git")

    def start_heartbeat(self):
        pass

    def stop_heartbeat(self):
        pass

    def finish(self, report):
        self.finished = report


class GoodCoder:
    def run(self, ctx):
        assert "PB_TICKET" not in os.environ
        return {"outcome": "SUCCEEDED", "headSha": "abc1234"}


class BrokenCoder:
    def run(self, ctx):
        raise RuntimeError("boom")


def environment(monkeypatch):
    monkeypatch.setenv("PB_RUN_ID", "run-1")
    monkeypatch.setenv("PB_TICKET", "pbw_ticket")
    monkeypatch.setenv("PB_BACKEND_URL", "http://backend.test")


def test_the_ticket_leaves_the_environment_after_the_claim(monkeypatch, tmp_path):
    environment(monkeypatch)
    backend = Backend()

    main.run(backend_factory=lambda url, run: backend, coder=GoodCoder(), prepare=lambda c, root: None, workdir=tmp_path)

    assert backend.ticket_seen == "pbw_ticket"
    assert "PB_TICKET" not in os.environ
    assert backend.finished["outcome"] == "SUCCEEDED"


def test_a_crash_is_reported_as_a_failure(monkeypatch, tmp_path):
    environment(monkeypatch)
    backend = Backend()

    main.run(backend_factory=lambda url, run: backend, coder=BrokenCoder(), prepare=lambda c, root: None, workdir=tmp_path)

    assert backend.finished["outcome"] == "FAILED"
    assert backend.finished["errorCode"] == "WORKER_ERROR"


def test_an_ended_run_finishes_quietly(monkeypatch, tmp_path):
    environment(monkeypatch)
    backend = Backend()

    class Ended:
        def run(self, ctx):
            raise RunEnded()

    main.run(backend_factory=lambda url, run: backend, coder=Ended(), prepare=lambda c, root: None, workdir=tmp_path)

    assert backend.finished is None


def test_an_unreachable_project_brain_stops_without_a_crash(monkeypatch, tmp_path):
    from pb_worker.backend import BackendError

    environment(monkeypatch)
    backend = Backend()

    def fail(ticket):
        raise BackendError("BACKEND_UNREACHABLE")

    backend.claim = fail

    main.run(backend_factory=lambda url, run: backend, coder=GoodCoder(), prepare=lambda c, root: None, workdir=tmp_path)

    assert backend.finished is None
