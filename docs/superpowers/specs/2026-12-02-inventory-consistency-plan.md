# Source mapping and requirement relationships: audit and plan

Date: 2026-12-02. Status: **step A approved and built on branch `claude/source-integrity`; steps B to E not started.** Saved data changes only when repairs are confirmed on screen.
Automated tests after step A: backend 1148, AI service 238, frontend 427, all passed. Not checked in a browser or with a real model (`browser-acceptance.md` Part 23). Sections 1 to 3 describe the code before step A.

Replaces Parts 2 to 5 of `2026-12-02-inventory-quality-plan.md` and the earlier draft of this file.
Evidence: all 112 records as the running app shows them (source lines, line numbers and history), the document read with the app's own reader, and the code on `main`. The database was not queried directly, and the AI's raw replies are not kept.

## 1. Audit

### 1.1 Source mapping: 5 records are wrong

All 112 were compared with their cited lines. The comparison was by hand.

| ID | Title | Cites now | Should cite | Since |
|---|---|---|---|---|
| REQ-051 | Initialize backend repository | 95 Setup Spring project | 94 | Latest run (earlier source was right) |
| REQ-052 | Setup Spring project | 96 Connect database | 95 | Latest run (earlier source was right) |
| REQ-054 | Connect database | 97 Create basic folder structure | Its **title** is wrong: it was "Create basic folder structure" | Latest run |
| REQ-065 | About CRUD page | 113, 115 Skills | 113, 114 | First run |
| REQ-066 | Skills CRUD page | 113, 116 Projects | 113, 115 | First run |

REQ-067 is correct.

### 1.2 REQ-103 to 109: the source is right, the text is wrong

They cite lines 40 to 47, the admin panel's `CRUD pages for:` list. Their title, description, category and module say **backend API**. Changing the source would make them worse. They are REQ-017 to 023 written again, incorrectly. The real content APIs are REQ-032 to 038.

### 1.3 Other wrong or added content

| ID | Problem |
|---|---|
| REQ-080 | Line 138, `Connect POST /contact backend API`, is the form calling the API. The record says to build the endpoint |
| REQ-092 | Line 155 says only `CMS Frontend`. The record adds an embeddable component |
| REQ-051, 111, 100 | Add details the document doesn't state (version control, Git, consistent styling) |
| REQ-004, 001 | A choice (`A / B / C`) is written as if all are required |

### 1.4 Overlaps

| Records | Lines | Proposed relationship |
|---|---|---|
| 014, 099, 100 | 13 | 099 and 100 split 014: **014 superseded** |
| 015, 063 | 38, 110 | 063 is the **implementation task** for 015 |
| 102, 016, 064 | 28, 39, 111 | 102 **parent** of 016; 064 is the task for 016 |
| 025, 059, 094 | 29, 104, 158 | 025 canonical; 059 its task; 094 **duplicate** (deliverable); 025 **parent** of 032 to 038 |
| 032 to 038, 103 to 109 | 54 to 60, 41 to 47 | 103 to 109 **superseded** by 017 to 023; 017 to 023 **related** to 032 to 038 (screen and API) |
| 065 to 071, 017 to 023 | 113 to 122 | Tasks for the screens |
| 040, 080, 096 | 64, 138, 160 | 040 API; 080 frontend integration that **depends on** 040; 096 **duplicate** of 040 (deliverable) |
| 053, 054 | 96, 97 | Not duplicates once 054 is restored |
| 026, 039, 061 | 30, 62, 107 | 026 **parent**; 039 endpoint; 061 task that **conflicts** on the path |

### 1.5 The 11 "not found"

All are still in the document. Proposed states: REQ-017 to 023, 025, 053 and 077 **still supported by source**; REQ-014 **superseded**. None is removed.

### 1.6 Root causes

| # | Cause | Where |
|---|---|---|
| 1 | Nothing checks a cited line. Unknown numbers are dropped; any known number is accepted and its text copied | `requirement_extractor.py` |
| 2 | Matching accepts identical source lines even when titles share nothing, and compares text, not line numbers | `InventoryMatcher.java` (my Part 1 fault: REQ-054) |
| 3 | The AI misread a list under an admin heading as APIs; nothing compares a record's kind with its section | Prompt only |
| 4 | Every statement becomes a requirement, including the 2-week plan and deliverables. Only identical titles merge | Prompt, `RequirementInventoryService.save` |
| 5 | There is one category list, no record kind, no relationships, no feature | `requirement_items` |
| 6 | Nothing looks for choices or conflicts before **Analyze** | `GapQuestions.java` |
| 7 | The screen counts claimed lines, not verified ones | `InventoryView` |

