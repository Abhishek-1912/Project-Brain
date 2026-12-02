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


def test_bullets_endpoints_and_table_rows_are_claimable_and_headings_are_not():
    claimable = {line.text for line in lines(chunk_document(DOCUMENT)) if line.claimable}

    assert claimable == {
        "- Java Spring Boot service",
        "- POST /auth/login",
        "1. Create the admin user model",
        "| Page | Purpose |",
    }


def test_plain_prose_without_lists_makes_sentences_claimable():
    claimable = [line.text for line in lines(chunk_document("Users must be able to book a table.\nOK")) if line.claimable]

    assert claimable == ["Users must be able to book a table."]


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
        "ambiguous": False,
        "question": None,
        **overrides,
    }


def chunk_body():
    return {"lines": [{"number": 3, "text": "- POST /auth/login", "section": "Backend", "claimable": True}]}


def test_chunks_endpoint_needs_no_model(client, auth_headers):
    response = client.post("/v1/requirements/chunks", json={"text": DOCUMENT}, headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["promptVersion"] == "requirements-v1"
    assert response.json()["chunks"][0]["lines"][0] == {
        "number": 1, "text": "# Portfolio CMS", "section": "Portfolio CMS", "claimable": False}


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
