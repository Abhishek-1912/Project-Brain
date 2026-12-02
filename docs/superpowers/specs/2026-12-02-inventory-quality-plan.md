# Requirement inventory quality: audit and plan

Date: 2026-12-02. Status: **approved with the recommended decisions. Part 1 built on branch `claude/inventory-quality`; Parts 2 to 5 not started.**
Automated tests after Part 1: backend 1139, AI service 238, frontend 425, all passed. Not checked in a browser or with a real model (`browser-acceptance.md` Part 22). Sections 1 to 3 describe the code before Part 1.

Evidence: the code on `main`, and your `.docx` read with the app's own reader (no model call). It gives the same **100 listed lines** your test showed. **Not seen:** your 97 saved requirements and the exact 12 unclaimed lines (the app asked for sign-in). Statements about them are marked "likely".

## 1. Do this now

**Do not confirm "Run again" on extraction until Part 1 is built.** A new extraction deletes every requirement you haven't edited or dismissed and creates it again. Numbers are kept only when the AI repeats the title exactly, so questions and stories that cite `REQ-nnn` can point at the wrong thing.

## 2. Root causes

| # | Finding | Where | Effect |
|---|---|---|---|
| 1 | Only bullet lines are checked. The document has 162 lines; 62 are never accounted for, including `Tech: Java Spring boot`, **`DB: PostgreSQL / MongoDB / Supabase`**, the heading `Admin Panel UI (React/Vite or Next.js)`, the data-flow lines and the statement that no existing headless CMS is used | `chunking.py` | "12 of 100 unclaimed" overstates completeness |
| 2 | Nested lists are flattened. Word marks `About`, `Skills` as level 2 under `CRUD pages for:`; the app drops the level | `extract.py` `_marked` | `About` and `Add pages for:` arrive with no meaning |
| 3 | Requirements are merged only when titles are identical | `RequirementInventoryService.save` | Same feature stays several times; two different things with one title would merge |
| 4 | The AI reads one part at a time (3 parts) and is only told to flag "unclear or contradicts itself" | `requirement_extractor.py` | Choices are not flagged; Java in part 1 and Multer in part 2 never meet. Hence **0 needing clarification** |
| 5 | Conflicts and the database choice are looked for only during analysis, and become questions | `GapQuestions.java` | The inventory shows nothing |
| 6 | Re-extraction replaces rows | `RequirementInventoryService.save` | IDs and history are not safe (section 1) |
| 7 | A requirement has one status and no relations or warnings | `requirement_items` | Nothing to show on screen |

## 3. What the document itself contains

### Overlaps (line numbers)

| Feature | Lines | Relationship |
|---|---|---|
| Admin sign-in | 31, 159 · 38, 110 · 51, 100 · 99, 101 | Parent · login screen · login API (51 and 100 duplicate) · separate tasks |
| CRUD APIs | 29, 158 · 54-60 · 104 | Parent · children, one per type · restates the children |
| CRUD admin pages | 40-47 · 113-122 | The second list repeats the first, as a schedule |
| Media upload | 30 · 48 · 62, 107 · 106 | Parent · screen · API · setup task |
| Contact form | 32, 160 · 137 · 64, 138 · 76, 84 | Parent · screen · API · data and flow |
| Frontend to CMS | 12, 33, 80, 130, 131, 153 | One integration, stated several ways |

### Contradictions and inconsistencies

| Lines | Problem | Suggestion (AI recommendation, not in the document) |
|---|---|---|
| 6, 24 against 106 | Multer is Node.js middleware and cannot run in Spring Boot | Spring multipart upload with a storage service |
| 62 against 107 | `POST /upload/image` and `/upload` | Keep `/upload/image` unless other file types are needed |
| 54 against 104 | `/about` allows GET and PUT; line 104 asks CRUD for each, including About | About is a single record: GET and PUT |
| 25 against 96 | Three databases offered, then two | PostgreSQL, which Supabase also provides |
| 13 against 59-60, 134 | Public pages list no Testimonials or Services, but both are managed and Testimonials is built on day 10 | Ask |

### Unresolved choices

Frontend (5, 10), admin panel (37, 109), database (25, 96), file storage (106), backend hosting (140), frontend hosting (144).

### Your unclaimed examples

| Line | Statement | Why likely unclaimed | Correct class |
|---|---|---|---|
| 27 | Full CMS implementation from scratch | Restates scope | Technical constraint; related to 3 and 86 |
| 28 | Admin dashboard for managing content | Covered in parts | Parent of 39, 111 and the CRUD pages |
| 41 or 114 | About | Lost its parent (cause 2) | The admin page for About. Not the API (54), table (69) or public page (13) |
| 126 | Initialize Frontend Repo | Looks like a chore | Implementation task. **Should be a requirement** |
| 118 | Add pages for: | Lead-in | Parent of 119-122; no requirement of its own |
| 123 | Fix UI | Too vague | Needs review; overlaps 150 |

