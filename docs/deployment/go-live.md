# Going live

How to move Project Brain from your laptop to real use: your own project first, then one friendly client. Follow the sections in order.

Written on 1 December 2026. **Nobody has run these steps on real hosts yet.** Screen names, prices and limits change, so check them as you go.

## 0. Fix these in the code first

The app is not ready to deploy as it stands. Ask Claude Code to make these changes in one small pull request, with tests, and merge it before section 5.

| # | Change | Why |
|---|---|---|
| 1 | In `SecurityConfig.java`, add `PUT` to the allowed CORS methods. | Confirmed: the browser's check for a `PUT` request is refused (403). Saving task contracts, project job roles, the budget, release items, test results, the repository link and Jira settings fails. |
| 2 | Change the upload screen's "dummy data only" banner and tick box into wording for real documents (for example, "I have permission to process this document"). | Upload is blocked until the box is ticked, and today the box says the file has no client or personal information. The banner also says a free AI tier is used. **Upload no real document before this change.** |
| 3 | In `application.properties`, give the Gemini models their paid prices and set `billing-tier=PAID`: Gemini 3.8 Flash `1.50` in and `7.50` out, Gemini 3.5 Flash-Lite `0.30` in and `2.50` out (US$ per million tokens). | All prices are `0` today, so the app records every call as free and the dollar budget never stops anything. |
| 4 | Let anyone call `/actuator/health` (health only). | Confirmed: it answers 401, so a host health check fails and the deploy is marked as failed. |
| 5 | Add `backend/Dockerfile`, `ai-service/Dockerfile` (section 6) and `frontend/vercel.json` (section 7). | Only the coding worker has a Dockerfile. Without `vercel.json`, opening or refreshing a page such as `/reset-password` gives "404". |

## 1. What is dummy today and what replaces it

| Today (laptop) | For real use |
|---|---|
| Test Supabase project | A new Supabase project on the Pro plan. Keep the test one for dummy data. |
| Backend and AI service run by hand | Two Railway services that stay on |
| Frontend on `localhost:5173` | Vercel, on `app.yourdomain.com` |
| Backend on `localhost:8080` | `api.yourdomain.com` |
| Free Groq or Gemini keys | A paid Gemini key with spending limits |
| Dummy documents | Real documents, after fix 2 and the client's written consent |
| Coding worker in local Docker | Coding worker on GitHub Actions |
| Test GitHub App and made-up repository | A company GitHub App and real repositories |
| Supabase's built-in email, users made by hand with made-up addresses | Resend email from your domain, real people |
| `.env` file on the laptop | Settings stored in each host |
| Jira test site, or none | The real Jira site, or none (optional) |

## 2. Monthly cost

Approximate, at about ₹93 to US$1, before tax and card fees. Check each price page before you pay.

| Item | US$ a month | ₹ a month |
|---|---|---|
| Supabase Pro, one project | 25 | 2,300 |
| Railway, two services (Hobby, $5 minimum, billed by use; an estimate) | 12–22 | 1,100–2,000 |
| Gemini API, light use by a small team (an estimate) | 3–10 | 300–900 |
| Domain (about ₹1,000 a year) | 1 | 100 |
| Resend, GitHub Free, Jira Free | 0 | 0 |
| **Total with a free frontend host** | **41–58** | **about 3,800–5,400** |
| Vercel Pro, one person | 20 | 1,900 |
| **Total with Vercel Pro** | **61–78** | **about 5,700–7,300** |

Vercel's free Hobby plan is for non-commercial use only, so business use needs Pro. That takes you above ₹4,000–5,000 a month. To stay inside it, host the frontend on a free plan that allows business use, such as Cloudflare Pages (read its terms first; see section 7).

Gemini 3.8 Flash costs $0.75 in and $3.75 out per million tokens until 31 December 2026, and twice that from 1 January 2027. Fix 3 uses the 2027 price.

## 3. Accounts and domain

1. Use a password manager. Turn on two-factor sign-in on GitHub, Google, Supabase, Railway, Vercel, Resend and your domain seller.
2. Buy a domain. This guide uses `app.yourdomain.com` for the frontend and `api.yourdomain.com` for the backend. Replace `yourdomain.com` everywhere.
3. Choose one region for the database and the services. Singapore is available on Supabase and Railway and is close to India.

## 4. Supabase: the real database

### 4.1 Create the project

