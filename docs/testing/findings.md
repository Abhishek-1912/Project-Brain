# Browser test findings

Problems found while testing on localhost. Fix them after testing, unless one blocks a step.

| # | Date | Where | Problem | Status |
|---|---|---|---|---|
| 1 | 2026-12-02 | Sidebar, short window (654px high) | The sidebar is taller than the window, so **Sign out** is cut off | Open |
| 2 | 2026-12-02 | Audit log | "Task created" entries have no task name ("Task deleted" has it) | Open |
| 3 | 2026-12-02 | Checklist | Step 5 and "Before you start" in `browser-acceptance.md` are out of date | Open |
| 4 | 2026-12-02 | Architecture | Built only from approved stories, so the document's technology choice (Java Spring Boot) was lost and Node.js was chosen | Fixed on branch `claude/requirement-inventory`: constraints and answers now reach the architecture step. Not checked with a real model |
| 5 | 2026-12-02 | Requirements, after **Upload** | No message says the upload worked. The document page opens with only the file name and **Analyze document** | Open |
| 6 | 2026-12-02 | Requirement document page | The uploaded file cannot be opened, read or downloaded. The page shows only its name (size and date appear only in the list), and the server has no endpoint to return the file or its text. Wanted: show size, upload date and who uploaded it, a preview of the text, and **Download original** | Fixed on branch `claude/document-view` (2026-12-02). Automated tests pass; not yet checked in a browser. Needs a backend restart |
| 7 | 2026-12-02 | Story generation | The portfolio document gave only five broad stories; content CRUD APIs and the contact form had none. Nothing checks stories against the document | Built on branch `claude/requirement-inventory` (inventory, coverage, AI story check). Automated tests pass; not yet repeated with the portfolio document and a real model |
