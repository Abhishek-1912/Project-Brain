import re
from typing import Annotated, Any, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, SecretStr, StringConstraints, model_validator
from pydantic.alias_generators import to_camel

from .checklist import BY_ID
from .config import MAX_TEXT_CHARACTERS


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="forbid")


class AnalysisItem(ApiModel):
    text: str = Field(min_length=1, max_length=2000)
    source_quote: str | None = Field(default=None, max_length=1000)


class ClarificationItem(ApiModel):
    question: str = Field(min_length=1, max_length=1000)
    reason: str = Field(min_length=1, max_length=1000)


class AnalysisResult(ApiModel):
    summary: str = Field(min_length=1, max_length=5000)
    features: list[AnalysisItem] = Field(max_length=100)
    users: list[AnalysisItem] = Field(max_length=50)
    gaps: list[AnalysisItem] = Field(max_length=50)
    risks: list[AnalysisItem] = Field(max_length=50)
    questions: list[ClarificationItem] = Field(max_length=30)


class DecisionVerdict(ApiModel):
    item: str = Field(min_length=1, max_length=40)
    verdict: Literal["STATED", "GAP", "NOT_APPLICABLE"]
    reason: str = Field(min_length=1, max_length=1000)
    source_quote: str | None = Field(default=None, max_length=1000)
    question: str | None = Field(default=None, max_length=1000)
    # Likely answers a person can pick from.
    choices: list[Annotated[str, Field(max_length=200)]] = Field(default_factory=list, max_length=5)
    # Filled in from the checklist after the model answers.
    category: str | None = Field(default=None, max_length=60)
    essential: bool = False

    @model_validator(mode="after")
    def has_evidence(self):
        if self.verdict == "GAP" and not (self.question or "").strip():
            raise ValueError("a gap needs a question")
        if self.verdict == "STATED" and not (self.source_quote or "").strip():
            raise ValueError("a stated decision needs a quote")
        return self


class RequirementConflict(ApiModel):
    first: str = Field(min_length=1, max_length=20)
    second: str = Field(min_length=1, max_length=20)
    question: str = Field(min_length=1, max_length=1000)
    reason: str = Field(min_length=1, max_length=1000)


class GapAnalysisResult(AnalysisResult):
    decisions: list[DecisionVerdict] = Field(max_length=40)
    conflicts: list[RequirementConflict] = Field(default_factory=list, max_length=20)

    @model_validator(mode="after")
    def covers_the_checklist(self):
        given = [decision.item for decision in self.decisions]
        if len(given) != len(set(given)) or set(given) != set(BY_ID):
            raise ValueError("every checklist item needs exactly one verdict")
        return self