1. In Supabase, create a **new organization** on the **Pro** plan, for real data only. Leave the test project in its Free organization (a second project in a Pro organization adds about $10 a month).
2. Create a project in it, in the Singapore region. Save the database password.
3. **Project Settings → JWT Keys**: the current signing key must be **ECC (P-256)** or **RSA**. The backend refuses the old shared secret (HS256). New projects are normally right already.
4. Copy the **Project URL** and the **publishable key** (`sb_publishable_…`). Project Brain does not use the secret key.
5. Click **Connect** and choose **Session pooler**. Note the host (`…pooler.supabase.com`), port `5432` and your project ref. Do not use the direct connection (it needs IPv6) or the transaction pooler (port 6543).

### 4.2 Prepare the database (once)

On your Mac, from the repository's main folder. Make two new strong passwords in your password manager first, one for `brain_migrator` (changes tables) and one for `brain_app` (runs the app). Use letters and numbers only.

```bash
brew install libpq
```

```bash
export PSQL="$(brew --prefix libpq)/bin/psql"
export ADMIN_URL="postgresql://postgres.<project-ref>@<pooler-host>:5432/postgres?sslmode=require"
read -rs "MIG?New brain_migrator password: "; echo
read -rs "APP?New brain_app password: "; echo
```

Each of the next two commands asks for the database password from step 2.

```bash
"$PSQL" "$ADMIN_URL" -v ON_ERROR_STOP=1 -v migrator_password="$MIG" -v app_password="$APP" -f backend/db/bootstrap/create_roles.sql
```

```bash
"$PSQL" "$ADMIN_URL" -v ON_ERROR_STOP=1 -f backend/db/bootstrap/enable_vector.sql
```

```bash
unset MIG APP ADMIN_URL
```

Running `create_roles.sql` again does not change an existing password.

You do not run the table changes yourself. The backend applies migrations `V1` to the latest (`V11` today) when it first starts. `V9` to `V11` have never run on any Supabase project, so first start your local backend once against the **test** project and fix anything that fails.

### 4.3 Lock down sign-up

1. **Authentication → Sign In / Providers**: keep **Confirm email** on (invites need it). Turn **Allow new users to sign up** off.
2. Create each person yourself: **Authentication → Users → Add user → Create new user**, tick **Auto Confirm User**, and set a long random password. They choose their own with **Forgot password?** (after section 8). Then send them the team or client portal invite link from the app.
3. Do not add the `brain` schema to the Data API's exposed schemas.

Why: while sign-up is open, any stranger can make an account and an organization, spend your AI money, and try to claim a GitHub installation (a known gap).

## 5. Gemini: the paid key

