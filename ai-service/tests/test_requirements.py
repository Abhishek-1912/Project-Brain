from app.chunking import chunk_document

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
    assert response.json()["promptVersion"] == "requirements-v3"
    assert response.json()["chunks"][0]["lines"][0] == {
        "number": 1, "text": "# Portfolio CMS", "section": "Portfolio CMS", "claimable": False, "level": 0, "kind": "HEADING"}


def test_extracts_requirements_and_drops_line_numbers_outside_the_chunk(client, auth_headers, use_provider):
    provider = use_provider({"requirements": [requirement(lineRefs=[3, 99, 3])]})

    response = client.post("/v1/requirements/extract", json=chunk_body(), headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["result"]["requirements"] == [requirement()]
    assert "3| - POST /auth/login" in provider.calls[0]["document"]


def test_a_requirement_without_a_real_line_is_kept_and_flagged(client, auth_headers, use_provider):
    use_provider({"requirements": [requirement(lineRefs=[99])]})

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
