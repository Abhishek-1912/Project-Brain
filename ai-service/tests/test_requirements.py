import pytest

from app.chunking import chunk_document
from app.schemas import DocumentLine, ExtractRequirementsRequest
from app.requirement_extractor import extract_requirements
from app.provider import ProviderError, ProviderResult

DOCUMENT = """# Portfolio CMS
Intro text about the product.

## Backend
- Java Spring Boot service
- POST /auth/login
1. Create the admin user model

## Frontend
| Page | Purpose |
Contact form sends an email to the owner.
"""


def lines(chunks):
    return [line for chunk in chunks for line in chunk.lines]


def test_chunks_keep_every_line_in_order_with_sections():
    chunks = chunk_document(DOCUMENT)

    found = lines(chunks)
    assert [line.text for line in found] == [text.strip() for text in DOCUMENT.splitlines() if text.strip()]
    assert [line.number for line in found] == sorted(line.number for line in found)
    login = next(line for line in found if "auth/login" in line.text)
    assert login.section == "Portfolio CMS > Backend"


def test_every_line_except_headings_must_be_claimed():
    claimable = {line.text for line in lines(chunk_document(DOCUMENT)) if line.claimable}

    assert claimable == {
        "Intro text about the product.",
        "Contact form sends an email to the owner.",
        "- Java Spring Boot service",
        "- POST /auth/login",
        "1. Create the admin user model",
        "| Page | Purpose |",
    }


def test_short_lines_and_technology_lines_are_never_left_out():
    found = lines(chunk_document("Tech: Java Spring boot\n- Fix UI\n---\n| --- | --- |"))

    assert [(line.text, line.kind) for line in found] == [
        ("Tech: Java Spring boot", "TEXT"), ("- Fix UI", "TEXT"), ("---", "DIVIDER"), ("| --- | --- |", "DIVIDER")]
    assert [line.claimable for line in found] == [True, True, False, False]


def test_list_levels_are_kept_and_lines_that_only_introduce_a_list_are_named():
    text = "Add pages for:\n- About\n  - GET /about\n- Admin dashboard for managing content\n  - Edit posts"

    found = lines(chunk_document(text))

    assert [(line.text, line.level, line.kind) for line in found] == [
        ("Add pages for:", 0, "LEAD_IN"),
        ("- About", 0, "LEAD_IN"),
        ("- GET /about", 1, "TEXT"),
        ("- Admin dashboard for managing content", 0, "TEXT"),
        ("- Edit posts", 1, "TEXT"),
    ]


def test_the_model_sees_which_line_a_sub_line_belongs_to(client, auth_headers, use_provider):
    provider = use_provider({"requirements": [requirement()]})
    body = {"lines": [{"number": 2, "text": "- Auth", "level": 0, "kind": "LEAD_IN"},
                      {"number": 3, "text": "- POST /auth/login", "level": 1, "claimable": True}]}

    assert client.post("/v1/requirements/extract", json=body, headers=auth_headers).status_code == 200
    assert "2| - Auth\n3|   - POST /auth/login" in provider.calls[0]["document"]


def test_large_documents_are_split_without_losing_lines():
    text = "\n".join(f"- requirement number {index} " + "x" * 60 for index in range(300))

    chunks = chunk_document(text)

    assert len(chunks) > 3
    assert len(lines(chunks)) == 300
    assert all(sum(len(line.text) for line in chunk.lines) <= 3000 for chunk in chunks)
    assert [chunk.index for chunk in chunks] == list(range(len(chunks)))


def test_a_very_long_line_is_split_not_dropped():
    chunks = chunk_document("word " * 2000)

    assert "".join(line.text.replace(" ", "") for line in lines(chunks)) == "word" * 2000


def requirement(**overrides):
    return {
        "title": "Admin login",
        "description": "Admins sign in with JWT.",
        "category": "AUTH",
        "module": "Authentication",
        "priority": "HIGH",
        "lineRefs": [3],
        "quote": "- POST /auth/login",
        "ambiguous": False,
        "question": None,
        **overrides,
    }


def chunk_body():
    return {"lines": [{"number": 3, "text": "- POST /auth/login", "section": "Backend", "claimable": True}]}


