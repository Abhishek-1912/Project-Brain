# Consistent analysis and clarification questions: audit and plan

Date: 2026-12-02. Status: **Phases A, B and C approved and built on branch `claude/requirement-inventory`.**
Automated tests on 2026-12-02: backend 1130, AI service 236, frontend 422, all passed. Not checked in a browser or with a real model (`browser-acceptance.md` Parts 17 to 19).
Built differently from section 3: `first_seen_version` was not added (the analysis that first asked a question is already recorded). The audit below describes the code before Phase A.
Builds on `2026-12-02-requirements-engine-audit-and-plan.md` (slice 1, the requirement inventory).

## 1. Audit

| Step | Where | Today |
|---|---|---|
| Analyze click | `AiRunService.start("ANALYSIS")` | Always calls the model. Nothing checks whether anything changed |
| Model settings | `groq.py`, `gemini.py` | **Groq sets no temperature, so it uses the provider default**, which varies a lot. Gemini uses 0.2 |
| Prompt | `ANALYSIS_SYSTEM` | "Identify ... gaps ... and clarification questions". No fixed list, so each run picks its own subset |
| Saving | `AnalysisService.save` | A new analysis version with **new question rows** every time |
| Old questions | `AnalysisService.latest`, `ClarificationService.update` | Only the latest version's questions are shown or editable. Earlier answers stay in the database but disappear from the screen |
| What the model is told | `AnalysisService.loadInput` | Answered questions only (at most 30). **"Not needed" ones are not sent, so they can come back** |
| Question fields | `clarification_questions` | Question, reason, status, answer. No stable key, category, essential flag or requirement link |
| Document identity | `requirement_documents.sha256` | Stored, never used. Uploading the same file again makes a new document. There are no document versions |
| Inventory (slice 1, unmerged) | `RequirementInventoryService` | Stable REQ numbers by title, but **"Extract again" also calls the model every time**, so it can drift too. This must change |

## 2. Approaches

| | Approach | Trade-off |
|---|---|---|
| A | Temperature 0 and a better prompt | Small, but a model still varies between calls. Not enough alone |
| B | Reuse saved results when inputs are unchanged | Guarantees identical results on repeat clicks. Does not make the first analysis systematic |
| **C (recommended)** | B, plus gaps checked against a fixed list with stable keys | Repeatable and systematic. More work |

Consistency comes from saving and reusing, not from hoping the model repeats itself.

## 3. Plan

### Phase A: stop the changes (fixes the reported problem)

- Fingerprint = document hash + prompt version + current decisions. Same fingerprint as the last successful analysis: **no model call**, answer "Existing analysis reused". Same rule for requirement extraction.
- Questions belong to the **document**. A new analysis never removes or resets one; it only adds questions that are not already there (matched by normalized text until Phase B).
- Send answered and "not needed" questions to the model, so neither is asked again.
- Groq temperature 0. A separate, confirmed **Re-analyze from scratch** action for people who want a fresh model pass; it still keeps every decision.
- Migration `V16`: `document_id`, `question_key` and `first_seen_version` on `clarification_questions`, unique per document and key; `input_fingerprint` stored for analysis and requirement runs. Backfill existing rows; where the same question exists in several versions, the answered or dismissed one is the live one and **nothing is deleted**.
- Screen states: completed, reused, N new questions.

### Phase B: systematic gaps

- A fixed decision checklist in code (for example database, authentication, roles, file storage, email, hosting, error handling, security, performance, backups, testing, accessibility, SEO), each with a category and **essential or optional**.
- The model must give a verdict for **every** item: stated in the document (with line numbers), gap, or not applicable. A missing verdict makes the result invalid.
- Further gaps come from inventory items marked unclear, and from conflicts between two requirements.
- Stable keys: `DECISION:EMAIL`, `UNCLEAR:REQ-004`, `CONFLICT:REQ-002:REQ-009`. Wording may differ; the key cannot.
- `V16` also adds `category`, `essential` and a nullable requirement link.
- Validation before saving: every checklist item has a verdict; "stated" has a real line; no duplicate key; nothing decided is asked again; every question has a gap behind it. Code checks first; no second model call.
- Screen: group by category, essential first, show the linked requirement.

### Phase C: changed documents

- **Upload new version** of a document; the same hash is recognised and reuses everything.
- Compare line by line, list changed requirements, re-check only their questions, mark affected answers "please confirm" without erasing them.
- Screen state: "Document changed, re-analysis required".

Differences in what was built for B and C:

- Migrations are `V17` (gap questions) and `V18` (document versions).
- A "stated" verdict is checked by finding its quote in the document or the answers, not by line numbers. An unverified one becomes a "Please confirm" question.
- Answers affected by a new version are found by comparing words, so some may be missed or flagged without need.
- Old version files are kept in the database but cannot be downloaded on screen.

## 4. Tests

Same document analyzed five times makes one model call and identical questions; answers and "not needed" survive; a new decision adds only new questions; duplicate keys are refused; backfill keeps every old row; missing verdict is invalid; viewer and other organization rules.

## 5. Limits

- The **first** analysis is still the model's judgment. Reuse makes it permanent; it does not prove it is complete.
- Two separately uploaded copies are two documents until Phase C.
- "Genuinely new gap" on unchanged input can only appear through Re-analyze from scratch.

## 6. Order

Commit and merge the document view fix and slice 1 first, then Phase A, then B (needs slice 1), then continue with requirements engine slice 2. Slice 2's migration becomes `V17` or later.
