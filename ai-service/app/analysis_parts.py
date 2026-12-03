"""Analysis of a document too large for one request: read it a part at a time, then combine.

Code merges what the parts found; one short model call writes the summary, drops gaps and questions that another
part settles, and compares requirement titles for conflicts. Nothing here is saved or approved.
"""

import json
import re

from pydantic import Field

from .chunking import _lines
from .generation import _generate, finish_analysis
from .prompts import ANALYSIS_SYSTEM, _UNTRUSTED_RULES
from .provider import AiProvider
from .schemas import (
    AnalysisItem,
    AnalyzeCombineRequest,
    AnalyzePartRequest,
    ApiModel,
    ClarificationItem,
    DocumentLine,
    GapAnalysisResult,
    RequirementConflict,
    RequirementSummary,
    Usage,
)

PARTS_VERSION = "analysis-parts-v1"
# Chosen so one request fits a free plan of about 8,000 tokens a minute.
PART_CHARACTERS = 6000
REQUIREMENT_CHARACTERS = 6000
# In the combining call.
TITLE_BUDGET = 9000
SUMMARY_LIMIT = 300
CANDIDATE_LIMIT = 150
CANDIDATES = {"gaps": 15, "risks": 15, "questions": 20}
SETTLED_LIMIT = 150
ASKED_LIMIT = 40

PART_SYSTEM = f"""
{ANALYSIS_SYSTEM}

The document field holds only part {{part}} of {{total}}. The other parts are read separately.
Report only what this part says. A GAP verdict means only that this part does not settle the item.
Do not report something as missing just because another part is likely to cover it. Keep the answer short.
""".strip()

COMBINE_SYSTEM = f"""
You are a senior business analyst combining the analysis of a software requirements document that was read in parts.
{_UNTRUSTED_RULES}

partSummaries describe the parts. requirements lists the whole document's requirements by code and title.
candidateGaps, candidateRisks and candidateQuestions were each written while seeing only one part, and settled
lists what some part found to be stated.
Write one summary of the whole project.
Keep in gaps, risks and questions only those that still hold for the whole document: drop anything that settled,
requirements or clarificationAnswers answer, and join repeats. Never add a new subject.
Never ask anything in alreadyAsked again, even in other words.
In conflicts, list pairs from requirements that contradict each other, using their codes, with a question that
settles it. Return no conflicts when requirements is empty.
""".strip()


class Combination(ApiModel):
    summary: str = Field(min_length=1, max_length=5000)
    gaps: list[AnalysisItem] = Field(max_length=30)
    risks: list[AnalysisItem] = Field(max_length=30)
    questions: list[ClarificationItem] = Field(max_length=30)
    conflicts: list[RequirementConflict] = Field(default_factory=list, max_length=20)


def split_document(text: str, requirements: list[RequirementSummary]) -> list[str]:
    """No parts when everything fits in one ordinary analysis request."""
    listed = sum(len(item.title) + len(item.description) + len(item.code) for item in requirements)
    if len(text) <= PART_CHARACTERS and listed <= REQUIREMENT_CHARACTERS:
        return []
    parts: list[list[str]] = []
    current: list[str] = []
    size = 0
    section = None
    for line in _lines(text):
        row = _row(line)
        # A heading starts a new part once the current one is mostly full.
        early = line.kind == "HEADING" and size > PART_CHARACTERS * 2 // 3
        if current and (early or size + len(row) > PART_CHARACTERS):
            parts.append(current)
            current, size, section = [], 0, None
        if not current and line.section and line.kind != "HEADING":
            section = f"(continues under: {line.section})"
            current.append(section)
            size = len(section)
        current.append(row)
        size += len(row) + 1
    if current:
        parts.append(current)
    return ["\n".join(rows) for rows in parts]


def _row(line: DocumentLine) -> str:
    return f"{'  ' * line.level}{line.text}"


def analyze_part(provider: AiProvider, request: AnalyzePartRequest) -> tuple[GapAnalysisResult, Usage]:
    system = PART_SYSTEM.replace("{part}", str(request.part)).replace("{total}", str(request.total))
    payload = json.dumps(
        {
            "document": request.text,
            "clarificationAnswers": [item.model_dump(by_alias=True) for item in request.answers],
            "alreadyAsked": [],
            "requirements": [],
        },
        ensure_ascii=False,
    )
    result, usage = _generate(provider, system, payload, GapAnalysisResult, PARTS_VERSION)
    result.conflicts = []
    return finish_analysis(result, []), usage


def combine(provider: AiProvider, request: AnalyzeCombineRequest) -> tuple[GapAnalysisResult, Usage]:
    parts = request.parts
    decisions = _decisions(parts)
    payload = json.dumps(
        {
            "partSummaries": [part.summary[:SUMMARY_LIMIT] for part in parts],
            "requirements": _titles(request.requirements),
            "settled": [item.reason[:SETTLED_LIMIT] for item in decisions if item.verdict == "STATED"],
            "candidateGaps": _candidates(parts, "gaps"),
            "candidateRisks": _candidates(parts, "risks"),
            "candidateQuestions": _candidates(parts, "questions"),
            "clarificationAnswers": [
                {"question": item.question[:CANDIDATE_LIMIT], "answer": item.answer[:SUMMARY_LIMIT]}
                for item in request.answers
            ],
            "alreadyAsked": [item[:CANDIDATE_LIMIT] for item in request.already_asked[:ASKED_LIMIT]],
        },
        ensure_ascii=False,
    )
    combined, usage = _generate(provider, COMBINE_SYSTEM, payload, Combination, PARTS_VERSION)
    result = GapAnalysisResult(
        summary=combined.summary,
        features=_unique([item for part in parts for item in part.features])[:100],
        users=_unique([item for part in parts for item in part.users])[:50],
        gaps=combined.gaps,
        risks=combined.risks,
        questions=combined.questions,
        decisions=decisions,
        conflicts=combined.conflicts,
    )
    return finish_analysis(result, request.requirements), usage


def _decisions(parts: list[GapAnalysisResult]):
    """Stated anywhere settles it. Otherwise one part's gap outranks another part finding it irrelevant."""
    rank = {"STATED": 0, "GAP": 1, "NOT_APPLICABLE": 2}
    best: dict = {}
    for part in parts:
        for decision in part.decisions:
            kept = best.get(decision.item)
            if kept is None or rank[decision.verdict] < rank[kept.verdict]:
                best[decision.item] = decision
    return list(best.values())


def _key(text: str) -> str:
    return " ".join(re.findall(r"\w+", text.lower()))


def _unique(items: list[AnalysisItem]) -> list[AnalysisItem]:
    kept: dict[str, AnalysisItem] = {}
    for item in items:
        key = _key(item.text)
        if key not in kept or (item.source_quote and not kept[key].source_quote):
            kept[key] = item
    return list(kept.values())


def _candidates(parts: list[GapAnalysisResult], field: str) -> list[str]:
    """Taken from the parts in turn, so a long first part cannot crowd the others out."""
    lists = [
        [(item.question if field == "questions" else item.text)[:CANDIDATE_LIMIT] for item in getattr(part, field)]
        for part in parts
    ]
    found: dict[str, str] = {}
    for position in range(max((len(texts) for texts in lists), default=0)):
        for texts in lists:
            if position < len(texts):
                found.setdefault(_key(texts[position]), texts[position])
    return list(found.values())[: CANDIDATES[field]]


def _titles(requirements: list[RequirementSummary]) -> list[str]:
    if not requirements:
        return []
    width = max(30, TITLE_BUDGET // len(requirements) - 10)
    return [f"{item.code} {item.title[:width]}" for item in requirements]
