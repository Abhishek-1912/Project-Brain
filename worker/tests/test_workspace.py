import os

import pytest

from pb_worker.workspace import PathRefused, Workspace, is_test_path


@pytest.fixture
def ws(tmp_path):
    root = tmp_path / "repo"
    (root / "src").mkdir(parents=True)
    (root / "src" / "a.ts").write_text("export const a = 1;\n")
    (root / ".git").mkdir()
    (root / ".git" / "config").write_text("[core]\n")
    return Workspace(root)


@pytest.mark.parametrize(
    "path",
    [
        "/etc/passwd",
        "../outside.txt",
        "src/../../outside.txt",
        ".git/config",
        ".git/hooks/pre-commit",
        ".github/workflows/ci.yml",
        ".GitHub/Workflows/deploy.yml",
        "",
        "src\\..\\..\\x",
    ],
)
def test_unsafe_paths_are_refused(ws, path):
    with pytest.raises(PathRefused):
        ws.safe_path(path)


def test_a_symlink_out_of_the_repository_is_refused(ws, tmp_path):
    outside = tmp_path / "outside"
    outside.mkdir()
    os.symlink(outside, ws.root / "escape")

    with pytest.raises(PathRefused):
        ws.write("escape/secret.txt", "x")
    assert not (outside / "secret.txt").exists()


def test_write_makes_folders_and_read_returns_text(ws):
    ws.write("src/auth/Login.java", "class Login {}\n")

    assert ws.read("src/auth/Login.java") == "class Login {}\n"


def test_other_workflow_files_are_allowed(ws):
    ws.write(".github/CODEOWNERS", "* @team\n")

    assert ws.read(".github/CODEOWNERS") == "* @team\n"


def test_list_files_leaves_out_git(ws):
    assert ws.list_files() == ["src/a.ts"]


def test_search_finds_lines(ws):
    hits = ws.search("const a")

    assert hits == ["src/a.ts:1:export const a = 1;"]


def test_delete_removes_a_file(ws):
    ws.delete("src/a.ts")

    assert ws.list_files() == []


def test_read_is_capped(ws):
    ws.write("big.txt", "x" * 300_000)

    assert len(ws.read("big.txt")) == 200_000


@pytest.mark.parametrize(
    "path",
    ["src/main/App.java", "src/test/../main/App.java", "pom.xml", "src/main/Testing.java", "package.json"],
)
def test_a_qa_workspace_refuses_product_files(tmp_path, path):
    root = tmp_path / "qa"
    (root / "src" / "test").mkdir(parents=True)
    ws = Workspace(root, test_only=True)
    with pytest.raises(PathRefused):
        ws.write(path, "x")
    with pytest.raises(PathRefused):
        ws.delete(path)


@pytest.mark.parametrize(
    "path",
    ["src/test/java/AppTest.java", "web/src/a.test.ts", "web/src/a.spec.tsx", "tests/test_a.py",
     "app/__tests__/a.js", "src/it/java/LoginIT.java"],
)
def test_a_qa_workspace_writes_test_files(tmp_path, path):
    ws = Workspace(tmp_path / "qa", test_only=True)
    ws.write(path, "x")
    assert ws.read(path) == "x"


def test_a_qa_workspace_still_reads_product_files(tmp_path):
    root = tmp_path / "qa"
    (root / "src").mkdir(parents=True)
    (root / "src" / "App.java").write_text("class App {}")
    assert Workspace(root, test_only=True).read("src/App.java") == "class App {}"


@pytest.mark.parametrize(
    ("path", "expected"),
    [("src/test/A.java", True), ("a.test.ts", True), ("src/main/java/com/acme/test/Util.java", False), ("src/main/A.java", False), ("test/../x", False), ("", False)],
)
def test_is_test_path_matches_the_backend_rule(path, expected):
    assert is_test_path(path) is expected
