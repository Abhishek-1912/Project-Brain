# Setting up the GitHub App

Coding agents reach a client's repository through one GitHub App that belongs to your Project Brain installation. Do this once.

## 1. Create the app

1. On GitHub, open **Settings → Developer settings → GitHub Apps → New GitHub App** (under your own account or your organization).
2. Name it, for example "Project Brain (yourcompany)". Homepage URL can be your company site.
3. Untick **Webhook → Active**. Project Brain asks GitHub instead of waiting for calls.
4. **Repository permissions**:
   - Contents: Read and write
   - Pull requests: Read and write
   - Commit statuses: Read and write
   - Metadata: Read-only (set automatically)
   - Actions: Read and write (only if you will use the GitHub Actions worker)
5. **Where can this GitHub App be installed?** Choose **Any account**, so clients can install it on their own repositories.
6. Create it. Note the **App ID** and the app's public link name (the "slug" in `github.com/apps/<slug>`).

## 2. Make a private key

1. On the app page, under **Private keys**, click **Generate a private key**. A `.pem` file downloads.
2. GitHub gives the key in PKCS#1 form. Java needs PKCS#8, so convert it once:

```bash
openssl pkcs8 -topk8 -nocrypt -in downloaded-key.pem -out project-brain-app.pem
```

3. Keep `project-brain-app.pem` outside the repository. Delete the downloaded file.

## 3. Give the backend the settings

In your local `.env` (never committed):

```
GITHUB_APP_ID=123456
GITHUB_APP_SLUG=project-brain-yourcompany
GITHUB_APP_PRIVATE_KEY="-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----"
APP_URL=http://localhost:5173
```

Put the whole key on one line with `\n` between its lines, or load it from the file when you start the backend.

## 4. Install it on a repository and link it

1. Create the client's **private** repository (in your account or theirs) with at least one commit on its default branch.
2. Open `https://github.com/apps/<slug>/installations/new`, pick the account, choose **Only select repositories**, and pick that one repository.
3. After installing, the browser address ends in `/installations/<number>`. That number is the **installation id**.
4. In Project Brain, open the project, then **Code and Jira**, and enter the owner, repository name and installation id.

When a repository moves to the client, have them install the app on their side, then press **Re-check** with the new owner.

## 5. Protect the default branch (recommended)

In the repository's **Settings → Branches**, add a rule for the default branch:

- Require a pull request before merging.
- Require status checks to pass, and add `project-brain/approval`.

GitHub then refuses to merge a pull request until a person has approved it in Project Brain at its current commit.

## 6. GitHub Actions workers (optional)

Use these only when the backend has an address GitHub can reach (a hosted backend or a tunnel).

1. Create a private repository of your own, for example `yourcompany/pb-workers`, and copy `worker/github-actions/worker.yml` into it as `.github/workflows/worker.yml`.
2. Build and publish the worker image to your GitHub container registry as a private package, and give the workers repository read access to it.
3. In the workers repository, add the variables `PB_BACKEND_URL` (the reachable backend address) and `PB_WORKER_IMAGE` (for example `ghcr.io/yourcompany/project-brain-worker:latest`).
4. Install the GitHub App on the workers repository too, with Actions permission, and note that installation id.
5. In `.env`: `WORKER_RUNNER=github-actions`, `GITHUB_WORKERS_REPO=yourcompany/pb-workers`, `GITHUB_WORKERS_INSTALLATION_ID=<number>`.