1. In Google Cloud Console, create a project just for real use.
2. In [Google AI Studio](https://aistudio.google.com), create an API key in that project. Do not reuse your free key.
3. Set up billing in AI Studio (**Billing**). New accounts may have to pay in advance. If the balance reaches zero, every call stops until you add money.
4. Hard limit: in AI Studio open **Spend**, then **Monthly spend cap**, and set, for example, $15. Google calls this experimental and it can lag by some minutes.
5. Alert: in Google Cloud Console open **Billing → Budgets & alerts → Create budget**. Pick this project, enter a monthly amount (for example ₹1,500), keep alerts at 50%, 90% and 100%, and send them by email. An alert does not stop spending.
6. The app's own limit: as the Owner, open **Usage**. Each organization starts at $5 and 2,000,000 tokens a month, warns at 80%, and refuses new AI work at 100%. It checks before work starts, so work already running can pass it slightly. The dollar limit works only after fix 3.

On the paid tier, Google says your content is not used to improve its products.

Keep `GEMINI_MODEL` to a model listed in `application.properties`, or its cost is recorded as $0. Use `AI_PROVIDER=gemini` on both services.

## 6. Backend and AI service on Railway

### 6.1 The two files (fix 5)

`backend/Dockerfile`:

```dockerfile
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B -q -Dmaven.test.skip=true package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/backend-*.jar app.jar
RUN useradd --create-home app
USER app
CMD ["java", "-jar", "app.jar"]
```

`ai-service/Dockerfile` (it downloads the search model while building, so restarts do not):

```dockerfile
FROM python:3.12-slim
WORKDIR /app
COPY pyproject.toml .
COPY app app
RUN pip install --no-cache-dir .
ENV FASTEMBED_CACHE_PATH=/app/models
RUN python -c "from fastembed import TextEmbedding; TextEmbedding('BAAI/bge-small-en-v1.5')"
RUN useradd --create-home app && chown -R app /app/models
USER app
CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8090}"]
```

These two files have not been built yet. The Python packages have no locked versions, so a later build can pick up newer ones.

### 6.2 Create the services

1. In Railway, **New Project → Deploy from GitHub repo**, and pick your repository. Add the same repository a second time. Name the services `backend` and `ai-service`.
2. For each service, in **Settings**:

| Setting | `backend` | `ai-service` |
|---|---|---|
| Source → Root Directory | `backend` | `ai-service` |
| Watch Paths (redeploy only when these change) | `/backend/**` | `/ai-service/**` |
| Region | Singapore | Singapore |
| Custom Start Command | leave empty (`java -jar app.jar`) | leave empty (`uvicorn`, from the Dockerfile) |
| Healthcheck Path | `/actuator/health` (needs fix 4) | `/health` |
| Memory limit (a starting guess) | 1 GB | 1 GB |
| Replicas | 1 | 1 |
| Serverless / app sleeping | off | off |
| Public domain | `api.yourdomain.com`, port 8080 | **none** |

**Keep exactly one copy of each, always on.** Run recovery, the merge watcher and rate limits expect a single backend. If a service restarts for lack of memory, raise its limit.

3. For the custom domain: `backend` → **Settings → Networking → Custom Domain**, then add the DNS records Railway shows at your domain seller.

### 6.3 `backend` settings

Paste into **Variables → Raw Editor**. Do not set `SPRING_PROFILES_ACTIVE`.

```
PORT=8080
JAVA_TOOL_OPTIONS=-Xms128m -Xmx512m
SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5

SUPABASE_URL=https://<project-ref>.supabase.co
DB_APP_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require
DB_APP_USER=brain_app.<project-ref>
DB_APP_PASSWORD=<brain_app password>
DB_MIGRATOR_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require
DB_MIGRATOR_USER=brain_migrator.<project-ref>
DB_MIGRATOR_PASSWORD=<brain_migrator password>

APP_CORS_ALLOWED_ORIGINS=https://app.yourdomain.com
APP_URL=https://app.yourdomain.com

AI_PROVIDER=gemini
AI_SERVICE_URL=http://ai-service.railway.internal:8090
AI_SERVICE_TOKEN=<new random value>
AGENT_MCP_URL=http://backend.railway.internal:8080/mcp
```

- Make the token with `openssl rand -hex 32`.
- Check each service's private address under **Settings → Networking**; use what Railway shows.
- Addresses in `APP_CORS_ALLOWED_ORIGINS` have no `/` at the end. Separate several with commas.
- The GitHub and Jira settings come in sections 9 and 10. The `WORKER_IMAGE`, `WORKER_NETWORK`, `WORKER_PROXY_URL` and `WORKER_BACKEND_URL` settings are for local Docker only.

### 6.4 `ai-service` settings

Give it these and nothing else:

```
PORT=8090
AI_PROVIDER=gemini
GEMINI_API_KEY=<paid key>
GEMINI_MODEL=gemini-3.8-flash
AI_SERVICE_TOKEN=<same value as the backend>
```

The two services talk over Railway's private network. If the backend cannot reach the AI service, check that your Railway environment is newer than 16 October 2025 (older ones use IPv6 only, and the start command above listens on IPv4).

### 6.5 Check it

1. Both deployments show as successful.
2. The backend log shows the migrations applied. In Supabase's SQL editor, every row here should be `true`:

```sql
select version, success from brain.flyway_schema_history order by installed_rank;
```

3. Opening `https://api.yourdomain.com/api/v1/me` shows an "Unauthorized" message. That is correct: the backend is up.

### 6.6 Render instead of Railway

It also works. Make the backend a **Web Service** and the AI service a **Private Service**, both from their Dockerfiles, with the same root directories and settings. Set the web service's health check path to `/actuator/health`. Point `AI_SERVICE_URL` and `AGENT_MCP_URL` at Render's internal addresses. Do not use the free tier, which sleeps. Starter is $7 (512 MB, likely too small for the backend) and Standard is $25 (2 GB) per service, so it usually costs more.

## 7. Frontend on Vercel

1. Add `frontend/vercel.json` (fix 5):

```json
{
  "rewrites": [{ "source": "/(.*)", "destination": "/index.html" }]
}
```

2. In Vercel, **Add New → Project**, import the repository. Set **Root Directory** to `frontend` and **Framework Preset** to **Vite** (build `npm run build`, output `dist`).
3. **Settings → Environment Variables**, for **Production** only:

```
VITE_SUPABASE_URL=https://<project-ref>.supabase.co
VITE_SUPABASE_PUBLISHABLE_KEY=sb_publishable_…
VITE_API_BASE_URL=https://api.yourdomain.com
```

4. Deploy. Then **Settings → Domains**, add `app.yourdomain.com`, and add the DNS record it shows.
5. Check that `APP_CORS_ALLOWED_ORIGINS` on the backend is exactly `https://app.yourdomain.com`.

These values are built into the site, so redeploy after changing one. Preview deployments will not reach the backend, because CORS allows only your domain.

**Cloudflare Pages instead:** same root folder, build command, output folder and three variables. It serves `index.html` for unknown paths by itself, as long as there is no `404.html`, so `vercel.json` is not needed. If the build fails on an old Node version, set `NODE_VERSION=24`.

## 8. Email and sign-in addresses

1. In Resend, **Domains → Add Domain**, add the DNS records it shows, and wait for **Verified**.
2. **API Keys → Create API Key**, with sending access only.
3. In Supabase, **Authentication → Emails → SMTP Settings**, turn on custom SMTP:

| Field | Value |
|---|---|
| Sender email | `no-reply@yourdomain.com` |
| Sender name | `Project Brain` |
| Host | `smtp.resend.com` |
| Port | `465` |
| Username | `resend` |
| Password | the Resend API key |

4. **Authentication → URL Configuration**: set **Site URL** to `https://app.yourdomain.com`, and add `https://app.yourdomain.com/reset-password` under **Redirect URLs**.
5. If emails are refused for sending too often, see **Authentication → Rate Limits**. Resend's free plan allows 100 emails a day and 3,000 a month.

Supabase sends only account emails. Project Brain itself sends none: you copy invite links and send them yourself.

## 9. GitHub App and coding workers

### 9.1 The company GitHub App

1. Create a GitHub organization for your company (or use your own account).
2. Follow steps 1 and 2 of [the GitHub App guide](../setup/github-app.md) to make a **new** app there, with **Actions: Read and write**. Do not reuse your test app or its key.
3. Add to the `backend` variables (paste the whole converted key, on one line with `\n` or as a multi-line value):

```
GITHUB_APP_ID=<number>
GITHUB_APP_SLUG=<slug>
GITHUB_APP_PRIVATE_KEY=<contents of the converted .pem>
```

### 9.2 The workers repository

1. Create a **private** repository, for example `pb-workers`, with a README so that the `main` branch exists.
2. Copy `worker/github-actions/worker.yml` into it as `.github/workflows/worker.yml`.
3. Add `.github/workflows/build-image.yml`. It builds the worker image on GitHub. (An image built on an M1 Mac is the wrong processor type for GitHub's machines.) Use your names, all in lower case in the image address:

```yaml
name: build-image
on:
  workflow_dispatch:
permissions:
  contents: read
  packages: write
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          repository: <owner>/Project-Brain
      - uses: docker/login-action@v3
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
      - run: |
          docker build -t ghcr.io/<owner-in-lower-case>/project-brain-worker:latest worker
          docker push ghcr.io/<owner-in-lower-case>/project-brain-worker:latest
```

4. In `pb-workers`, **Actions → build-image → Run workflow**. Run it again whenever the `worker/` folder changes.
5. Open the new package's **Package settings**. It should be **Private**, and **Manage Actions access** should list `pb-workers` with at least Read.
6. In `pb-workers`, **Settings → Secrets and variables → Actions → Variables**:

| Variable | Value |
|---|---|
| `PB_BACKEND_URL` | `https://api.yourdomain.com` |
| `PB_WORKER_IMAGE` | `ghcr.io/<owner-in-lower-case>/project-brain-worker:latest` |

7. Install your GitHub App on `pb-workers` (**Only select repositories**). The number at the end of the address after installing is the installation id.
8. Add to the `backend` variables and let it redeploy:

```
WORKER_RUNNER=github-actions
GITHUB_WORKERS_REPO=<owner>/pb-workers
GITHUB_WORKERS_INSTALLATION_ID=<number>
```

### 9.3 How the worker reaches the backend

The backend starts the workflow and passes only a run id and a one-time ticket. The worker calls your public `https://api.yourdomain.com`, swaps the ticket for short-lived access to that one run, and reports back. So the backend must be public on HTTPS.

Know these before the first run:

- The ticket lasts two minutes. If GitHub is slow to start the machine and download the image, the run fails. If that keeps happening, ask for the limit to be raised.
- Unlike the local worker, a GitHub worker has **open internet access** while it runs the project's code. Use repositories you trust, and tell the client.
- GitHub Free includes about 2,000 Actions minutes a month for private repositories.

### 9.4 Real project repositories

1. Install the app on the repository, then link it in Project Brain under **Code and Jira** ([step 4 of the guide](../setup/github-app.md)). A client installs it on their own repository, and GitHub will list every permission the app has, including Actions.
2. Protect the default branch and require `project-brain/approval` ([step 5](../setup/github-app.md)). On private repositories GitHub enforces this only on paid plans (Pro or Team). Without it, nothing stops a merge that was not approved.

## 10. Jira (optional)

Skip this if you do not use Jira. Otherwise make a **new** key with `openssl rand -base64 32`, add it to the `backend` variables as `JIRA_TOKEN_KEY`, keep a copy in your password manager, and follow steps 2 and 3 of [the Jira guide](../setup/jira.md). If the key changes, connect Jira again.

## 11. Keys and safety

- Keys go only in host settings (Railway, Vercel, Supabase, GitHub) and your password manager. Never in code, commits, chats or screenshots. The repository is public.
- The frontend gets only the three `VITE_` values. Anyone can read them, so only the Supabase **publishable** key belongs there. Never put a database password, secret key or AI key in a `VITE_` setting.
- Give each service only what it needs: the Gemini key goes to the AI service, database passwords to the backend.
- Make new values for real use: database passwords, `AI_SERVICE_TOKEN`, Gemini key, GitHub App key, `JIRA_TOKEN_KEY`.
- Keep test and real apart. Your laptop's `.env` keeps pointing at the **test** project. Never point a local backend at the real database: it would mark live runs as failed and run its own watchers on real data.
- After saving the GitHub key, delete the `.pem` files from Downloads.
- If a key leaks, revoke it at its provider first, then put a new one in the host.

## 12. Running it

- Merging to `main` redeploys the services, and the backend applies new migrations to the **real** database when it starts. Try each migration on the test project first. Never edit one that has been applied.
- Deploy when **Agent activity** is empty, because a restart can fail running work.
- Supabase Pro keeps daily backups for 7 days (**Database → Backups**). Rolling back code does not undo a database change.
- Look at Railway logs, Railway usage and AI Studio spend once a week.

## 13. Final checklist

Before your own project:

- [ ] The five fixes in section 0 are merged and all tests pass.
- [ ] The browser tests in [browser-acceptance.md](../testing/browser-acceptance.md) have been run on the **test** setup. Parts 5 to 10 are not recorded as done.
- [ ] One full coding run has worked on a made-up repository. None has run against real GitHub or a real model yet.
- [ ] New Supabase Pro project: signing key correct, all migrations applied, sign-up off, **Confirm email** on.
- [ ] Both Railway services: one copy each, always on, health checks passing, AI service not public.
- [ ] Frontend on your domain; CORS, `APP_URL` and Supabase URLs match it.
- [ ] Resend verified and a password email arrives.
- [ ] Gemini spend cap, budget alert and the app's budget are set.
- [ ] Two-factor sign-in on every account; no keys in the repository.

Before the first client, also:

- [ ] Written consent: what you store (documents are kept in the database), which companies process it (Supabase, Railway, Google, GitHub, Resend, the frontend host, and Jira if used), where, and that AI agents read it and write code.
- [ ] A rule for how long you keep their data and how you delete it. There is **no delete screen** for documents, projects or organizations; deleting them is manual database work, so plan how before you promise it.
- [ ] They know the limits in the "Known gaps" list of [status.md](../status.md). Answers from project knowledge have not been checked at real-world volume.
- [ ] You have used it for your own project for a while without surprises.

Last step:

- [ ] Run **Part 12, Smoke test after going live**, in [browser-acceptance.md](../testing/browser-acceptance.md), on the real site.
