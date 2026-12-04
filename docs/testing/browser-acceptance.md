# Browser Acceptance Test

Use this checklist to test the whole app from the beginning, Phase 1 to Phase 8, in a real browser and in Claude Code. Run it top to bottom on a clean start. It uses made-up data only.

## Before you start

Until Phase 8 is merged, run everything from the branch folder, `.superpowers/worktrees/phase-8`.

- The branch folder has no settings file. Copy your root `.env` into it. Git ignores it there too. Never commit it or paste its values anywhere.

```bash
cp .env .superpowers/worktrees/phase-8/.env
```

- The `.env` has the AI settings.
  - Groq: `AI_PROVIDER=groq` and `GROQ_API_KEY`.
  - Gemini: `AI_PROVIDER=gemini` (or unset) and `GEMINI_API_KEY`.
  - Both need `AI_SERVICE_TOKEN`.
- Supabase has pgvector enabled (`backend/db/bootstrap/enable_vector.sql`).
- Starting the backend from this folder applies the Phase 7 and Phase 8 database changes (`V9`, `V10`) to Supabase. They cannot be edited afterwards, so start it only when the branch's review is finished.
- For Part 8: the GitHub App is set up (`docs/setup/github-app.md`), a made-up private test repository with one commit exists, local workers are ready (`docs/setup/local-worker.md`), and `JIRA_TOKEN_KEY` is set with a Jira test site and account (`docs/setup/jira.md`). Use a throwaway Jira project with two made-up tickets.
- Three services are running, each from the branch folder:
  - Backend on port 8080, started with the `local` profile (in `backend`: `./mvnw spring-boot:run -Dspring-boot.run.profiles=local`).
  - AI service on `127.0.0.1:8090`, started with only its own settings and `FASTEMBED_CACHE_PATH=$HOME/.cache/fastembed`, using `ai-service/.venv` in this folder.
  - Frontend on [http://localhost:5173](http://localhost:5173) (in `frontend`: `npm run dev`).
- You have the fake document `docs/test-data/dummy-prd.md`.
- For Part 6, Claude Code is installed on this computer.

If a step shows a rate-limit message, wait a minute and click **Try again**. Groq's free tier allows about 8,000 tokens per minute.

## Fresh start

- In the Supabase Dashboard, under **Authentication**, add three new users with **Auto Confirm User** ticked, using made-up addresses you have not used before, for example one each for **Owner**, **Member** and **Viewer**. Keep their passwords to yourself, not in this file.
- Keep **Confirm email** switched on, because invites need it.
- Create a brand-new organization in step 4. Do not reuse an old organization, project or document.
- Use a separate private browser window for each user, so you stay signed in as all three.

## Part 1: Foundation (Phase 1)

| Step | Do this | Expect |
|---|---|---|
| 1 | Open the app while signed out. | The **Sign in** page, with links to **Create account** and **Forgot password?**. |
| 2 | Sign in as the Owner with a wrong password. | An error message, and you stay on **Sign in**. |
| 3 | Sign in as the Owner with the right password. | **Create your organization**, because this user has none yet. |
| 4 | Enter an organization name and short name, then click **Create organization**. | The organization opens on **Projects** with "No projects yet" and "Your role: Owner". |
| 5 | Click **Create organization** in the menu and try the same short name again, then go back. | "That short name is already in use. Try another." Only one organization is made. |
| 6 | Look at the pages, then narrow the window to phone width. | A dark theme everywhere with readable text. There is no theme switch. The menu moves above the page, and only tables scroll sideways. |
| 7 | Click **Create project**, name it "Table booking", add a description, and save. | The project is listed as **Active**. |
| 8 | Create another project with the same name. | "A project with that name already exists." Then cancel. |
| 9 | Click **Edit** on the project, change the description, and save. | The change is saved. |
| 10 | Open the project, click **New task**, enter a title, and save without a role. Then choose **Backend**, priority **High** and a due date, and save. | First "Choose a responsible role." Then the task appears in **Backlog**. |
| 11 | Open the task, change its status to **To do**, set an assignee, and save. | The changes show in the list. The status choices do not include **In review** or **Done**. |
| 12 | Use **Filter by status** and **Filter by assignee**, then **Clear filters**. | Only matching tasks show, then all tasks again. |
| 13 | Create a task called "Delete me", open it, click **Delete task**, then **Delete permanently**. | The task is gone. |
| 14 | Create a second project, "Old project", with one task. Back on **Projects**, click **Archive** and **Archive project**, then open it. | It shows **Archived**. Its page says its tasks are read-only. There is no restore button (a known gap). |
| 15 | Open **Audit log**. | Entries for the organization, the projects (created, changed, archived) and tasks created and deleted. Ordinary task edits are not listed (a known gap). |
| 16 | Click **Sign out**, then open a project address from your history. | The **Sign in** page. Nothing from the project shows. |

## Part 2: Team and approvals (Phase 1.5)

| Step | Do this | Expect |
|---|---|---|
| 17 | As the Owner, open **Team**, click **Invite person**, enter the Member's address with access role **Member**, and click **Create invite link**. Copy the link and click **Done**. | The invite appears under **Pending invites**. |
| 18 | Create a second invite for the Viewer's address with access role **Viewer**, and copy that link. | Two pending invites. |
| 19 | In the Member's window, open the Member's link, sign in, and click **Accept invite**. If signing in does not bring you back, open the link again. | The organization opens with "Your role: Member". |
| 20 | Still as the Member, open the Viewer's link and click **Accept invite**. | "This invite isn’t valid", naming the account you are signed in with. Nothing changes. |
| 21 | In the Viewer's window, open the Viewer's link, sign in, and accept. | "Your role: Viewer". |
| 22 | As the Owner, open **Team**. Under **Job roles**, add a role called "Data", then deactivate it. | Three members, no pending invites, the six standard job roles, and **Data** shown as inactive. |
| 23 | Open the "Table booking" project, click **Project team**, and tick **Backend** for the Member. | It saves. The **Who approves** row shows **Role holder** under Backend and **Owner** under the other roles. |
| 24 | As the Member, open the Backend task and click **Submit for review**. | The task is **In review**, its history shows who submitted it, and its status cannot be changed by hand. |
| 25 | Open **My reviews** as the Member, then as the Owner. | The Member sees the task marked **Self-approval**. The Owner does not see it, because someone holds the role. |
| 26 | As the Owner, switch **Allow self-approval** off under **Team**. Open **My reviews** as both. | It leaves the Member's list. The Owner now has it, marked **Owner fallback**. |
| 27 | As the Owner, open the task, click **Reject** with no comment, then write a comment and reject. | First "Enter what needs to change." Then the task is **In progress**, with the comment in its history. |
| 28 | Switch **Allow self-approval** back on. As the Member, submit the task again and click **Approve**. | The task is **Done**, marked **Self-approved** in its history. |
| 29 | As the Member, click **Reopen**. | The task is **In progress** again. |
| 30 | Create a task with the **QA** role. As the Member, submit it. Open **My reviews** as both. | Only the Owner has it, marked **Owner fallback**. |
| 31 | As the Owner, approve it. | **Done**, with **Owner fallback** in its history. |
| 32 | As the Owner, create a **Backend** task and submit it. Open **My reviews** as the Member and approve it. | The menu shows a count, the item is marked **Role holder**, and approving makes it **Done**. |
| 33 | Submit the reopened task again, then click **Withdraw**. | It returns to **In progress**, and the history shows the withdrawal. |
| 34 | As the Viewer, open **Projects**, a project, a task, **Project team** and **Team**. | No **Create project**, **New task** or **Invite person**. The task opens read-only, the job role boxes cannot be ticked, and **Audit log** is not in the menu. |

## Part 3: Requirements and stories (Phase 2)

Sign in as the **Owner** and use the active project from Part 1.

| Step | Do this | Expect |
|---|---|---|
| 35 | Open the project and click **Requirements**. | The yellow "Use dummy data only" banner. |
| 36 | Click **Upload document**, choose `dummy-prd.md`, tick the dummy-data box, and upload. | The document page opens. Upload stays disabled until the box is ticked. |
| 37 | Click **Analyze document**. | Progress, then a summary, features, users, gaps, and risks. Quotes show **Source verified** or **Source not found in document**. Usage shows the model and "Free tier". |
| 38 | Answer one clarification question and mark another **Mark not needed**. | The answer is saved, and the other question shows **Not needed**. |
| 39 | Click **Update analysis**. | The analysis becomes Version 2. |
| 40 | Click **Generate stories**. | Story drafts appear. All are **Draft**, even though the document says "approve all stories". |
| 41 | Open one story and reject it with a comment. | The story shows **Rejected**, and the comment is in its review history. |
| 42 | Open another story, set its job role to **Backend**, and click **Approve story**. | The story shows **Approved**. |
| 43 | Click **Create 1 task**, then go back to the project's tasks. | One new task in **Backlog**. The story shows **Task created**. |
| 44 | Look for **Create tasks** again. | It is not offered, and no duplicate task appears. |

## Part 4: Architecture (Phase 3)

Part 3 must leave at least one story **Approved** or **Task created** in this project.

| Step | Do this | Expect |
|---|---|---|
| 45 | Click **Architecture**, then **Generate architecture**. | "Step 1 of 3", then 2, then 3. Then a draft and its usage with "Free tier". |
| 46 | Open the draft. | Overview, tables with columns, and endpoints. Each table and endpoint lists its stories or shows **Not linked to a story**. |
| 47 | Click **Edit data model**, change a table description, and click **Save data model**. | The new description shows on the page. |
| 48 | Reject the draft with a comment, such as "Rename the bookings table". | The version shows **Rejected**, and the comment is in review history. |
| 49 | Go back and click **Update architecture**. | A new draft that responds to the comment. The old draft stays in history. |
| 50 | Approve the new draft. | It becomes the current architecture. Any earlier approved version shows **Superseded**. |
| 51 | Click **Download Markdown** and open the file. | The overview, tables, endpoints, story names, and review history. |

## Part 5: Knowledge (Phase 4)

Parts 3 and 4 should leave this project with an uploaded document, answered questions, approved stories, and an approved architecture.

| Step | Do this | Expect |
|---|---|---|
| 52 | Go back to the project's tasks and click **Knowledge**. | The yellow banner, an **Ask this project** box with a disabled **Ask** button, and **Indexed sources**. |
| 53 | Click **Rebuild index**. | "Queued N items for indexing." Sources show **Waiting** or **Indexing**, then **Ready** within a minute, without reloading. |
| 54 | Ask each question in `docs/test-data/knowledge-questions.md` and fill in its Result table. | Questions 1 to 8 answer correctly with numbered sources that link to the document, a story, or the architecture. Questions 9 and 10 say "Not found in this project's knowledge." |
| 55 | Click **New note**, add a note with a made-up fact, such as "Pelicans nest near the harbour", and save it. | The note appears under **Notes**, and a **Note** source becomes **Ready**. |
| 56 | Ask about the note's fact. | The answer cites the note, and the link scrolls to it. |
| 57 | Edit the note to a different fact, then ask about the old fact. | The edit is saved. The old fact is no longer found once the source is **Ready** again. |
| 58 | Delete the note and confirm. | The note is gone, and asking about its fact says not found. |
| 59 | Sign in as a Member or Viewer of the same organization and open **Knowledge**. | You can ask questions and read notes, but **Rebuild index**, **New note**, **Edit**, and **Delete** are hidden. |

## Part 6: Access tokens and MCP (Phase 5)

Parts 3 to 5 should leave this project with knowledge, an approved architecture, and an active job role in the organization.

| Step | Do this | Expect |
|---|---|---|
| 60 | Click **Access tokens** in the organization menu. | The page explains what tokens are for, with **Create token**. |
| 61 | Create a token named "Claude Code", choose **Read and write** and 7 days, then click **Create token**. | The secret is shown once, with a `claude mcp add` command that contains it. After **Done**, the secret is gone and the list shows the token as **Active**. |
| 62 | Copy the command and run it in a terminal, then run `claude mcp list`. | `project-brain` is listed as connected. |
| 63 | In Claude Code, ask: "Use project-brain to list my projects." | It names this organization's projects and no others. |
| 64 | Ask it a question from `docs/test-data/knowledge-questions.md` using project-brain. | A short answer with cited sources, the same as the Knowledge tab gives. |
| 65 | Ask it to show this project's current architecture. | The approved architecture as Markdown. |
| 66 | Ask it to create a Backlog task for this project, using one of the job roles from `list_job_roles`. | The task appears in the project's Backlog in the app, created by you. |
| 67 | Create a **Read only** token, run `claude mcp remove project-brain`, add the new token with its command, and ask it to create another task. | Claude Code reports that the token is read-only, and no task is created. |
| 68 | In the app, revoke the token Claude Code is using, then ask Claude Code to list projects again. | The call fails because the token is no longer valid. The list shows **Revoked**. |

## Part 7: Agents (Phase 6)

Sign in as the **Owner**. Use Groq's free tier and dummy data. The project needs an approved story (Part 3), an approved architecture (Part 4), and an active **Backend** job role held by the Member (Part 2).

| Step | Do this | Expect |
|---|---|---|
| 69 | Open **Agents**. | Six standard agents, each with its job role, model, output and version. |
| 70 | Edit the **Backend agent**: add a line to its playbook and save. Open **History**. | The agent shows version 2, and both versions are listed. |
| 71 | Open a **Backend** task that came from a story. | Its contract is filled in with the story's criteria. |
| 72 | Create a new Backend task by hand, open it, and click **Draft contract**. Change something, then **Save contract**. | A suggestion appears in the editor, and nothing is saved until you click Save. |
| 73 | Click **Run agent**, keep the standard agent, then **Start run**. | The dialog showed the limits. The task moves to In progress, review buttons are hidden, and steps appear without a reload. |
| 74 | While it runs, open **Agent activity** and click the task name. | The run shows the agent, task, project, current step, cost so far, start time and status, and updates without a reload. The task opens from the link. When it succeeds or fails, it leaves the list. A run that needs input stays. |
| 75 | When the run ends, read the result. If it stopped instead, note the reason, and run it again after a minute. | The task is In review. Checks come first, then the criteria, plan and draft files. **Copy** and **Download** work. |
| 75a | Under **Files**, click **Download as ZIP**, and unzip the file. | A zip named `task-…-run-….zip` holds every draft file in its folders, with the same text. If a file was left out, the page names it. The button is only there when there are draft files. |
| 76 | As the **Member**, open **My reviews**. | The task is listed with the agent’s name and model, marked **Role holder**. The Owner, who pressed Run, does not have it, because someone else holds the role. |
| 77 | As the Member, reject it with a comment. Then, as the Owner, run the agent again. | The task returns to **In progress**. The new result responds to the comment. |
| 78 | As the Member, approve the new result. | The task is **Done**, with the approval in its history. |
| 79 | As the Owner, open **Usage**. | This month's tokens and cost, spend by project and by agent, and the recent runs. |
| 80 | Set the monthly token limit just above the tokens already used, then lower it below them. | A warning shows first, then "used up". |
| 81 | Try to run an agent on another task, and ask a question in **Knowledge**. | Both are refused with the budget message. Raise the limit again afterwards. |
| 82 | Sign in as the **Member** and open the organization menu, then a task with a contract. | **Agent activity** is there, **Agents** and **Usage** are not. The Member can edit the contract and press **Run agent**. |
| 83 | Sign in as the **Viewer** and open the same task and **Agent activity**. | The contract and agent results are readable. There is no **Edit contract**, **Draft contract** or **Run agent**. **Agents** and **Usage** are not in the menu. |

## Part 8: GitHub, coding agents and Jira (Phase 7)

Use the made-up test repository and Jira project only. A free model is slow and may stop on its limits; if a run ends with **Limit reached**, note it and run it again.

Before step 84, as the Owner, edit the project and untick **Code tasks need testing**, so these steps go straight to review. Part 9 switches it back on.

| Step | Do this | Expect |
|---|---|---|
| 84 | As the Owner, open the project, then **Code and Jira**. | The GitHub section shows **Install the Project Brain GitHub app** and a form. The Jira section says Jira is not connected. |
| 85 | Enter the test repository's owner, name and installation id, and link it. Then press **Re-check**. | The repository and its default branch show. Linking a public repository, or one the app is not installed on, is refused with a plain message. |
| 86 | As the Member, open the same page. | The repository is shown, with no form, **Re-check** or **Unlink**. |
| 87 | As the Owner, open **Agents**, edit the Backend agent, and look at **Can also produce**. | **Code change (pull request)** is ticked. |
| 88 | Make a task for the Backend role, open **Edit contract**, and choose **Code change (pull request)** with one small criterion, for example "Add a README section that says hello". | Code change can be chosen now that a repository is linked. In a project without one, it is greyed out with a note. |
| 89 | Press **Run agent** with the Backend agent. Open the repository on GitHub. | Within seconds a branch `pb/<task id>-<title>` with a "Start: …" commit and a **draft** pull request appear. The task shows the **Pull request** card marked **Draft**. |
| 90 | Watch the task and **Agent activity** while it runs. | Steps appear one by one, such as "wrote README.md", "committed …" with a link to the commit, and "ran test: …". Agent activity shows the latest step and a **Pull request** link. Commits appear on GitHub as they are made. |
| 91 | Start a run on a second Code change task while the first runs. | It is refused: "A coding agent is already running. Try again when it finishes." |
| 92 | When the run ends, read the result. | The task is **In review** and the pull request is ready for review. The result shows test results (failed ones first), the criteria, the summary, the changed files and **Review on GitHub**. |
| 93 | As the Member, reject it with a comment. Then, as the Owner, run the agent again. | The comment appears on the pull request, which goes back to draft. The new run works on the **same** pull request and its result responds to the comment. |
| 94 | Before approving, push a small commit to the pull request's branch on GitHub. Then, as the Member, approve. | Approval is refused: the pull request changed. After reloading, approving works and the task shows **Approved, waiting for merge**. On GitHub the commit shows the **project-brain/approval** check as passed. |
| 95 | Merge the pull request on GitHub. Wait up to two minutes. | The task becomes **Done** and the card shows **Merged**. |
| 96 | Start a coding run on another task and press **Stop agent** while it works. Sign in as the Viewer and open the task. | The run ends as stopped, its commits stay on the branch, and the task goes back. The Viewer sees the steps and the card but no **Stop agent**. |
| 97 | As the Owner, open **Integrations**. Connect the test Jira site with its account email and API token. | It shows "Connected to … as …". The token box is empty again. The Admin sees the status but no form. |
| 98 | Open the project's **Code and Jira**, link the Jira project key, and press **Import from Jira** twice. | First "Imported 2, skipped 0", then "Imported 0, skipped 2". The tickets are Backlog tasks with no job role or contract. |
| 99 | Give one imported task the Backend role and a Code change contract, run it, approve it and merge it on GitHub. | The ticket in Jira gets a "Pull request #…" link, then moves to Done. If the Jira workflow has no Done step, a comment is added and the task shows a warning with **Retry Jira**. |
| 99a | As the Owner, open **Usage**. | The coding runs show tokens, cost and **Worker time**. |

## Part 9: Testing, defects and releases (Phase 8)

Use the same made-up repository and project. The organization needs an active **QA** job role, held on the project by a second person (here the Member, called the tester), and an active QA agent and Project Manager agent. As the Owner, edit the project and tick **Code tasks need testing**.

| Step | Do this | Expect |
|---|---|---|
| 100 | As the Owner, make a Backend task with a **Code change (pull request)** contract and run the Backend agent. | When the run ends, the task is **In testing**, not In review, and the task shows **Testing**, **Round 1**, with the tested commit. |
| 101 | Open **My reviews** as the tester. | The task is under **Testing** with its round number, and the sidebar count includes it. |
| 102 | Click **Run QA agent**. Watch the task and **Agent activity**. | The run is marked **QA run**. The task stays In testing and the pull request's draft state does not change. New commits on GitHub change test files only. A refused write shows as a refused step. |
| 103 | When it ends, read the Testing section. | Automated test counts, the new commit, and test cases to try by hand. **Pass testing** is disabled with the reason shown. |
| 104 | Add a test case of your own, edit it, move it up and delete one of the agent's cases. | The list updates each time. |
| 105 | As the tester, mark one case **Fail** with a note and the others **Pass**, add a testing note, and click **Fail testing**. | The task is **In progress**. The pull request has a comment with the failed case and is a draft again. The history says the tester failed testing. |
| 106 | As the Owner, run the Backend agent again. | The result responds to the failed case. The task is In testing, **Round 2**, with the same cases reset to **Not tested**. Round 1 is listed below as Failed. |
| 107 | Push a small commit to the branch on GitHub, then at once mark the cases and click **Pass testing**. | Refused: "The pull request changed. Look at the new commits and test again." After at most two minutes the shown commit updates. |
| 108 | Mark every case and click **Pass testing**. | The task is **In review**. |
| 109 | Approve as the job role holder, then push another commit before merging. Wait up to two minutes. | The task returns to **In testing** with **Round 3**. |
| 110 | Pass testing, approve again and merge on GitHub. | The task is **Done**. |
| 111 | On the Done task click **Report defect**. Try without a severity, then choose **Critical** and fill in the steps. | A severity is required. The new defect opens, links back to the task, and the task lists it. It is in Backlog. |
| 112 | Open **Defects**. Change **State** and **Severity**. | Open defects show first, worst first. The filters work. The task list marks the defect. |
| 113 | Import a Jira **Bug** ticket with priority Highest. | It arrives as a **Critical** defect. |
| 114 | Make a text task (for example a Plan), set its **Testing** to **On**, and submit it. Pass it with hand-written cases. | It goes through In testing without a commit, then to In review and Done. |
| 115 | As the Owner, open **Releases**, create "v0.1", tick the Done tasks and **Save items**. | Only Done tasks and defects not in another release are offered. |
| 116 | Click **Draft notes**, then **Improve with AI**, edit the text and **Save notes**. | The draft lists new work, fixed defects and known issues. Replacing text asks first. **Usage** shows a **Release notes** run. |
| 117 | Open the release as the Admin, then as the Member. | The Admin can edit but has no **Sign off**. The Member can only read and download. |
| 118 | As the Owner, click **Sign off** while the critical defect is open. | The open defect is named and **Sign off anyway** is needed. Afterwards the release is locked, with its git tag and a **GitHub release** link. The tag and release exist on GitHub. |
| 119 | Open a released task and try **Reopen**, then **Delete task**. | Both are refused: "This task is in signed-off release v0.1. Report a defect instead." A defect reported from it shows **Found in** v0.1 on the Defects page. |
| 120 | Click **Download as Markdown**. | A file `release-v0.1.md` holds the notes. |
| 121 | Optional: unlink or break the repository connection, sign off another release, then restore it and click **Retry GitHub**. | The sign-off stays, the error is shown, and Retry creates the tag and release. |

## Part 10: CRM and client portal (Phase 9 part A)

Use the same organization as the Owner. You need a second browser profile (or a private window) for the client contact, with a made-up email you can confirm. The organization needs an active **Project Manager** job role.

| Step | Do this | Expect |
|---|---|---|
| 122 | Open **CRM** as the Owner, then sign in as the Member. | The Owner sees **CRM** in the menu with **Leads** and **Clients**. The Member has no CRM link. |
| 123 | Add a lead "Dummy Foods". Open it, set a contact name and email, set status **Lost** and save without a reason. | Saving is refused with "Give a reason for losing this lead." |
| 124 | Set the status back to **Contacted**, add an opportunity with a value, and log a call with a next follow-up date in the past. | The opportunity and the follow-up show. The follow-up has no edit or delete control. On **Leads** the date shows as **Overdue**. |
| 125 | Click **Convert to client** and create the client. | The client page opens with the contact, the opportunity and the follow-up. The lead shows **Won**. |
| 126 | On the client page, link the project, and add a second contact without an email. | The project is listed. **Invite** is disabled for the contact without an email. |
| 127 | Open the project. | It shows a **Client** link. The Client tab names the client. |
| 128 | On the client page click **Invite** for the first contact. Copy the link, then click **Done**. | The link is shown once and is gone after **Done**. The contact shows **Invited**. |
| 129 | In the second profile, open the link, create an account with the invited email and confirm it, open the link again and click **Accept invite**. | The address bar loses the token at once. After accepting, the portal shows only this client and the linked project with a progress bar. There is no team menu. |
| 130 | In the portal profile, change the address to `/orgs` or another project's id. | No team page or other project opens. |
| 131 | As the Project Manager, open the project's **Client** tab, click **New scope version**, write a summary and send it. | All approved stories are ticked. The version shows **Waiting for the client**. |
| 132 | In the portal, open the project, click **Ask for changes**, try to send it empty, then write a comment and send it. | Sending empty is not possible. The decision shows under **Past decisions**. **My reviews** for the Owner lists **Client decisions** with it. |
| 133 | Send a second scope version and approve it in the portal. | The Client tab marks it **Agreed scope** and shows who approved it. |
| 134 | Sign off a release of the project as the Owner and click **Send to client** on it. As the Admin, open the same release. | The Owner's release shows **Waiting for the client**. The Admin has no **Send to client** button. |
| 135 | In the portal, click **Report a problem** on the release with a comment. | The release shows **Problem reported** with the comment on the team side, and in **Client decisions**. |
| 136 | As the Owner, archive the client, then refresh the portal. Restore the client and refresh again. | While archived, the portal shows no client access. After restoring, the project is back without a new invite. |
| 137 | Click **Remove access** for the contact, then refresh the portal. | The portal shows no client access. |

## Part 11: Proposals, contracts and billing (Phase 9 part B)

Use the Owner, an Admin and a Member in the same organization. You need the client contact's second browser profile from Part 10, and a project linked to that client that already has an **approved scope version**. Online payment is not set up in part B, so the Pay button is expected to say so.

| Step | Do this | Expect |
|---|---|---|
| 138 | As the Owner open **Billing** then **Billing settings**. Fill in a legal name, address, tax id, payment instructions, a default tax label "GST" and percent 18, and save. Sign in as the Admin and open the same page. As the Member look for **Billing** in the menu. | The Owner saves. The Admin sees the values but cannot edit and has no save button. The page says "Online payment: not set up". The Member has no **Billing** link. |
| 139 | On the client's page add a billing address and tax id and save. | They stay after reloading. |
| 140 | On the client's opportunity click **Quotes and proposals**. Add a quotation with two lines (try a quantity of 2.5 and a price of 333.33) and leave the tax empty. | Totals show live while typing. After saving, tax uses the default 18 percent and the total matches. |
| 141 | Send the quotation, then click **Print**. | It gets a number like `QUO-2026-0001`, loses its Edit button, and the print page shows the seller details, lines and totals. |
| 142 | Add a proposal with scope, deliverables, a timeline phase and the quotation as pricing, send it, print it, then click **Mark accepted**. | The proposal and its quotation both show **Accepted**. The opportunity stage does not change by itself. |
| 143 | Open the project's **Client** tab, click **New contract**, choose the approved scope version, fill the three terms and add two milestones. As the Admin look for **Send to client**. As the Owner click it. | The total updates as you type and says "before tax". The Admin has no send button. The Owner's contract shows **Sent** with number 1. |
| 144 | In the portal profile open the project. Click **Ask for changes**, try to send it empty, then write a comment and send. As the Owner open **My reviews**. | Sending empty is not possible. The contract shows **Changes asked for**. **Client decisions** lists "Contract changes asked for". |
| 145 | As the Owner create a second contract with one milestone and send it. In the portal click **Accept contract**. | The contract shows **Accepted** with the contact's name. On the team side its milestone shows **Create invoice**. |
| 146 | Click **Create invoice** on the milestone, open it, **Send to client**, then open **Print**. | The invoice gets a number like `INV-2026-0001` and shows the copied seller and client details. Change the billing settings name and reload: the sent invoice keeps the old name. |
| 147 | In the portal open the project and the invoice, then click **Pay**. | The invoice shows the amount due, the payment instructions and no internal notes. **Pay** says "Online payment is not set up yet. Please use the payment instructions on the invoice." |
| 148 | As the Admin open the invoice and record a part payment by UPI, then try a payment larger than what is left. | The invoice shows **Partly paid** and the smaller amount due. The larger payment is refused with "This is more than the amount due." |
| 149 | Record the rest. Then as the Owner click **Void** on one payment with a reason. As the Admin look for **Void** and **Cancel invoice**. | The invoice shows **Paid**, then goes back to **Partly paid** with the voided payment struck through. The Admin has neither button. In the portal the voided payment is gone. |
| 150 | Create a second invoice by hand, send it, then as the Owner click **Cancel invoice** and try it once with no reason. Then try cancelling the invoice that has a live payment. | Cancelling with no reason is not possible. The unpaid invoice shows **Cancelled**. The invoice with a live payment says "Void its payments before cancelling this invoice." |
| 151 | Unlink the project from the client in the CRM and refresh the portal. Link it again. | While unlinked the portal shows no contracts or invoices for it. After linking they are back. The team still sees them throughout. |

## Part 12: Project profitability and reports (Phase 9 part C)

Use the Owner, an Admin and a Member in the same organization. You need a project linked to a client with at least one sent invoice (Part 11), and the client contact's second browser profile from Part 10. AI cost needs at least one AI run on the project, for example an analysis from Part 3.

| Step | Do this | Expect |
|---|---|---|
| 152 | As the Owner open **Reports**. As the Admin open it too. As the Member look for **Reports** in the menu and try the address `/orgs/<id>/reports`. | The Owner and the Admin see **Reports** with the **Projects** and **Months** tabs. The Member has no **Reports** link, and the address shows "Only Owners and Admins can see reports". |
| 153 | On the Reports page, with no exchange rate set yet, look at the line above the tabs, then open the project that has AI cost. | The line says "Exchange rate not set". The project's margin says "Set the exchange rate to include AI cost." while revenue and the costs you entered still show. |
| 154 | As the Admin look for the rate box, then as the Owner type a rate such as 84 and click **Save rate**. | The Admin sees no rate box. After the Owner saves, the line shows the rate, and the project's margin now appears without any other change. |
| 155 | Open the project. In **Estimates** type a developer estimate of 1000 and an infrastructure estimate of 2000 and click **Save estimates**. | The estimates stay after reloading. The empty AI estimate stays empty. |
| 156 | In **Cost entries** add a developer entry with 40 hours and a rate of 800. | While you type, **Amount** fills in as 32000.00 and cannot be edited. The entry shows "40 h × ₹800" and the **Developer** line shows **Over estimate**. |
| 157 | Add an infrastructure entry of 500 and an other entry of 250, then try to add an infrastructure entry with hours. Then try to add an entry with no amount and no hours. | The infrastructure kind offers no hours or rate fields. An entry with no amount is refused with "Give an amount, or hours and a rate." The totals and both margins update after each save. |
| 158 | Edit an entry's amount and delete another. | The table and margins follow each change. |
| 159 | Go back to **Reports**, **Projects** tab. | The project is ranked by margin on invoiced revenue with its client name, and shows revenue, cost, margin and percent. A project with only costs and no invoices shows a negative margin and no percent. |
| 160 | Cancel an invoice of that project as the Owner and look at the report again. | The cancelled invoice's amount leaves the project's revenue at once. |
| 161 | Open the **Months** tab. | Twelve months, newest first, with revenue invoiced, cost, result and received (tax included). A month with AI cost and no rate, or with invoices in another currency left out, shows "—" and the reason instead of a result. Invoices in another currency, if any, are counted under the table. |
| 162 | In the portal profile try to open `/orgs/<id>/reports`. | No report opens. |

## Part 13: Plans, limits and the platform console (Phase 10)

Use two people with separate browser profiles: yourself (the future operator) and a second user. The database change `V14` must be applied first (the backend does this when it starts from the main folder after the branch is merged). Use made-up data only.

| Step | Do this | Expect |
|---|---|---|
| 163 | Add yourself as an operator with the SQL line in `docs/deployment/private-deployment.md` (section 4), using your own user id. Reload the app and look for **Platform** in the header, then open it. | A **Platform** link appears. The console opens with **Organizations**, **Plans**, **Settings** and **Audit** tabs. |
| 164 | Sign in as the second user (not an operator). Look for **Platform** and open `/platform` by typing the address. | No **Platform** link. The page shows "Not found." |
| 165 | As the second user, create a new organization. Open its **Plan** page. | It starts on the Starter plan as a trial that ends in 14 days, and the Plan page shows each limit as "used of max". |
| 166 | As the second user, try to create another organization. | It is refused with a message that you already have a trial organization. |
| 167 | As the operator, open **Organizations**, find the second user's organization and change its **projects** limit to 2 (a limit override). Open the Plan page as the second user. | The Plan page shows "of 2" for projects. |
| 168 | As the second user, create projects until the limit. | The third project is refused with "Your plan allows 2 projects. Ask the platform owner to change your plan." The same kind of message appears for members, with the invite dialog. |
| 169 | As the operator, set that organization's status to **Suspended**. As the second user, reload. | A banner says the organization is read-only. Lists and pages still open. Creating a project, a task or an invite is refused with the read-only message. |
| 170 | As the operator, set the status back to **Active**. As the second user, reload and create a project. | The banner is gone and the change works. |
| 171 | As the operator, open **Settings** and turn **Organizations open** off. As a third user (or the second user with a fresh account), try to create an organization. Then, as the operator, create one. | The normal user is refused with "New organizations are not being opened right now." The operator can still create one. Turn the setting back on afterwards. |
| 172 | As the operator, open **Plans** and lower the monthly AI budget of the plan the organization is on. As the organization's Owner, open **Usage**. | The usage page shows the lower budget at once. Raising the plan's ceiling again brings the Owner's saved budget back, with no change on the Owner's side. |
| 173 | Open the platform **Audit** tab, then the second user's organization **Audit log**. | The platform audit lists your console actions, including opening the organization list. The organization's own audit log shows each plan change as coming from the platform. Neither shows the note you typed. |

## Part 14: Records

| Step | Do this | Expect |
|---|---|---|
| 174 | As the Owner, open the **Audit log**. | Entries for the organization, invites, job roles, projects, tasks and reviews, the upload, AI runs, story decisions, task conversion, architecture edit, rejection and approval, knowledge rebuild, questions asked, note changes, token creation and revocation, the MCP task marked as coming from MCP, agent versions, contracts saved, agent runs started and ended, tasks submitted, budget changes, the repository linked, the pull request opened, the run stopped, the approval and merge (marked as coming from GitHub), the Jira connection, the Jira project linked and the import, testing started, passed and failed, testing settings changed, defects reported, releases created, changed, signed off and published to GitHub, and leads, clients, contacts, opportunities, follow-ups, project links, portal invites and access, scope versions, releases sent to and decided by the client (client decisions marked as coming from the portal), and billing settings, quotations, proposals, contracts (sent, withdrawn, accepted or changes asked for), invoices (created, sent, cancelled), payments recorded and voided, and payment orders (online payments marked as coming from the gateway), and cost entries created, changed and deleted, project estimate changes, and exchange rate changes (with the old and new rate), and plan changes (marked as coming from the platform, with the old and new plan and status). No email address, phone number, decision comment, scope summary, billing address, tax id, payment reference, payment instructions, terms, cost entry note, subscription note, test case, release note, document, story, note, question, answer, prompt, contract, submission, token, ticket or GitHub key appears in them. |

## Part 15: Smoke test after going live

Run this on the **real** site after a deploy, following `docs/deployment/go-live.md`. Do not run Parts 1 to 14 there. It needs the code fixes in section 0 of that guide. Do it all after the first deploy; after later deploys, steps 139, 140, 144 and 148 are a quick check.

Use a separate organization called "Smoke test" and made-up data only, because there is no screen to delete an organization or a document. Create the Owner and a second person as in section 4.3 of the guide. For the coding steps, use a made-up private repository.

| Step | Do this | Expect |
|---|---|---|
| 175 | Open `https://api.yourdomain.com/actuator/health`, then `https://api.yourdomain.com/api/v1/me`. | The first shows status `UP`. The second says a valid access token is required. |
| 176 | Open `https://app.yourdomain.com/reset-password` directly, then refresh. | The page loads over HTTPS both times, with no "404". |
| 177 | While signed out, open **Create account** and try a new address. | Sign-up is refused, and no new user appears in Supabase. |
| 178 | Click **Forgot password?** for the Owner and for the second person, open each email and set a password. Sign in. | The email arrives from your domain, its link opens your domain, and sign-in works. |
| 179 | As the Owner, create the organization "Smoke test" and a project. Edit the project and untick **Code tasks need testing**. | Both save, with no error. |
| 180 | Invite the second person with access role **Member** and let them accept. On the project, open **Project team**, tick **Backend** for them, then reload. | The invite link starts with your app address. The tick is still there. |
| 181 | Open **Requirements**, upload `docs/test-data/dummy-prd.md` and click **Analyze document**. | The banner and tick box have the new wording. The analysis appears, and usage shows a Gemini model and **Paid tier**. |
| 182 | Click **Generate stories** and approve one. Open **Knowledge**, click **Rebuild index**, then ask a question about the document. | Sources become **Ready**, and the answer cites them. |
| 183 | Open **Usage**. Change the monthly limit, save and reload. | The cost is above $0, and the new limit stays. |
| 184 | Create a Backend task, save its contract with a written output, and click **Run agent**. | Steps appear without a reload, and the task reaches **In review**. |
| 185 | Open **Code and Jira** and link the made-up repository. | The repository and its default branch show. |
| 186 | Give another Backend task a small **Code change (pull request)** contract and run the agent. Open the `pb-workers` repository's **Actions** tab. | A run named `worker <run id>` starts, a draft pull request appears, and the task shows steps. The run ends with the task **In review**. |
| 187 | As the second person, approve it. Merge the pull request on GitHub and wait two minutes. | The task is **Done**. |
| 188 | Create a made-up client and contact, link the project, and invite the contact. Create that user as in section 4.3, then open the invite link in a private window. | The link starts with your app address. The contact sees only that client's project in the portal. |
| 189 | Only if you use Jira: connect it, link a made-up Jira project and press **Import from Jira**. | The tickets are imported. |
| 190 | Open **Audit log**, then both Railway logs and the AI Studio spend page. | The steps are recorded. No repeated errors, no keys in any log, and the spend is small. |

## If something goes wrong

- **"Approve at least one user story before generating the architecture":** approve a story in this project's **Requirements**, then try again.
- **Approve button missing:** another person may hold the required job role, or self-approval may be off in the organization settings.
- **An agent run fails or waits:** read the reason on the task. Groq's free tier may refuse large requests; setting `AGENT_MAX_OUTPUT_TOKENS` lower for the AI service can help.
- **A coding run fails to start:** read the reason. The worker network may be missing (`docs/setup/local-worker.md`), Docker may not be running, or the repository may need **Re-check**.
- **Pass testing or the result buttons are missing:** the person needs the **QA** job role on the project, and may not be the one who submitted the work when self-approval is off.
- **A release sign-off says items have not passed testing:** a task finished before testing existed has no record; set its **Testing** to **Off** and save, then sign off.
- **A merged pull request does not make the task Done:** wait two minutes; the backend asks GitHub every two minutes.
- **Rate limit or timeout:** wait a minute, then click **Try again**. Finished architecture steps are reused.
- **AI service unavailable:** check that the AI service is running on port 8090 and that `AI_SERVICE_TOKEN` matches for both services.
- **Claude Code can't connect:** check that the backend is running on port 8080, the token is active and not expired, and the command uses the `/mcp` address.
- **A knowledge source shows Failed:** read its message, check the AI service, then click **Rebuild index**.
- **Unrelated passages cited, or not found for a question the documents answer:** note the question. The relevance threshold may need tuning.

Write down the step number and what you saw on screen when reporting a problem.

## Part 16: Requirement inventory (requirements engine, slice 1)

Restart the backend (it applies `V15`) and the AI service. Sign in as the **Owner**, open a project, and upload a document again if it was uploaded before this change.

| Step | Do this | Expect |
|---|---|---|
| 175 | On the document page, click **Extract requirements**. | "Reading part 1 of N", then a table with IDs from REQ-001, category, source section, priority and status. |
| 176 | Compare the table with your document. | Each item in a list (for example each content type and endpoint) has its own requirement. Note anything missing. |
| 177 | Click a requirement's title. | Description, module and the source lines copied from the document. |
| 178 | Open **Lines no requirement claims**, if shown. | Only lines that state nothing to build. Note any real requirement there. |
| 179 | Edit one requirement and save, then **Dismiss** another. | Both changes show. |
| 180 | Click **Extract again**, then **Re-extract from scratch** and **Run again**. | First: "Existing requirements reused" and no AI run. After the fresh run, edited and dismissed ones stay as you left them, and numbers do not move for requirements found again. |
| 181 | If a run stops with a rate limit, wait a minute and start it again the same way. | It continues from the unfinished part. |
| 182 | As the Viewer, open the same page. | The table, with no extract, edit or dismiss buttons. |

## Part 17: Consistent analysis (Phase A)

Needs migrations V15 and V16, a restarted backend and a restarted AI service. Use a document that is already analyzed.

| # | Do | Expect |
|---|---|---|
| 183 | Answer one question and mark another **Not needed**. | Both are saved. |
| 184 | Click **Update analysis**. | The AI runs once, because a decision changed. The two decisions are still there and neither question is asked again. Only genuinely new questions are added. |
| 185 | Without changing anything, click **Update analysis** five times. | Each time: "Existing analysis reused. Nothing changed since the last run." The questions are identical and no new AI run appears in usage. |
| 186 | Click **Re-analyze from scratch**, then **Cancel**. | Nothing runs. |
| 187 | Click **Re-analyze from scratch**, then **Run again**. | The AI runs. Answers and "Not needed" stay. The page says how many new questions were added. Note any new question that repeats an old one in other words. |
| 188 | Reload the page. | Same questions, same decisions. |

## Part 18: Systematic gaps (Phase B)

Needs migrations up to V20, a restarted backend and a restarted AI service. Extract the requirement inventory first, then analyze.

| # | Do | Expect |
|---|---|---|
| 189 | Analyze a document that says nothing about backups or email. | Questions for those appear, marked with a category and **Essential** where it applies. Essential ones come first and the number still open is shown. |
| 190 | Check a decision the document states clearly, for example the backend language. | No question about it. If the model could not quote it, a "Please confirm" question appears instead. |
| 191 | Click **Re-analyze from scratch** twice. | The same gap is never listed twice. Note any pair that says the same thing in other words. |
| 192 | Where suggested answers are shown, click one. | It fills the answer box. Nothing is saved until you save. |

## Part 19: New document versions (Phase C)

| # | Do | Expect |
|---|---|---|
| 193 | Upload the same file as a new version. | It is recognised as unchanged. Nothing is reset. |
| 194 | Upload a changed file as a new version. | A change summary is shown, and the page says re-analysis is required. |
| 195 | Look at the inventory and the answered questions before re-extracting. | Affected requirements show **Source changed**; affected answers ask for confirmation and are not erased. |
| 196 | Click **Still correct** on one, edit another. | Both stop asking for confirmation. |
| 197 | Open the PDF preview of a multi-page document. | Page markers such as `[Page 2]` appear in the extracted text. |

## Part 20: Backlog, coverage and controls (slices 2 to 4)

| # | Do | Expect |
|---|---|---|
| 198 | Extract requirements, then **Generate stories**. | Stories are grouped by epic, with feature and requirement IDs. Note broad or missing ones. |
| 199 | Read the coverage panel. | Full, partial, uncovered and unresolved counts match the list. Check three requirements by hand. |
| 200 | Click **Add story**, fill it in, save. | It appears as written by a person. |
| 201 | Open a story, choose another under **Waits for**, **Save order**. Then try the reverse on the other story. | The first saves. The second is refused. |
| 202 | Open a draft with requirement IDs, **Regenerate this story**, **Replace it**. | Only that story is replaced. Progress is shown. |
| 203 | Edit one draft, then **Regenerate stories**. | The edited and hand-written stories stay. **Generation history** lists what was replaced. |
| 204 | Approve two dependent stories, create tasks, and give the second task to an agent first. | Refused until the first task is Done. |
| 205 | Generate the architecture for a document that names its technology. | The named technology is used. |

## Part 21: Order of work (orchestration plan, Part 1)

Needs a restarted backend and AI service. No new migration. Use a newly uploaded document.

| # | Do | Expect |
|---|---|---|
| 206 | Open the new document. | Four steps are shown. Requirements is ready; the others are waiting with a reason. **Analyze document** cannot be clicked. |
| 207 | Extract requirements, then analyze. | Each step turns **Done** in turn. |
| 208 | Look at the stories section while an essential question is open. | **Generate stories** cannot be clicked and says how many questions are open. |
| 209 | Answer or mark **Not needed** every essential question, including one about an unclear requirement. | That requirement shows **Extracted**. Stories can be generated. |
| 210 | Generate stories, then **Regenerate stories** with nothing changed. | "Existing stories reused." No new AI run appears in usage. |
| 211 | Click **Generate again**, **Run again**. | The AI runs. Edited, hand-written and approved stories stay. |
| 212 | Upload a changed version of the document. | Analysis and stories wait until requirements are extracted again. |

## Part 22: Safe re-extraction and every line (inventory quality plan, Part 1)

Needs a restarted backend and AI service, which applies migration `V21`. **Extract again** uses tokens.

| # | Do | Expect |
|---|---|---|
| 213 | Open a document extracted before this change. | Its requirements are unchanged. A note says the list was made before every line was counted. |
| 214 | Note a few IDs, edit one requirement and dismiss another. Click **Extract again**. | No ID is lost or reused. The edit and the dismissal stay. |
| 215 | Read the counts above the table. | All lines are split into requirements, headings, list introductions, dividers and to review. The numbers add up. |
| 216 | Look for requirements marked **Not found in the latest extraction**. | Each still shows its source. Note any that appears twice under new wording. |
| 217 | Open a requirement whose wording changed. | **Earlier wording** shows the old text. |
| 218 | Open **Lines to review**. | Lines such as the technology and database lines are listed unless a requirement claims them. |

## Part 23: Source integrity (consistency plan, step A)

Needs a restarted backend and AI service, which applies migration `V22`. Steps 219 to 223 use no AI tokens. Do not extract again before step 223.

| # | Do | Expect |
|---|---|---|
| 219 | Open the portfolio document's inventory. | **Verified source coverage** is shown (89 of 116, 76% on the 112-requirement copy). **Repairs to confirm** lists doubted sources and repeated requirements. |
| 220 | Read each source repair and check it against the document before confirming. | REQ-051, 052, 065 and 066 are offered the right line; REQ-054 is offered its earlier wording. |
| 221 | Confirm the source repairs. | Each requirement shows **Source verified** and keeps its number. **Earlier wording** shows what it was. |
| 222 | Confirm the superseded repairs. | The replaced requirements show **Superseded by** the kept number. All 112 rows remain; coverage reaches 94 of 116. |
| 223 | Click **Restore** on one superseded requirement. | It is active again. |
| 224 | Only if you accept the token cost: **Extract again**. | No number changes to a different requirement. Doubtful sources are marked **Source needs review**. |


## Part 24: Extraction quality

Needs a restarted backend and AI service. No migration. Steps 225 to 230 use no AI tokens and work on an inventory saved earlier. Do not extract again before step 231.

| # | Do | Expect |
|---|---|---|
| 225 | Open the portfolio document's inventory. | A line shows unique requirements, possible duplicates, placeholders and sources not verified. |
| 226 | Read **Repairs to confirm**. | No suggestion points the file type rule at the upload endpoint, or the home page at a table heading. The contact page is offered line 177. |
| 227 | Find the numbered "Content Type" requirements. | Each is offered **Dismiss placeholder** or **Keep it**. Nothing is dismissed before you click. |
| 228 | Read a possible duplicate and the requirements it names. | **Mark as superseded** or **Keep both**. Click **Keep both** on one you disagree with: it is not offered again. |
| 229 | Mark one real repeat as superseded, then **Restore** it. | It shows **Superseded by**, then is active again. |
| 230 | Open **Lines to review**. | Grouped as To check, In a summary section, Table headings and Notes. |
| 231 | Only if you accept the token cost: upload the document to a new project and extract. | No "Content Type 1" requirements. Short quotes such as "Java 21" are accepted. |

## Part 25: Analysis in parts

Needs a restarted backend and AI service. No migration. Every step uses AI tokens.

| # | Do | Expect |
|---|---|---|
| 232 | Click **Analyze document** on a large document. | The line reads "Analyzing part 1 of N". On a free plan it may stay on one part for a minute or more. |
| 233 | Wait for it to finish. | One analysis with a summary, features, gaps and questions. |
| 234 | If it stops with a limit or a busy model, click **Try again** later. | It starts at the first unfinished part. |
| 235 | Read the questions. | None asks about something the document states in another section. Note any that do. |

## Part 26: SRS and blueprint downloads

No migration and no AI tokens. Use a project with an extracted requirement inventory, some stories and an architecture version.

| # | Do | Expect |
|---|---|---|
| 236 | Open a requirement document and click **SRS**. | A page titled **Software Requirements Specification** with the project, the document name and version, and today's date. |
| 237 | Read sections 2 to 4. | Functional requirements are grouped by module; other types by category; dismissed requirements are missing; requirements that need clarification show their question under **Open questions**. |
| 238 | Read **Traceability**. | Each requirement shows its source lines and the stories that cover it, or **Not covered**. Rejected stories are not listed. |
| 239 | Click **Print or save as PDF** and save as PDF. | The PDF has no app menu or buttons. |
| 240 | Click **Download Markdown**. | A `.md` file downloads with the same sections. |
| 241 | Open the project's **Architecture** page and click **Blueprint**. | A page titled **Project Blueprint** with the summary, component cards, tech stack, data model cards with relations, API table, key decisions and risks. It says whether the version is approved or a draft. |
| 242 | Save the blueprint as PDF. | The cards print two to a row, and none is cut across pages. |
