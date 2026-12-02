STORY = {
    "title": "Admin signs in", "asA": "admin", "iWant": "to sign in", "soThat": "I can edit content",
    "acceptanceCriteria": ["Wrong password is refused"], "priority": "HIGH", "jobRole": "backend developer",
    "feature": "Login", "requirementIds": ["REQ-001", "REQ-404"],
}
BODY = {
    "module": "Authentication",
    "requirements": [{"code": "REQ-001", "title": "Login", "description": "Admins sign in", "priority": "HIGH"}],
    "constraints": ["Java Spring Boot"],
    "activeJobRoles": ["Backend Developer"],
}


def test_module_stories_keep_only_listed_requirements(client, auth_headers, use_provider):
    invented = {**STORY, "title": "Invented", "requirementIds": ["REQ-404"]}
    provider = use_provider({"epic": "Authentication", "stories": [STORY, invented]})

    response = client.post("/v1/stories/module", json=BODY, headers=auth_headers)

    stories = response.json()["result"]["stories"]
    assert [story["title"] for story in stories] == ["Admin signs in"]
    assert stories[0]["requirementIds"] == ["REQ-001"]
    assert stories[0]["jobRole"] == "Backend Developer"
    assert "Java Spring Boot" in provider.calls[0]["document"]


def test_module_stories_require_a_token(client, use_provider):
    provider = use_provider({})

    assert client.post("/v1/stories/module", json=BODY).status_code == 401
    assert provider.calls == []