Why the AI returns a wrong number is not known, because its replies are not kept.

## 2. Corrections to the brief

- REQ-052's description and module are about Spring. Only its quoted line is about the database.
- REQ-103 to 109 are not a mapping error (1.2).
- "File validation" is not in the document, so Media Management should not include it.

## 3. Approach

Check and organize the **saved** records; no re-extraction. Rules in code first, AI only to propose, you confirm. Same architecture: Java, FastAPI, React, Postgres.

## 4. Plan, one pull request per step

### Step A: source integrity (no tokens)

- New extractions return an exact quote with each requirement. Code finds the quoted line; if the number disagrees, the quote wins; if the quote is nowhere, the record **needs review**.
- Saved records are checked for title words against the cited line and its neighbours. A neighbour is only **suggested**; nothing changes until you confirm.
- Matching compares line numbers when the document is unchanged, and never matches on source alone when titles disagree.
- Repairs to confirm: sources of 051, 052, 065, 066 and the title of 054, using the saved history; 103 to 109, 014 and 112 superseded. Every change is kept in history.
- States shown: still supported by source, not in latest extraction, source changed, removed in the latest version, superseded, needs review, dismissed.
- Expected: 112 rows kept, 9 superseded, 103 active, 94 of 116 lines verified.

### Step B: decisions and conflicts (no tokens)

Fixed rules: database (25, 96), public site framework (5, 10), admin framework (37, 109), **Multer is not compatible with Java Spring Boot** (6, 106), upload path (62, 107), backend hosting (140), frontend hosting (144). Each is shown and asked. A suggestion is labelled and **never applied until you confirm**. The first four block story generation.

### Step C: record kinds and unclaimed lines

- Kinds: functional, non-functional, technical constraint, architecture decision, implementation task, testing task, deployment task, explanatory.
- Code sets task kinds from the plan section and keeps the day as sequence. One AI call proposes the rest.
- Unclaimed lines are classified; folder names are grouped under repository setup; nothing is dismissed.

### Step D: relationships and feature hierarchy

- One new table, `requirement_relations` (parent, related, duplicate, supersedes, depends on, conflicts; proposed, accepted or rejected; reason; who decided). New column `feature`.
- Code finds candidate pairs; one AI call proposes. Screen, API, database and task records are related, never merged.
- View grouped by feature (for example Admin Authentication, Media Management, Contact Management), keeping every ID and source.

### Step E: dependencies

Business priority stays editable. Dependencies come from fixed layer rules plus proposals; order and longest chain are computed.

### Step A as built

- Migration `V22`: `quote_unverified`, `source_confirmed` and `superseded_by` on requirements. A superseded requirement is a dismissed one that names its replacements, so analysis and stories already leave it out. Step D's table will take over the relationship.
- Source states and repairs are worked out when read (`SourceCheck.java`, `SourceRepairs.java`). Prompt `requirements-v3` asks for the quote.
- Matching needs related titles before identical lines count, and compares line numbers while the document is unchanged.
- The word check was run on this computer against the 112 saved titles and line numbers: it proposed exactly the 5 source repairs and 9 supersessions above, with 89 verified statements before and 94 when simulated after. The screen rounds the percentage down (76%, then 81%).
- Confirming a repair marks the requirement's source as confirmed; **Restore** on a superseded requirement brings it back.

## 5. Screen measures

| Measure | Meaning | Arrives |
|---|---|---|
| Source statements | Lines that should be claimed (116) | A |
| Verified source coverage | Lines claimed by a record whose source passes the check. **Today 89 of 116 (77%)**, against 92 claimed | A |
| Unclaimed lines; records awaiting validation | | A |
| Unresolved decisions | | B |
| Implementation tasks | | C |
| Canonical, related and duplicate records | | D |

The number of requirements is never forced to equal the number of lines.

## 6. Tests

| Test | Step |
|---|---|
| Source mapping (including shifted numbers and repeated line text), stable IDs, history, repeated extraction | A |
| Unresolved decisions and conflicts | B |
| Categorization, completeness of lines | C |
| Duplicates, parent and child, hierarchy | D |
| Dependencies | E |

A made-up document with the same structure is committed; the same checks run on your file on this computer.

## 7. Decisions needed

- **D1** One new table for relationships (recommended).
- **D2** Repairs applied only after you confirm each group (recommended).

## 8. Limits

- The word check on saved records can miss a wrong citation or doubt a correct one.
- A quote proves where text came from, not that the description is faithful. Added details (1.3) need your review.
- AI proposals can only be judged by a real run, which uses your tokens.
