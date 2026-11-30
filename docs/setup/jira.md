# Connecting Jira

Project Brain imports a client's open Jira tickets as tasks, adds the pull request link to each ticket, and moves the ticket to Done when the task is merged.

## 1. The encryption key (once per server)

Project Brain stores the Jira API token encrypted. Make a key and put it in `.env` (never committed):

```bash
openssl rand -base64 32
```

```
JIRA_TOKEN_KEY=<the value printed>
```

Changing the key later means connecting Jira again.

## 2. A Jira account for Project Brain

Use a Jira account made for Project Brain, not a person's own account, with access only to the projects it should import. Log in as that account and create an API token at `https://id.atlassian.com/manage-profile/security/api-tokens`.

## 3. Connect and link

1. As the Owner, open **Integrations** and enter the Jira site (`https://<name>.atlassian.net`), the account email and the API token. The token is never shown again.
2. Open a project, then **Code and Jira**, and enter the Jira project key, for example `SHOP`.
3. Press **Import from Jira**. Open tickets become Backlog tasks with no job role or contract. Set those before running an agent.

If Jira does not answer, the task shows the problem and a **Retry Jira** button. Project Brain keeps working either way.