The other six need your screen. Likely candidates: 40, 113 and the benefit lines 86-89 (rationale).

## 4. Approaches

| | Approach | Trade-off |
|---|---|---|
| A | A stronger extraction prompt | Small, but repeats cannot be guaranteed and your 97 would be replaced |
| **B (recommended)** | Keep the 97. Add a **quality check** over the saved inventory: fixed rules in code first, one or two AI calls for relations and line classes, a person decides | Never deletes or renumbers. More work |
| C | Delete and re-extract with a new design | Breaks your requirement to preserve them |

## 5. Plan (B)

One migration, `V21`, adds columns only: `requirement_checklists.line_notes` and `.findings`, `requirement_items.history`, and the new run type. No new table or service. (The orchestration plan's execution records move to `V22`.)

### Part 1: safe identity and complete line list
- Re-extraction updates rows instead of deleting them. Match by source lines, then title. One not found again is marked, never removed. Changes are kept in `history`.
- `extract.py` keeps list levels; `chunking.py` gives every line a place: requirement, list lead-in, heading, or **to review**. Nothing is invisible.
- Existing documents are re-read from the stored file; the 97 rows and their lines stay.

### Part 2: line classes
- Classes: functional, non-functional, constraint, implementation task, architecture decision, business rule, dependency, deliverable, explanation, rationale, duplicate of `REQ-nnn`, needs review.
- Code assigns headings, lead-ins and folder trees. An AI call proposes the rest, with a reason; code refuses unknown IDs; anything unsure stays **needs review**.
- You can change a class or **Make a requirement** from a line.
- "Complete" is shown only when no line needs review.

### Part 3: choices and conflicts
- New `TechnologyRules.java`: a fixed list that finds alternatives (`A / B`, `A or B`) and incompatible tools (such as Node.js libraries with a Java backend). Same answer every time.
- The AI may propose further conflicts; they need line references.
- Each becomes a flag on the requirements and one clarification question with a stable key, with choices and a labelled recommendation. Already answered ones are not asked.
- Essential ones block story generation, through the existing gate.

### Part 4: relationships
- One AI call over the whole inventory proposes: duplicate, same feature in another layer, parent and child, separate task. Each with a reason.
- You accept or reject. Accepting a duplicate keeps both rows, marks one "merged into", and keeps all source lines. Stories are written from the kept one.

### Part 5: screen
- Filters: valid, related, possible duplicates, conflicts, decisions needed, lines to review.
- Each warning explains itself and links to its lines and requirements.

Differences in what was built for Part 1:

- `V21` adds only `requirement_items.history` and `.not_found`. Later parts add their own migrations.
- Matching order: same title, then the same source lines, then a shared line with a mostly equal title (at least 0.6). Doubtful cases are left unmatched, so a requirement reworded a lot can appear twice: the old one marked **not found** and a new one.
- A line that only introduces a list is one ending in `:`, or a list item of up to three words with sub-items.
- Line counts for a document extracted earlier appear after **Extract again**, which runs the AI. The prompt is now `requirements-v2`, so that run is not reused.
- A requirement marked not found stays in analysis and stories until a person dismisses it.
- On your document the reader now finds 162 lines: 116 to be claimed, 42 headings, 4 list introductions.

## 6. Tests

- A test document with the same structure and problems as yours: nesting, the choices, Multer with Java, repeated lists, benefits.
- The same checks on your real file, run on this computer when it is present.
- Re-extraction keeps all IDs, lines, edits and decisions; no duplicate rows; reworded titles keep their ID.
- Every line has a class; an unknown ID from the AI is refused; other organization and viewer rules.
- Fixed rules are tested exactly. **AI proposals can only be judged by a real run on your document**, which uses your tokens.

## 7. Decisions needed

- **D1 Duplicates:** propose and let you decide (recommended), or merge obvious ones automatically.
- **D2 Your document:** the repository is public. Commit a made-up copy and keep your file local (recommended), or commit your file.
- **D3 Real run:** may I check Parts 2 to 4 with one real run on your document?

## 8. Limits

- "Complete" means every line is accounted for. It cannot prove the document itself is complete, or that every class is right.
- The fixed technology rules know only what is listed in them.
- Order: Part 1 first, because it protects your current inventory. One pull request per part, before orchestration Parts 2 to 5.
