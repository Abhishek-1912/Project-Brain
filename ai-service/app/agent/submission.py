"""What an agent hands in. Spring checks the same shapes and limits again."""

from typing import Annotated

from pydantic import Field, StringConstraints

from ..schemas import ApiModel

Line = Annotated[str, StringConstraints(min_length=1, max_length=2000)]
Criterion = Annotated[str, StringConstraints(min_length=1, max_length=1000)]


class Section(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    body: str = Field(min_length=1, max_length=20_000)


class DraftFile(ApiModel):
    path: str = Field(min_length=1, max_length=200)
    language: str = Field(default="", max_length=40)
    content: str = Field(max_length=50_000)


class TestCase(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    steps: list[Line] = Field(default_factory=list, max_length=30)
    expected: str = Field(min_length=1, max_length=2000)


class TaskIdea(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    description: str = Field(default="", max_length=5000)
    acceptance_criteria: list[Criterion] = Field(default_factory=list, max_length=20)
    job_role: str = Field(default="", max_length=60)


class CriterionReport(ApiModel):
    criterion: Criterion
    met: bool
    reason: str = Field(default="", max_length=1000)


class Submission(ApiModel):
    summary: str = Field(min_length=1, max_length=2000)
    plan: list[Line] = Field(default_factory=list, max_length=30)
    sections: list[Section] = Field(default_factory=list, max_length=30)
    files: list[DraftFile] = Field(default_factory=list, max_length=30)
    test_cases: list[TestCase] = Field(default_factory=list, max_length=100)
    tasks: list[TaskIdea] = Field(default_factory=list, max_length=30)
    criteria: list[CriterionReport] = Field(default_factory=list, max_length=20)


REQUIRED_BY_KIND: dict[str, tuple[str, ...]] = {
    "PLAN": ("plan",),
    "DRAFT_CODE": ("plan", "files"),
    "TEST_CASES": ("test_cases",),
    "DESIGN_NOTES": ("sections",),
    "RELEASE_STEPS": ("plan",),
    "TASK_BREAKDOWN": ("tasks",),
    "DOCUMENT": ("sections",),
}


def validate_for_kind(kind: str, submission: Submission) -> None:
    missing = [name for name in REQUIRED_BY_KIND[kind] if not getattr(submission, name)]
    if missing:
        raise ValueError("these fields must not be empty: " + ", ".join(missing))
