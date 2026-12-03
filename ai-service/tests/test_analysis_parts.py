import json

from app.analysis_parts import PART_CHARACTERS, split_document
from app.checklist import BY_ID
from app.schemas import RequirementSummary

SECTION = "## Section {n}\n\n" + "- The system keeps record number {n} for every visitor who sends a message.\n" * 60
LARGE = "# Made-up booking system\n\n" + "\n".join(SECTION.format(n=n) for n in range(1, 5))


def decisions(**verdicts):
    made = []
    for item in BY_ID:
        verdict = verdicts.get(item, "NOT_APPLICABLE")
        made.append(
            {
                "item": item,
                "verdict": verdict,
                "reason": f"{item} {verdict}",
                "sourceQuote": "quote" if verdict == "STATED" else None,
                "question": f"{item}?" if verdict == "GAP" else None,
                "choices": [],
            }
        )
    return made


def part(summary, feature, **verdicts):
    return {
        "summary": summary,
        "features": [{"text": feature, "sourceQuote": None}],
        "users": [],
        "gaps": [{"text": f"Gap from {summary}", "sourceQuote": None}],
        "risks": [],
        "questions": [],
        "decisions": decisions(**verdicts),
        "conflicts": [],
    }


def test_a_small_document_stays_whole():
    assert split_document("Users can book a table", []) == []


def test_a_large_document_is_split_without_losing_lines():
    parts = split_document(LARGE, [])

    assert len(parts) > 1
    assert all(len(text) <= PART_CHARACTERS + 100 for text in parts)
    joined = "\n".join(parts)
    assert joined.count("record number") == 240
    assert all(f"## Section {n}" in joined for n in range(1, 5))


def test_many_requirements_alone_need_the_combining_step():
    many = [RequirementSummary(code=f"REQ-{n:03}", title="Show the page " * 3, description="x" * 150) for n in range(60)]

    assert split_document("Short document", many) == ["Short document"]


def test_parts_endpoint_names_its_version(client, auth_headers):
    response = client.post("/v1/analyze/parts", json={"text": LARGE}, headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["promptVersion"] == "analysis-parts-v1"
    assert len(response.json()["parts"]) > 1


def test_one_part_is_told_it_is_only_a_part(client, auth_headers, use_provider):
    provider = use_provider(part("A", "Booking"))

    response = client.post("/v1/analyze/part", json={"text": "Booking", "part": 2, "total": 3}, headers=auth_headers)

    assert response.status_code == 200
    assert "part 2 of 3" in provider.calls[0]["system"]


def test_combining_keeps_stated_decisions_and_every_feature(client, auth_headers, use_provider):
    provider = use_provider(
        {
            "summary": "Whole project",
            "gaps": [],
            "risks": [],
            "questions": [],
            "conflicts": [{"first": "REQ-001", "second": "REQ-009", "question": "?", "reason": "unknown code"}],
        }
    )
    body = {
        "parts": [part("A", "Booking", DATABASE="GAP", EMAIL="GAP"), part("B", "Payments", DATABASE="STATED")],
        "requirements": [{"code": "REQ-001", "title": "Book a table"}],
    }

    response = client.post("/v1/analyze/combine", json=body, headers=auth_headers)

    assert response.status_code == 200
    result = response.json()["result"]
    verdicts = {item["item"]: item["verdict"] for item in result["decisions"]}
    assert (verdicts["DATABASE"], verdicts["EMAIL"], verdicts["SEO"]) == ("STATED", "GAP", "NOT_APPLICABLE")
    assert [item["text"] for item in result["features"]] == ["Booking", "Payments"]
    assert result["conflicts"] == []
    sent = json.loads(provider.calls[0]["document"])
    assert sent["requirements"] == ["REQ-001 Book a table"]
    assert sent["candidateGaps"] == ["Gap from A", "Gap from B"]
