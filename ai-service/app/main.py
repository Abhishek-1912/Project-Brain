from collections.abc import Callable
from typing import Any

from fastapi import Depends, FastAPI, File, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse

from .agent.runner import stream_run, toolbox_factory
from .chunking import chunk_document
from .analysis_parts import PARTS_VERSION, analyze_part, combine, split_document
from .config import MAX_FILE_BYTES, MAX_TEXT_CHARACTERS
from .extract import ExtractionError, extract_text
from .providers import get_provider, provider_factory
from .generation import analyze as run_analysis
from .embeddings import DIMENSIONS, MODEL_NAME, Embedder, EmbeddingUnavailable, embed_texts, get_embedder
from .generation import (
    answer_question,
    draft_contract,
    rewrite_release_notes,
    run_architecture_step,
)
from .model_call import call_model
from .provider import AiProvider, ProviderError
from .prompts import architecture_payload
from .requirement_extractor import REQUIREMENTS_VERSION, extract_requirements
from .story_generator import check_stories, generate_module_stories
from .schemas import (
    AnalyzeCombineRequest,
    AnalyzePartRequest,
    AnalyzePartsRequest,
    AgentRunRequest,
    AnalyzeRequest,
    ModuleStoriesRequest,
    StoryCheckRequest,
    AnswerRequest,
    ArchitectureApiDesignRequest,
    ArchitectureDataModelRequest,
    ArchitectureOverviewRequest,
    ChunkRequest,
    ContractDraftRequest,
    EmbedRequest,
    ExtractRequirementsRequest,
    ModelCallRequest,
    ReleaseNotesRequest,
)
from .security import ServiceGuard

# This is a private service, so it publishes no API documentation.
app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
app.add_middleware(ServiceGuard)


@app.exception_handler(ExtractionError)
async def extraction_error(_request: Request, error: ExtractionError) -> JSONResponse:
    return JSONResponse(status_code=error.status, content={"code": error.code})


@app.exception_handler(ProviderError)
async def provider_error(_request: Request, error: ProviderError) -> JSONResponse:
    content: dict[str, Any] = {"code": error.code}
    if error.usage:
        content["usage"] = error.usage.model_dump(by_alias=True)
    return JSONResponse(status_code=error.status, content=content)


@app.exception_handler(EmbeddingUnavailable)
async def embedding_unavailable(_request: Request, _error: EmbeddingUnavailable) -> JSONResponse:
    return JSONResponse(status_code=503, content={"code": "EMBEDDING_UNAVAILABLE"})


@app.exception_handler(RequestValidationError)
async def invalid_request(_request: Request, _error: RequestValidationError) -> JSONResponse:
    # FastAPI's default response can echo submitted document text.
    return JSONResponse(status_code=422, content={"code": "INVALID_REQUEST"})


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}


@app.post("/v1/extract")
def extract(file: UploadFile = File(...)) -> dict[str, str | int]:
    content = file.file.read(MAX_FILE_BYTES + 1)
    text = extract_text(file.filename or "", content)
    return {"text": text, "characters": len(text)}


@app.post("/v1/analyze")
def analyze(
    request: AnalyzeRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = run_analysis(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/analyze/parts")
def analyze_parts(request: AnalyzePartsRequest) -> dict[str, Any]:
    return {"parts": split_document(request.text, request.requirements), "promptVersion": PARTS_VERSION}


@app.post("/v1/analyze/part")
def analyze_one_part(
    request: AnalyzePartRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = analyze_part(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/analyze/combine")
def analyze_combine(
    request: AnalyzeCombineRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = combine(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/stories/module")
def module_stories(
    request: ModuleStoriesRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = generate_module_stories(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/stories/check")
def story_check(
    request: StoryCheckRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = check_stories(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/requirements/chunks")
def requirement_chunks(request: ChunkRequest) -> dict[str, Any]:
    chunks = [chunk.model_dump(by_alias=True) for chunk in chunk_document(request.text)]
    return {"chunks": chunks, "promptVersion": REQUIREMENTS_VERSION}


@app.post("/v1/requirements/extract")
def requirements(
    request: ExtractRequirementsRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    result, usage = extract_requirements(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/embed")
def embed(request: EmbedRequest, embedder: Embedder = Depends(get_embedder)) -> dict[str, Any]:
    return {"vectors": embed_texts(embedder, request.texts), "model": MODEL_NAME, "dimensions": DIMENSIONS}


@app.post("/v1/answer")
def answer(request: AnswerRequest, provider: AiProvider = Depends(get_provider)) -> dict[str, Any]:
    result, usage = answer_question(provider, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/contract-draft")
def contract_draft(
    request: ContractDraftRequest,
    factory: Callable[[str, str], AiProvider] = Depends(provider_factory),
) -> dict[str, Any]:
    result, usage = draft_contract(factory(request.provider, request.model), request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/release-notes")
def release_notes(
    request: ReleaseNotesRequest,
    factory: Callable[[str, str], AiProvider] = Depends(provider_factory),
) -> dict[str, Any]:
    result, usage = rewrite_release_notes(factory(request.provider, request.model), request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/model/call")
def model_call(
    request: ModelCallRequest,
    factory: Callable[[str, str], AiProvider] = Depends(provider_factory),
) -> dict[str, Any]:
    return call_model(factory(request.provider, request.model), request)


@app.post("/v1/agent/run")
async def agent_run(
    request: AgentRunRequest,
    factory: Callable[[str, str], AiProvider] = Depends(provider_factory),
    toolboxes: Callable = Depends(toolbox_factory),
) -> StreamingResponse:
    return StreamingResponse(stream_run(request, factory, toolboxes), media_type="application/x-ndjson")


def _architecture(step: str, request, provider: AiProvider) -> dict[str, Any]:
    # Measured on the exact payload Gemini would receive, before any provider call.
    if len(architecture_payload(request)) > MAX_TEXT_CHARACTERS:
        raise ExtractionError("TEXT_TOO_LONG", 422)
    result, usage = run_architecture_step(provider, step, request)
    return {"result": result.model_dump(by_alias=True), "usage": usage.model_dump(by_alias=True)}


@app.post("/v1/architecture/overview")
def architecture_overview(
    request: ArchitectureOverviewRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    return _architecture("overview", request, provider)


@app.post("/v1/architecture/data-model")
def architecture_data_model(
    request: ArchitectureDataModelRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    return _architecture("data-model", request, provider)


@app.post("/v1/architecture/api-design")
def architecture_api_design(
    request: ArchitectureApiDesignRequest, provider: AiProvider = Depends(get_provider)
) -> dict[str, Any]:
    return _architecture("api-design", request, provider)
