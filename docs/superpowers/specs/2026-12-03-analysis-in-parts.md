# Analysis in parts

Date: 2026-12-03. Built on branch `claude/analysis-parts`. Not checked in a browser or with a real model.

## Problem

**Analyze document** sent the whole document and every requirement in one request. On Groq's free plan it was too large; Gemini replied that the model was busy, shown only as a provider error.

## What changed

- A document that fits (6,000 characters of text and of requirements) is analyzed in one request, as before.
- A larger one is split by lines, preferably at headings. Each part is analyzed and saved at once in `requirement_part_results`, so a retry starts at the first unfinished part. Changing an answer starts again.
- A final request combines them. Code merges features, users and checklist decisions (stated anywhere wins, then gap). The model writes the summary, drops gaps and questions other parts settle, and looks for conflicts.
- On a limit or a busy model, analysis, extraction and story writing wait 65 seconds and try again, up to 5 times (`app.ai.retry-wait`, `app.ai.retries`).
- A busy model (HTTP 503, and Groq 498) is reported as `PROVIDER_BUSY`.
- The message for a too-large request no longer blames approved stories.
- Story requests shorten long constraint lists to about 6,000 characters and send only the newest story titles.

## Limits

- Each part sees only its own text. The combining request sees requirement titles, not the document, so it can keep a question the document already answers.
- Conflicts are found from requirement titles only, so subtle ones can be missed.
- The part sizes assume a limit of about 8,000 tokens a minute. This has not been confirmed with a real run.
- A daily limit still stops the run after about five minutes of waiting.
- A restart during a wait fails the run; finished parts stay.
- The second AI look at new stories is not shortened; if it is too large it is skipped without warnings.
- No migration: the screen cannot say "waiting", only which part it is on.
