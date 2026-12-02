# Agent behaviour and orchestration: audit and plan

Date: 2026-12-02. Status: **approved with the recommended decisions. Part 1 built on branch `claude/pipeline-gates`; Parts 2 to 5 not started.**
Automated tests after Part 1: backend 1133, AI service 235, frontend 424, all passed. Not checked in a browser or with a real model (`browser-acceptance.md` Part 21). Sections 2 to 4 describe the code before Part 1.
Audited: branch `claude/requirement-inventory` (pushed, not yet merged into `main`).

## 1. One correction to the brief

The brief says the existing providers include Claude and OpenAI. **They do not.** The AI service supports **Groq and Gemini** only (`ai-service/app/providers.py`). Groq's default model is named `openai/gpt-oss-120b`, but it is served by Groq. Adding Claude or OpenAI is new work (decision D1).

## 2. How it works today

| Part | Where |
|---|---|
| Orchestration | Java: `AiRunService` starts runs, `AiRunWorker` executes them in two threads. `RequirementExtractionRunner`, `StoryBacklogRunner`, `ArchitectureRunner` handle the multi-call runs |
| AI tasks | Python, stateless: `requirement_extractor.py`, `generation.py`, `story_generator.py`, prompts in `prompts.py` |
| Contracts | Pydantic schemas with unknown fields refused; Java validates again before saving |
| Storage | `ai_runs`, `requirement_items`, `requirement_analyses`, `clarification_questions`, `story_drafts`, `story_dependencies`, `requirement_document_versions`, `requirement_part_results` |
| Idempotency | `RunInputs` fingerprint; unchanged analysis and extraction reuse the earlier run |
| Screens | `frontend/src/features/requirements` |

## 3. Your 15 stages against the code

| Stage | State | Gap |
|---|---|---|
| 1-2 Ingestion, parsing | Built | |
| 3-5 Extraction, classification, inventory | Built | Duplicates are matched by normalized title only, so a reworded requirement can get a new ID |
| 6-7 Gaps, questions | Built | Analysis is one call on the whole text; a large document can fail. It can run without an inventory |
| 8 Decisions | Built | **Bug:** answering a question about an unclear requirement leaves that requirement "needs clarification", so coverage stays Unresolved |
| 9-12 Epics, stories, criteria, dependencies | Built | One AI call per module does all four. A story can depend only on stories from its own or an earlier module |
| 13 Story validation | Partly | Code checks links, job role, duplicates; AI check finds broad, mixed, unsupported. No check for vague text |
| 14 Coverage | Built | "Full" means one sound story, not every detail |
| 15 Final backlog | Partly | No explicit "backlog is complete" state |

## 4. Your other rules

| Rule | State | Gap |
|---|---|---|
| Stages run only when inputs are ready | **Missing** | Stories need only an analysis. They run without an inventory (old single call), with essential questions open, and after the document changed. Unclear requirements are written into stories |
| Later agents use saved outputs | Partly | Analysis and the fallback story call still read the whole document |
| Structured, validated data | Built | |
| Retry with the validation error | Partly | Invalid output is retried once with the same prompt. The error is not sent back |
| Timeouts and rate limits | Partly | Recorded and shown; no automatic retry or wait. Multi-call runs resume when started again |
| Same inputs, same result | Partly | **Generate stories always calls the model again** and replaces untouched drafts |
| Document change touches only affected parts | Partly | Changes are marked; extraction and analysis still re-read everything |
| Suggestions labelled, not confirmed | Partly | Suggested answers exist; no recommended default with an "accept" step |
| Execution record | Partly | `ai_runs` has IDs, provider, model, prompt version, tokens, cost, status, error, times. Missing: document version, per-stage records, validation status, retry count, history on screen |
| Provider independence | Built for Groq and Gemini | No test runs every stage through both adapters |

## 5. Approaches

| | Approach | Trade-off |
|---|---|---|
| **A (recommended)** | A small `Pipeline` class in Java that works out each stage's state from saved data and refuses a start whose inputs are not ready. The person starts each step | Reuses every run type. State cannot drift, because it is computed |
| B | One "Run all" button that chains stages and pauses for decisions | Less clicking, but spends tokens without review. Can be added on top of A later |
| C | A workflow engine or agent framework | New dependency and a second place for state. The existing code does not need it |