class StoryDraft(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    as_a: str = Field(min_length=1, max_length=300)
    i_want: str = Field(min_length=1, max_length=1000)
    so_that: str = Field(min_length=1, max_length=1000)
    acceptance_criteria: list[str] = Field(min_length=1, max_length=20)
    priority: Literal["LOW", "MEDIUM", "HIGH", "URGENT"]
    job_role: str | None = Field(default=None, max_length=60)
    source_quotes: list[str] = Field(default_factory=list, max_length=10)


class RequirementDetail(ApiModel):
    code: str = Field(min_length=1, max_length=20)
    title: str = Field(min_length=1, max_length=200)
    description: str = Field(min_length=1, max_length=2000)
    priority: Literal["LOW", "MEDIUM", "HIGH", "URGENT"]


class ModuleStory(StoryDraft):
    feature: str = Field(min_length=1, max_length=120)
    requirement_ids: list[str] = Field(min_length=1, max_length=30)
    # Titles of stories that must be finished before this one.
    depends_on: list[Annotated[str, Field(max_length=200)]] = Field(default_factory=list, max_length=10)


class ModuleStoriesResult(ApiModel):
    epic: str = Field(min_length=1, max_length=120)
    stories: list[ModuleStory] = Field(max_length=60)


class DocumentLine(ApiModel):
    number: int = Field(ge=1)
    text: str = Field(min_length=1, max_length=1000)
    section: str = Field(default="", max_length=300)
    claimable: bool = False
    level: int = Field(default=0, ge=0, le=8)
    kind: Literal["HEADING", "LEAD_IN", "DIVIDER", "TEXT"] = "TEXT"


class DocumentChunk(ApiModel):
    index: int = Field(ge=0)
    lines: list[DocumentLine]


class ChunkRequest(ApiModel):
    text: str = Field(min_length=1, max_length=MAX_TEXT_CHARACTERS)


class ExtractRequirementsRequest(ApiModel):
    lines: list[DocumentLine] = Field(min_length=1, max_length=3000)


class ExtractedRequirement(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    description: str = Field(min_length=1, max_length=2000)
    category: Literal[
        "FUNCTIONAL", "NON_FUNCTIONAL", "FRONTEND", "BACKEND", "DATABASE", "AUTH", "API", "INTEGRATION", "MEDIA",
        "DEPLOYMENT", "TESTING", "CONSTRAINT"
    ]
    module: str = Field(min_length=1, max_length=80)
    priority: Literal["LOW", "MEDIUM", "HIGH", "URGENT"]
    line_refs: list[int] = Field(max_length=100)
    quote: str = Field(max_length=1000)
    ambiguous: bool
    question: str | None = Field(default=None, max_length=1000)


class RequirementsResult(ApiModel):
    requirements: list[ExtractedRequirement] = Field(max_length=120)


class ClarificationAnswer(ApiModel):
    question: str = Field(min_length=1, max_length=1000)
    answer: str = Field(min_length=1, max_length=5000)


class RequirementSummary(ApiModel):
    code: str = Field(min_length=1, max_length=20)
    title: str = Field(min_length=1, max_length=200)
    description: str = Field(default="", max_length=2000)


class AnalyzeRequest(ApiModel):
    text: str = Field(min_length=1, max_length=MAX_TEXT_CHARACTERS)
    answers: list[ClarificationAnswer] = Field(default_factory=list, max_length=30)
    # Questions the document already has, whether answered, marked not needed or still open.
    already_asked: list[Annotated[str, Field(max_length=1000)]] = Field(default_factory=list, max_length=200)
    # The requirement inventory, when the document has one. Used to find requirements that contradict each other.
    requirements: list[RequirementSummary] = Field(default_factory=list, max_length=200)


class AnalyzePartsRequest(ApiModel):
    text: str = Field(min_length=1, max_length=MAX_TEXT_CHARACTERS)
    requirements: list[RequirementSummary] = Field(default_factory=list, max_length=200)


class AnalyzePartRequest(ApiModel):
    text: str = Field(min_length=1, max_length=8000)
    part: int = Field(ge=1, le=200)
    total: int = Field(ge=1, le=200)
    answers: list[ClarificationAnswer] = Field(default_factory=list, max_length=30)


class AnalyzeCombineRequest(ApiModel):
    parts: list[GapAnalysisResult] = Field(min_length=1, max_length=200)
    answers: list[ClarificationAnswer] = Field(default_factory=list, max_length=30)
    already_asked: list[Annotated[str, Field(max_length=1000)]] = Field(default_factory=list, max_length=200)
    requirements: list[RequirementSummary] = Field(default_factory=list, max_length=200)


class ModuleStoriesRequest(ApiModel):
    summary: str = Field(default="", max_length=5000)
    module: str = Field(min_length=1, max_length=80)
    requirements: list[RequirementDetail] = Field(min_length=1, max_length=20)
    constraints: list[Annotated[str, Field(max_length=2500)]] = Field(default_factory=list, max_length=80)
    answers: list[ClarificationAnswer] = Field(default_factory=list, max_length=30)
    active_job_roles: list[str] = Field(default_factory=list, max_length=100)
    rejection_comments: list[str] = Field(default_factory=list, max_length=100)
    kept_story_titles: list[str] = Field(default_factory=list, max_length=200)


class ReviewedStory(ApiModel):
    key: str = Field(min_length=1, max_length=20)
    title: str = Field(min_length=1, max_length=200)
    i_want: str = Field(min_length=1, max_length=1000)
    acceptance_criteria: list[str] = Field(min_length=1, max_length=20)
    requirement_codes: list[str] = Field(default_factory=list, max_length=30)


class StoryCheckRequest(ApiModel):
    stories: list[ReviewedStory] = Field(min_length=1, max_length=15)
    requirements: list[RequirementDetail] = Field(default_factory=list, max_length=100)


class StoryFinding(ApiModel):
    key: str = Field(min_length=1, max_length=20)
    kind: Literal["TOO_BROAD", "MIXED", "UNSUPPORTED", "PARTIAL"]
    detail: str = Field(min_length=1, max_length=500)


class StoryCheckResult(ApiModel):
    findings: list[StoryFinding] = Field(max_length=60)


EmbedText = Annotated[str, StringConstraints(min_length=1, max_length=2000)]


class EmbedRequest(ApiModel):
    texts: list[EmbedText] = Field(min_length=1, max_length=64)


class KnowledgePassage(ApiModel):
    id: int = Field(ge=1, le=8)
    text: str = Field(min_length=1, max_length=4000)


class AnswerRequest(ApiModel):
    question: str = Field(min_length=1, max_length=500)
    passages: list[KnowledgePassage] = Field(min_length=1, max_length=8)


class KnowledgeAnswer(ApiModel):
    answer: str = Field(min_length=1, max_length=4000)
    citations: list[int] = Field(default_factory=list, max_length=8)
    found: bool


class Usage(ApiModel):
    provider: str
    model: str
    prompt_version: str
    input_tokens: int
    output_tokens: int


# Architecture steps. Names follow PostgreSQL identifiers, so they are safe to show and later to generate from.
_IDENTIFIER = re.compile(r"^[a-z][a-z0-9_]{0,62}$")


def _identifier(value: str) -> str:
    if not _IDENTIFIER.fullmatch(value):
        raise ValueError("must be a lowercase snake_case name")
    return value


def _path(value: str) -> str:
    if not value.startswith("/"):
        raise ValueError("must start with /")
    return value


# Checked after generation rather than as schema patterns, which Gemini's structured output may not support.
Identifier = Annotated[str, Field(min_length=1, max_length=63), AfterValidator(_identifier)]
ColumnType = Literal["uuid", "text", "integer", "bigint", "numeric", "boolean", "date", "timestamptz", "jsonb"]
FieldType = Literal["string", "integer", "number", "boolean", "uuid", "date", "datetime", "object", "array"]
HttpMethod = Literal["GET", "POST", "PUT", "PATCH", "DELETE"]
StoryRef = Annotated[str, Field(min_length=1, max_length=10)]


class ArchitectureComponent(ApiModel):
    name: str = Field(min_length=1, max_length=100)
    responsibility: str = Field(min_length=1, max_length=1000)
    technology: str | None = Field(default=None, max_length=200)


class ArchitectureTechChoice(ApiModel):
    area: str = Field(min_length=1, max_length=100)
    choice: str = Field(min_length=1, max_length=200)
    reason: str = Field(min_length=1, max_length=1000)


class ArchitectureDecision(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    decision: str = Field(min_length=1, max_length=2000)
    reason: str = Field(min_length=1, max_length=2000)
    alternatives: list[Annotated[str, Field(min_length=1, max_length=500)]] = Field(max_length=5)


class ArchitectureRisk(ApiModel):
    text: str = Field(min_length=1, max_length=1000)


class ArchitectureOverview(ApiModel):
    summary: str = Field(min_length=1, max_length=5000)
    components: list[ArchitectureComponent] = Field(max_length=30)
    tech_stack: list[ArchitectureTechChoice] = Field(max_length=30)
    decisions: list[ArchitectureDecision] = Field(max_length=30)
    risks: list[ArchitectureRisk] = Field(max_length=30)


class ArchitectureColumn(ApiModel):
    name: Identifier
    type: ColumnType
    nullable: bool
    description: str = Field(min_length=1, max_length=500)


class ArchitectureRelation(ApiModel):
    column: Identifier
    references_table: Identifier
    references_column: Identifier


class ArchitectureTable(ApiModel):
    name: Identifier
    description: str = Field(min_length=1, max_length=1000)
    columns: list[ArchitectureColumn] = Field(min_length=1, max_length=50)
    relations: list[ArchitectureRelation] = Field(max_length=20)
    story_refs: list[StoryRef] = Field(max_length=50)


class ArchitectureDataModel(ApiModel):
    tables: list[ArchitectureTable] = Field(max_length=60)


class ArchitectureField(ApiModel):
    name: str = Field(min_length=1, max_length=100)
    type: FieldType
    required: bool
    description: str = Field(min_length=1, max_length=500)


class ArchitectureEndpoint(ApiModel):
    method: HttpMethod
    path: Annotated[str, Field(min_length=1, max_length=200), AfterValidator(_path)]
    summary: str = Field(min_length=1, max_length=500)
    request_fields: list[ArchitectureField] = Field(max_length=40)
    response_fields: list[ArchitectureField] = Field(max_length=40)
    roles: list[Annotated[str, Field(min_length=1, max_length=60)]] = Field(max_length=10)
    story_refs: list[StoryRef] = Field(max_length=50)


class ArchitectureApiDesign(ApiModel):
    endpoints: list[ArchitectureEndpoint] = Field(max_length=150)


class ArchitectureStoryInput(ApiModel):
    key: StoryRef
    title: str = Field(min_length=1, max_length=200)
    as_a: str = Field(min_length=1, max_length=300)
    i_want: str = Field(min_length=1, max_length=1000)
    so_that: str = Field(min_length=1, max_length=1000)
    acceptance_criteria: list[Annotated[str, Field(min_length=1, max_length=1000)]] = Field(
        min_length=1, max_length=20
    )
    priority: Literal["LOW", "MEDIUM", "HIGH", "URGENT"]


class ArchitectureStartingPoint(ApiModel):
    status: Literal["APPROVED", "REJECTED"]
    # True when Spring sent only an outline because the full version would not fit.
    compacted: bool = False
    # Stored versions carry story IDs rather than step references, so this context is not schema-checked.
    overview: dict[str, Any]
    data_model: dict[str, Any]
    api_design: dict[str, Any]
    rejection_comments: list[Annotated[str, Field(min_length=1, max_length=2000)]] = Field(
        default_factory=list, max_length=100
    )


class ArchitectureOverviewRequest(ApiModel):
    stories: list[ArchitectureStoryInput] = Field(min_length=1, max_length=200)
    starting_point: ArchitectureStartingPoint | None = None
    # Technology and other decisions the project has already made.
    constraints: list[Annotated[str, Field(max_length=2500)]] = Field(default_factory=list, max_length=80)


class ArchitectureDataModelRequest(ArchitectureOverviewRequest):
    overview: ArchitectureOverview


class ArchitectureApiDesignRequest(ArchitectureDataModelRequest):
    data_model: ArchitectureDataModel


OutputKind = Literal[
    "PLAN", "DRAFT_CODE", "TEST_CASES", "DESIGN_NOTES", "RELEASE_STEPS", "TASK_BREAKDOWN", "DOCUMENT"
]
ContractCriterion = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=1000)]
ContractSearch = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=200)]


