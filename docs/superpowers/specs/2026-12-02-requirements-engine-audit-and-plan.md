# Requirements engine: audit and plan

Date: 2026-12-02. Status: **Slices 1 to 4 approved and built on branch `claude/requirement-inventory` (migrations V15 to V20).** The audit describes the app before slice 1.
Automated tests on 2026-12-02: backend 1130, AI service 236, frontend 422, all passed. Not checked in a browser or with a real model (`browser-acceptance.md` Parts 16 to 20).

Goal: turn an uploaded document into a complete, traceable, reviewable story backlog. Improve the existing app; keep React, Spring Boot, FastAPI, Supabase and the provider abstraction.

## 1. Audit: how it works today

```
upload → /v1/extract (plain text) → stored in requirement_documents.extracted_text
analyze → one AI call (whole text) → requirement_analyses.result (JSON) + clarification_questions
generate stories → one AI call (text + analysis + answers + roles + rejection comments + kept titles)
                 → story_drafts → human approve/reject → tasks
architecture → approved stories only (3 resumable steps)
```

| Area | Where | Today |
|---|---|---|
| Extraction | `ai-service/app/extract.py` | PDF, DOCX (with tables), Markdown, text. Flat text; no page or section references. Limit 200,000 characters. No chunking |
| Analysis | `prompts.py` `analysis-v1`, `schemas.py` `AnalysisResult` | Summary, features (≤100), users, gaps, risks, questions (≤30). No requirement ids, categories or technical constraints |
| Stories | `stories-v1`, `StoriesResult` | One call, ≤100 stories. Prompt says "small, testable" and never asks to cover every requirement |
| Checking | `generation.py`, `StoryService.validateGenerated` | JSON shape only, one retry. Nothing compares stories with the document |
| Regeneration | `StoryService.save` | Deletes untouched drafts, keeps approved and converted, de-duplicates by exact title only |
| Traceability | `story_drafts.source_quotes`, `QuoteVerifier` | Quotes are checked against the text. No requirement-to-story mapping |
| Epics, features, dependencies, coverage | | Do not exist. Tasks have no dependencies |
| Architecture | `ArchitectureStoryInput` | Sees approved stories only, so document constraints (Java Spring Boot) are lost |
| Providers | `providers.py` | **Groq and Gemini only. There is no Claude provider.** Groq output is capped at 8,192 tokens by default (reasoning included); Gemini at 32,768; 60-second timeout |
| Runs | `ai_runs`, `AiRunWorker`, `architecture_run_steps` | Asynchronous, with usage, cost and budget. Architecture already resumes finished steps |
| UI | `features/requirements` | Analysis view, clarifications, story list; edit, approve, reject, create tasks. No manual story |

**Why only a few broad stories:** a single call with no inventory, no coverage rule and no validator, so a short answer is accepted as complete. The output cap adds pressure on larger documents. Which of these dominated on the portfolio run was not measured.

**Reuse:** run worker and resumable steps, quote verification, story reviews and approver rules, clarification answers, job roles, RLS patterns, budgets and audit log.

## 2. Approaches

| | Approach | Trade-off |
|---|---|---|
| A | Better prompt only | Cheapest, but nothing proves coverage. Ruled out |
| **B (recommended)** | Multi-step run: Spring orchestrates and stores, FastAPI does one small AI task per call | Fits today's design (stateless AI service, resumable steps). More tables and calls |
| C | One long LangGraph pipeline inside FastAPI | Less Java, but a failure loses everything and the AI service has no database |

## 3. Slices (each is usable alone and gets its own pull request)

### Slice 1: requirement inventory

- AI service: `chunking.py` (split by headings and size, keep order and section path), `requirement_extractor.py` (per chunk: id-less requirements with category, module, quote, ambiguity flag, priority), `POST /v1/requirements/extract`.
- Deterministic check: every bullet, table row and `METHOD /path` line must be claimed by a requirement or listed as **unclaimed** for review.
- Backend: migration `V15` (`requirements`, unique `REQ-nnn` per document, RLS), run type `REQUIREMENTS` with one stored step per chunk, merge of duplicates, `GET .../requirements-inventory`, edit and dismiss.
- Frontend: Requirement inventory table (id, title, category, section, priority, status).
- Tests: small, large, nested bullets, tables, endpoints, entities, duplicates, invalid output, provider failure and resume, other organization.

### Slice 2: granular stories, traceability, coverage

- AI service: `story_generator.py` (one call per module, returns epic, features, stories with requirement ids), gap-fill call for uncovered ids.
- Deterministic validator: unknown ids, stories without ids, missing criteria, wrong or empty job role, near-duplicate titles, uncovered requirements. At most two gap-fill rounds, then report what is left.
- Backend: `V16` (`epics`, `features`, `story_requirements`, `validation_reports`; new nullable columns on `story_drafts`). Architecture also receives technical-constraint requirements (fixes finding 4).
- Frontend: backlog grouped by epic and feature, story details with sources, coverage panel (total, full, partial, uncovered, unresolved).
- Coverage: a requirement is **full** only when each of its listed responsibilities maps to a valid story; unresolved ones never count.
- Existing stories stay and show as "not linked".

### Slice 3: dependencies, safe regeneration, semantic validation

- `V17` (`story_dependencies`, copied to tasks). Cycle check in Java. A task is not ready for an agent until its prerequisites are Done.
- AI semantic check: stories too broad, mixing unrelated work, or unsupported by the document; suggested partial coverage.
- Regeneration: never delete approved or hand-edited stories, update drafts, keep history, show what was added, changed and kept.

### Slice 4: controls and clarifications

- Add manual story, regenerate selected stories, suggested choices and regenerate for questions, label each item as document, team decision, AI suggestion or assumption.
- PDF page numbers. Upload a new version of a document and list changed requirements and affected stories (document versioning does not exist today).

## 4. Limits to accept

- Coverage proves every **extracted** requirement is mapped. It cannot prove extraction missed nothing; the unclaimed-lines list and human review are the guard.
- Many small calls instead of two: slower and more tokens. Free Groq limits will cause pauses on larger documents; resume handles it. A paid key is needed for real work.
- "Support multiple providers" means Groq and Gemini. Adding Claude is a separate small change (a provider file, a key, prices).
- Estimated effort would be a rough S, M or L from the AI, not a promise.

## 5. Slice 1 as built

- Differences from the plan: requirements point to **line numbers**, so the source text is always copied from the document, not quoted by the model. Parts are stored per document, so a retry after a failure resumes.
- Word headings, list items and table rows are now marked in extracted text. Documents uploaded earlier keep their old text: upload them again.
- If a document has no lists, tables or endpoints, every sentence-like line goes on the checklist.
- Not in this slice: epics, stories linked to requirements, coverage percentage, PDF page numbers.

## 5. Differences in what was built (slices 2 to 4)

- Epics and features are columns on `story_drafts`, not tables. Requirement IDs are stored on the story.
- Coverage is computed when asked; there is no `validation_reports` table.
- **Full** means at least one story with no findings maps to the requirement, not one per responsibility.
- The AI story check runs only for inventory-based generation. If it fails, stories are still saved.
- Regenerating questions is **Re-analyze from scratch**. Suggested choices appear only on checklist gaps.
- The migrations are `V19` (traceability) and `V20` (dependencies and control).