## 6. Plan (A), each part tested and usable alone

### Part 1: gates and correctness
- New `Pipeline.java`; `AiRunService.start` asks it. `GET /requirements/{documentId}/pipeline`.
- Analysis needs an inventory. Stories need: inventory, current analysis, document not changed since, essential questions answered or marked Not needed.
- Answering or dismissing an `UNCLEAR:REQ-n` question resolves that requirement. Unresolved requirements are not written into stories and are listed as the reason.
- Stories join `RunInputs`: unchanged inputs reuse the run; a confirmed "Generate again" forces a new one.
- Retire the old single-call story path and `/v1/stories` once the gate makes it unreachable.
- Screen: new `PipelineSteps.tsx` showing each stage as done, ready, blocked (with the reason), running or failed.
- No migration expected.

### Part 2: execution records
- `V21`: `ai_run_steps` (run, stage, call number, status, validation status, error code, attempts, provider, model, prompt version, tokens, input hash, saved record IDs, times) with RLS; `document_version` on `ai_runs`.
- All runners write steps; architecture keeps its resume table.
- `GET /requirements/{documentId}/runs`; screen `RunHistory.tsx`.

### Part 3: retries and provider tests
- `generation.py`: send the validation error (field names only, no document text) with the one retry.
- Java: retry rate limit and timeout at most twice with a wait, inside the budget check; record attempts.
- Tests: every stage schema through both the Groq and Gemini adapters with faked HTTP, including malformed output, 429 and timeout.

### Part 4: better validation and gaps
- Code checks: vague or too-short criteria and descriptions, dependencies on rejected or missing stories.
- A dependency pass across modules (one extra AI call), cycle-checked.
- "Write missing stories" for uncovered requirements only.
- Recommended default on routine technical gaps, labelled **Suggestion** until accepted (`V22`).
- Backlog state: complete only when nothing is uncovered, partial or unresolved.

### Part 5: large and changed documents
- Analysis in parts, using the inventory and saved part results.
- Extraction re-reads only changed sections and keeps requirement IDs; match reworded requirements by their source lines.

Differences in what was built for Part 1:

- Whether an unclear requirement is settled is computed when read, so earlier answers count too. No migration.
- "Current analysis" means made from the current document version. Answering questions does not force a new analysis.
- The stages shown are Requirements, Analysis, Essential questions and Stories.
- Also fixed: a story run that failed while saving kept its stored parts, so every retry failed the same way.

## 7. Tests you listed

| # | Test | Today | Added in |
|---|---|---|---|
| 1-5 | Repeat analysis, reuse extraction, keep questions and decisions, document changes | Covered | |
| 6 | No duplicate requirements or questions | Partly (not reworded requirements) | Part 5 |
| 7 | Stories from all approved requirements | Partly | Parts 1, 4 |
| 8 | Uncovered requirements detected | Covered | |
| 9 | Approved stories kept on regeneration | Covered | |
| 10 | Malformed responses and provider failures | Partly | Part 3 |
| 11 | Every supported provider | **Missing** | Part 3 |

New in Part 1: a refused start for each missing input, the unclear-requirement fix, story run reuse.

## 8. Decisions needed

- **D1 Providers:** stay with Groq and Gemini (recommended for now), or add Claude or OpenAI. Adding one needs a paid key, an adapter, prices and tests.
- **D2 Open essential questions:** block story generation until answered or marked Not needed (recommended), or warn only.
- **D3 Approval of requirements:** today there is no approve step; everything not dismissed counts. Keep that (recommended), or require approval before stories.

## 9. Limits

- Two providers, or two runs of one provider, will not write identical text. Consistency comes from saving and reusing.
- Coverage can only vouch for requirements that were extracted.
- Nothing from slices 1 to 4 has been checked in a browser or with a real model. Doing that before Part 4 would show which validation problems actually happen.
- Order: merge `claude/requirement-inventory` first, then Parts 1 to 5, one pull request each.