def test_chunks_endpoint_needs_no_model(client, auth_headers):
    response = client.post("/v1/requirements/chunks", json={"text": DOCUMENT}, headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["promptVersion"] == "requirements-v4"
    assert response.json()["chunks"][0]["lines"][0] == {
        "number": 1, "text": "# Portfolio CMS", "section": "Portfolio CMS", "claimable": False, "level": 0, "kind": "HEADING"}


def test_extracts_requirements_and_drops_line_numbers_outside_the_chunk(client, auth_headers, use_provider):
    provider = use_provider({"requirements": [requirement(lineRefs=[3, 99, 3])]})

    response = client.post("/v1/requirements/extract", json=chunk_body(), headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["result"]["requirements"] == [requirement()]
    assert "3| - POST /auth/login" in provider.calls[0]["document"]


def test_a_requirement_without_a_real_line_is_kept_and_flagged(client, auth_headers, use_provider):
    # The second reply is the search for its evidence, which finds nothing.
    use_provider({"requirements": [requirement(lineRefs=[99])]}, {"fixes": []})

    item = client.post("/v1/requirements/extract", json=chunk_body(), headers=auth_headers).json()["result"]["requirements"][0]

    assert item["lineRefs"] == []
    assert item["ambiguous"] is True
    assert "source line" in item["question"]


def test_invalid_output_twice_is_reported(client, auth_headers, use_provider):
    use_provider({"requirements": "nonsense"}, {"requirements": "nonsense"})

    response = client.post("/v1/requirements/extract", json=chunk_body(), headers=auth_headers)

    assert response.json()["code"] == "INVALID_OUTPUT"


def test_page_markers_become_part_of_the_section_and_are_not_lines():
    chunks = chunk_document("[Page 1]\n# Backend\n- Login\n[Page 2]\n- Contact form")

    lines = chunks[0].lines
    assert [line.text for line in lines] == ["# Backend", "- Login", "- Contact form"]
    assert lines[1].section == "Backend (page 1)"
    assert lines[2].section == "Backend (page 2)"


class Placeholders:
    """A made-up reply that invents numbered items from a line that only gives a count."""

    name = "fake"

    def __init__(self, titles):
        self.titles = titles

    def generate_json(self, system, document, schema):
        items = [
            {
                "title": title, "description": "d", "category": "API", "module": "Api", "priority": "HIGH",
                "lineRefs": [1], "quote": "CRUD for four product types", "ambiguous": True, "question": "Which?",
            }
            for title in self.titles
        ]
        return ProviderResult(data={"requirements": items}, model="m", input_tokens=1, output_tokens=1)


@pytest.mark.parametrize(
    "titles, expected",
    [
        ([f"CRUD for product type {n}" for n in range(1, 5)], ["CRUD for product type"]),
        (["CRUD for breads", "CRUD for cakes"], ["CRUD for breads", "CRUD for cakes"]),
        (["Delivery type 1", "Delivery type 2"], ["Delivery type 1", "Delivery type 2"]),
    ],
)
def test_numbered_placeholders_from_one_line_become_one_requirement(titles, expected):
    request = ExtractRequirementsRequest(lines=[DocumentLine(number=1, text="CRUD for four product types")])

    result, _ = extract_requirements(Placeholders(titles), request)

    assert [item.title for item in result.requirements] == expected
    if len(expected) == 1:
        assert result.requirements[0].ambiguous is False
        assert result.requirements[0].question is None


class Scripted:
    """Answers each call in turn and remembers what it was asked."""

    name = "fake"

    def __init__(self, *replies):
        self.replies = list(replies)
        self.asked = []

    def generate_json(self, system, document, schema):
        self.asked.append(document)
        reply = self.replies.pop(0)
        if isinstance(reply, ProviderError):
            raise reply
        return ProviderResult(data=reply, model="m", input_tokens=10, output_tokens=5)


def one(quote, refs):
    return {
        "requirements": [
            {
                "title": "Order inbox", "description": "List orders.", "category": "API", "module": "Api",
                "priority": "HIGH", "lineRefs": refs, "quote": quote, "ambiguous": False, "question": None,
            }
        ]
    }


ORDERS = ExtractRequirementsRequest(
    lines=[DocumentLine(number=1, text="- Newsletter signup"), DocumentLine(number=2, text="- ☐ Order inbox: list")]
)


def test_found_evidence_needs_no_second_call():
    provider = Scripted(one("Order inbox: list", [2]))

    result, usage = extract_requirements(provider, ORDERS)

    assert len(provider.asked) == 1
    assert (result.requirements[0].line_refs, usage.input_tokens) == ([2], 10)


def test_missing_evidence_is_asked_for_once_and_only_a_findable_quote_replaces_it():
    fix = {"fixes": [{"item": 1, "quote": "Order inbox: list", "lineRefs": [2]}]}
    provider = Scripted(one("Show incoming orders", [1]), fix)

    result, usage = extract_requirements(provider, ORDERS)

    item = result.requirements[0]
    assert (item.title, item.quote, item.line_refs) == ("Order inbox", "Order inbox: list", [2])
    assert "Requirements to locate:\n1. Order inbox" in provider.asked[1]
    assert (usage.input_tokens, usage.output_tokens) == (20, 10)


@pytest.mark.parametrize(
    "second",
    [{"fixes": [{"item": 1, "quote": "Words that are nowhere", "lineRefs": [2]}]}, ProviderError("RATE_LIMITED")],
)
def test_a_failed_correction_keeps_the_first_reading(second):
    provider = Scripted(one("Show incoming orders", [1]), second)

    result, _ = extract_requirements(provider, ORDERS)

    assert (result.requirements[0].quote, result.requirements[0].line_refs) == ("Show incoming orders", [1])
    assert len(provider.asked) == 2
