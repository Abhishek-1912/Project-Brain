"""Splits a document into small, ordered chunks of numbered lines. No model is involved, so nothing is summarised away."""

import re

from .schemas import DocumentChunk, DocumentLine

MAX_CHUNK_CHARACTERS = 3000
MAX_LINE_CHARACTERS = 1000
_HEADING = re.compile(r"^(#{1,6})\s+(.*)$")
_LIST_ITEM = re.compile(r"^(?:[-*+•●▪◦○]\s+|\d{1,3}[.)]\s+)")
_PAGE = re.compile(r"^\[Page (\d{1,5})\]$")
MAX_LEVEL = 8
# A list item this short that has sub-items only names them.
_LABEL_WORDS = 3


def _pieces(text: str) -> list[str]:
    parts = []
    while len(text) > MAX_LINE_CHARACTERS:
        cut = text.rfind(" ", 1, MAX_LINE_CHARACTERS)
        cut = cut if cut > 0 else MAX_LINE_CHARACTERS
        parts.append(text[:cut].strip())
        text = text[cut:].strip()
    return [*parts, text] if text else parts


def _level(raw: str) -> int:
    expanded = raw.expandtabs(4)
    return min((len(expanded) - len(expanded.lstrip())) // 2, MAX_LEVEL)


def _kind(index: int, found: list[tuple[str, str, bool, int]]) -> str:
    text, _, heading, level = found[index]
    if heading:
        return "HEADING"
    if not any(character.isalnum() for character in text):
        return "DIVIDER"
    if index + 1 < len(found):
        following, _, next_heading, next_level = found[index + 1]
        item = _LIST_ITEM.match(following) is not None
        deeper = next_level > level
        if not next_heading:
            if text.endswith(":") and (item or deeper):
                return "LEAD_IN"
            own = _LIST_ITEM.sub("", text)
            if _LIST_ITEM.match(text) and item and deeper and len(own.split()) <= _LABEL_WORDS:
                return "LEAD_IN"
    return "TEXT"


def _lines(text: str) -> list[DocumentLine]:
    """Every line gets a place: a heading, a list lead-in, a divider, or text that a requirement should claim."""
    headings: list[tuple[int, str]] = []
    found: list[tuple[str, str, bool, int]] = []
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
            depth = len(heading.group(1))
            headings = [item for item in headings if item[0] < depth] + [(depth, heading.group(2).strip())]
        path = " > ".join(title for _, title in headings)[:280]
        section = f"{path} ({page})" if path and page else path or page
        for piece in _pieces(stripped):
            found.append((piece, section, heading is not None, _level(raw)))
    kinds = [_kind(index, found) for index in range(len(found))]
    return [
        DocumentLine(number=number, text=piece, section=section, level=level, kind=kind, claimable=kind == "TEXT")
        for number, ((piece, section, _, level), kind) in enumerate(zip(found, kinds), start=1)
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
