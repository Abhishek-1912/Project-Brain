"""Splits a document into small, ordered chunks of numbered lines. No model is involved, so nothing is summarised away."""

import re

from .schemas import DocumentChunk, DocumentLine

MAX_CHUNK_CHARACTERS = 3000
MAX_LINE_CHARACTERS = 1000
_HEADING = re.compile(r"^(#{1,6})\s+(.*)$")
# Lines that almost always state something to build.
_STRUCTURED = re.compile(r"^(?:[-*+•●▪◦○]\s+|\d{1,3}[.)]\s+|\|)|\b(?:GET|POST|PUT|PATCH|DELETE)\s+/")
_PAGE = re.compile(r"^\[Page (\d{1,5})\]$")
_TABLE_RULE = re.compile(r"^\|[\s:|-]*$")


def _pieces(text: str) -> list[str]:
    parts = []
    while len(text) > MAX_LINE_CHARACTERS:
        cut = text.rfind(" ", 1, MAX_LINE_CHARACTERS)
        cut = cut if cut > 0 else MAX_LINE_CHARACTERS
        parts.append(text[:cut].strip())
        text = text[cut:].strip()
    return [*parts, text] if text else parts


def _lines(text: str) -> list[DocumentLine]:
    headings: list[tuple[int, str]] = []
    found: list[tuple[str, str, bool]] = []
    page = ""
    for raw in text.splitlines():
        stripped = raw.strip()
        if not stripped:
            continue
        marker = _PAGE.match(stripped)
        if marker:
            page = f"page {marker.group(1)}"
            continue
        heading = _HEADING.match(stripped)
        if heading:
            level = len(heading.group(1))
            headings = [item for item in headings if item[0] < level] + [(level, heading.group(2).strip())]
        path = " > ".join(title for _, title in headings)[:280]
        section = f"{path} ({page})" if path and page else path or page
        for piece in _pieces(stripped):
            found.append((piece, section, heading is not None))
    structured = [not head and bool(_STRUCTURED.search(piece)) and not _TABLE_RULE.match(piece) for piece, _, head in found]
    if not any(structured):
        # A document written as prose: treat every sentence-like line as something to account for.
        structured = [not head and len(piece.split()) >= 4 for piece, _, head in found]
    return [
        DocumentLine(number=number, text=piece, section=section, claimable=claimable)
        for number, ((piece, section, _), claimable) in enumerate(zip(found, structured), start=1)
    ]


def chunk_document(text: str) -> list[DocumentChunk]:
    groups: list[list[DocumentLine]] = []
    current: list[DocumentLine] = []
    size = 0
    for line in _lines(text):
        # Start at a heading once the chunk is half full, so a section is less often cut in two.
        new_section = line.text.startswith("#") and size > MAX_CHUNK_CHARACTERS // 2
        if current and (new_section or size + len(line.text) > MAX_CHUNK_CHARACTERS):
            groups.append(current)
            current, size = [], 0
        current.append(line)
        size += len(line.text)
    if current:
        groups.append(current)
    return [DocumentChunk(index=index, lines=lines) for index, lines in enumerate(groups)]
