# Extraction quality: causes and fixes

Date: 2026-12-02. Branch `claude/extraction-quality`. No migration.

## Causes

| Defect | Cause |
|---|---|
| Right sources flagged | A quote shorter than 8 characters was accepted only as a whole line, and a quote over two lines never |
| Wrong line suggested | Only title words were compared, and a table heading could be suggested |
| Heading accepted as a source | Nothing treated a heading differently when checking |
| "Content Type 1 to 7" | The prompt asked for one requirement per counted item, and each part is read on its own |
| Repeats | Timelines and deliverable lists are extracted like detailed sections; only equal titles merge |
| Unclear line review | Every unclaimed statement was listed the same way |

## Changes

- Source check (`SourceCheck.java`): short and multi-line quotes count on the cited lines; dashes, quotes and checkboxes are normalized; a suggestion must explain the description better and is never a table heading; a requirement citing only a heading needs review.
- Proposals a person confirms (`SourceRepairs.java`): possible duplicates for requirements that come only from a summary section; numbered placeholders. **Keep both** or **Keep it** ends a proposal.
- Extraction (`extraction_graph.py`, prompt `requirements-v4`): a LangGraph of extract, verify, correct, finish. Evidence that cannot be found is asked for once more; only a findable quote replaces it, and titles never change. A failed second call keeps the first reading. It costs one more call for a part with doubtful evidence.
- Screen: quality counts and grouped lines to review.

## Not done

- Duplicates between two detailed sections are not detected. The replacements named for a duplicate are word matches and can be poor.
- Questions are not checked against the whole document beyond the placeholder case.
- Word documents have no reliable page numbers; PDF pages are kept as before.
- A line nothing claims cannot be added as a requirement on screen.
- Evidence already saved without its quote cannot be re-verified; confirm it on screen.
- No real-model or browser check yet. The repository is public, so tests use made-up documents and the real PRD stays on this computer.