class ContractTask(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    description: str = Field(default="", max_length=10_000)


class ContractStory(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    acceptance_criteria: list[Annotated[str, Field(max_length=1000)]] = Field(max_length=20)


class ContractDraftRequest(ApiModel):
    provider: str = Field(min_length=1, max_length=60)
    model: str = Field(min_length=1, max_length=200)
    task: ContractTask
    job_role: str = Field(min_length=1, max_length=60)
    output_kinds: list[OutputKind] = Field(min_length=1, max_length=7)
    stories: list[ContractStory] = Field(default_factory=list, max_length=20)


class ContractDraft(ApiModel):
    goal: str = Field(min_length=1, max_length=2000)
    acceptance_criteria: list[ContractCriterion] = Field(min_length=1, max_length=20)
    # Narrowed to the request's kinds when the draft is generated.
    output_kind: str
    searches: list[ContractSearch] = Field(default_factory=list, max_length=5)


class ReleaseItem(ApiModel):
    title: str = Field(min_length=1, max_length=200)
    summary: str = Field(default="", max_length=2000)


class ReleaseNotesRequest(ApiModel):
    provider: str = Field(min_length=1, max_length=60)
    model: str = Field(min_length=1, max_length=200)
    release_name: str = Field(min_length=1, max_length=80)
    draft: str = Field(min_length=1, max_length=50_000)
    items: list[ReleaseItem] = Field(default_factory=list, max_length=500)


class ReleaseNotes(ApiModel):
    notes: str = Field(min_length=1, max_length=50_000)


AgentCriterion = Annotated[str, StringConstraints(min_length=1, max_length=1000)]
Id = Annotated[str, StringConstraints(min_length=1, max_length=60)]


class AgentInputs(ApiModel):
    story_ids: list[Id] = Field(default_factory=list, max_length=20)
    architecture_sections: list[Literal["overview", "data-model", "api-design"]] = Field(
        default_factory=list, max_length=10
    )
    note_ids: list[Id] = Field(default_factory=list, max_length=20)
    searches: list[ContractSearch] = Field(default_factory=list, max_length=5)


class AgentContract(ApiModel):
    goal: str = Field(min_length=1, max_length=2000)
    acceptance_criteria: list[AgentCriterion] = Field(min_length=1, max_length=20)
    inputs: AgentInputs = Field(default_factory=AgentInputs)


class AgentRunRequest(ApiModel):
    run_id: Id
    project_id: Id
    provider: str = Field(min_length=1, max_length=60)
    model: str = Field(min_length=1, max_length=200)
    role_prompt: str = Field(min_length=1, max_length=20_000)
    playbook: str = Field(default="", max_length=50_000)
    allowed_tools: list[Id] = Field(max_length=20)
    output_kind: OutputKind
    contract: AgentContract
    rejection_comments: list[Annotated[str, Field(max_length=2000)]] = Field(default_factory=list, max_length=100)
    token_cap: int = Field(ge=0)
    step_cap: int = Field(ge=1, le=50)
    time_cap_seconds: int = Field(ge=1, le=3600)
    mcp_url: str = Field(min_length=1, max_length=500, pattern=r"^https?://")
    # Never printed, logged or returned.
    mcp_token: SecretStr = Field(min_length=1, max_length=200)


# One model call for a coding worker, relayed by Spring.
class ModelToolCall(ApiModel):
    id: str = Field(min_length=1, max_length=200)
    name: str = Field(min_length=1, max_length=100)
    arguments: dict[str, Any]


class ModelMessage(ApiModel):
    role: Literal["system", "user", "assistant", "tool"]
    content: str = Field(max_length=200_000)
    tool_calls: list[ModelToolCall] = Field(default_factory=list, max_length=20)
    tool_call_id: str | None = Field(default=None, max_length=200)
    # The provider's own form of an earlier reply, passed back unchanged.
    provider_data: dict[str, Any] | None = None


class ModelTool(ApiModel):
    name: str = Field(min_length=1, max_length=100)
    description: str = Field(max_length=2000)
    parameters: dict[str, Any]


class ModelCallRequest(ApiModel):
    provider: str = Field(min_length=1, max_length=60)
    model: str = Field(min_length=1, max_length=200)
    messages: list[ModelMessage] = Field(min_length=1, max_length=400)
    tools: list[ModelTool] = Field(default_factory=list, max_length=40)
    max_output_tokens: int = Field(ge=1, le=32_000)
