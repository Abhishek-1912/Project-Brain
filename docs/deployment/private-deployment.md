# Private deployment for one customer

How to run a separate copy of Project Brain for one customer company, with its own database, its own keys and its own address. Written on 2 December 2026.

This builds on [go-live.md](go-live.md) and does not repeat it. Do that guide's sections for the new copy, using the changes below. **Nothing here is automated, and nobody has followed it on a real customer yet.** Treat it as a checklist to follow slowly, and write down what is different when you do it for real.

A private copy means the customer's data never sits next to anyone else's. The cloud product keeps every customer in one database and separates them by row (ADR 0001), so a customer who needs more than that gets their own copy (ADR 0013).

## 1. What belongs to the customer

Each of these is new for this customer. None is shared with your own copy or with another customer.

| Item | Notes |
|---|---|
| Supabase project and its storage | A new Pro project in the customer's own Supabase organization if they will pay for it, otherwise yours with the customer's name on it. Go-live section 4. |
| Railway services (`backend`, `ai-service`) | Go-live section 6. One of each, always on. |
| Frontend site and domain | For example `brain.customer.com` and `brain-api.customer.com`. Go-live section 7. |
| AI provider key | The customer's own paid key and spending limits. Go-live section 5. |
| GitHub App and workers repository | The customer's own app and `pb-workers` repository. Go-live section 9. |
| Email sender | The customer's own domain in Resend. Go-live section 8. |
| Secrets | New database passwords, `AI_SERVICE_TOKEN`, `JIRA_TOKEN_KEY` and GitHub key. Never reuse yours. Go-live section 11. |

The environment variables are the same lists as go-live sections 6.3, 6.4, 7, 9.1, 9.2 and 10, with the customer's values.

## 2. Build the copy

Follow go-live sections 3 to 10 in order, with the customer's names. Stop at the end of section 6.5 and come back here before the frontend is public. Two things differ:

1. **Sign-up stays on for now.** Go-live section 4.3 turns sign-up off. For a private copy, leave **Allow new users to sign up** on until the first Owner exists (section 3 below), then turn it off.
2. **Run the role bootstrap once** (go-live section 4.2: `create_roles.sql`, then `enable_vector.sql`). It creates the `brain_migrator` and `brain_app` roles. The backend applies every migration up to the latest (`V14` today) the first time it starts.

## 3. Create the first Owner

The first Owner is a person at the customer. They sign up themselves, so you never hold their password.

1. Check that new organizations are open. In Supabase's SQL editor:

   ```sql
   select organizations_open, trial_days, max_trial_orgs_per_user from brain.platform_settings;
   ```

   `organizations_open` should be `true` (the default).
2. Send the customer the site address. They sign up with their work email and confirm it.
3. They create their organization. It starts as a `STARTER` trial, which would end in 14 days and make it read-only. Section 4 fixes that.
4. In the app, open the customer's **Members** page and add the people they want, as in any organization.

## 4. The plan for this copy

Every organization starts as a trial. A private copy normally has no plan limits, so move the customer's organization to `INTERNAL`:

1. Make the customer's administrator a platform operator for this copy. They must have opened the app once, so that a profile exists. In the SQL editor, with their user id from **Authentication → Users**:

   ```sql
   insert into brain.platform_operators (user_id, note) values ('<user id>', 'customer admin');
   ```

   There is no screen for this, on purpose: nobody can become an operator from inside the app. To remove one, delete the row.
2. The operator opens **Platform** in the app and goes to **Organizations**.
3. For the customer's organization, set the plan to `INTERNAL` and the status to `ACTIVE`. `INTERNAL` has no limits at all. Or choose a plan and add limit overrides if the customer wants limits (a limit that is present wins over the plan, and an empty value means unlimited). Every change is written to the customer's own audit log as `PLAN_CHANGED`.
4. In **Settings**, turn **Organizations open** off, so nobody else can create an organization on this copy. You can turn it on again at any time.
5. In Supabase, **Authentication → Sign In / Providers**, turn **Allow new users to sign up** off (go-live section 4.3). From now on the Owner creates every account by invitation.

You can keep the operator's rights yourself instead of giving them to the customer. If you do, you can see every organization's name, plan and counts, never their project data.

## 5. Upgrading

A private copy runs the same code as yours, on the customer's schedule.

1. Read the new release notes in `docs/status.md`. Look for new migrations.
2. Try the upgrade on a throwaway Supabase project first, with the same migrations, and fix anything that fails.
3. Back up the customer's database (section 6).
4. Merge to the branch the customer's services deploy from (`main`). Railway and Vercel redeploy, and the backend applies the new migrations to the customer's database when it starts.
5. Deploy when **Agent activity** is empty, because a restart can fail running work (go-live section 12).
6. Run the smoke test in `docs/testing/browser-acceptance.md` on the customer's site.

Never edit a migration that has been applied anywhere. A change goes in a new file.

## 6. Backup and restore

- Supabase Pro keeps daily backups for 7 days (**Database → Backups**). Check that it is on for the customer's project.
- Before every upgrade, make a manual copy as well. For example, with `pg_dump` over the Session pooler address from go-live section 4.1, saving the file on the customer's side.
- Documents are stored in the database, so a database backup holds everything. There is no separate file storage to back up today.
- To restore, create a new project, run the role bootstrap (go-live 4.2), restore the dump into it, and point the backend's database settings at it. Test a restore once on a throwaway project before you promise one.
- Rolling back code does not undo a database change.

## 7. Checklist

- [ ] New Supabase project: signing key is ECC or RSA, roles created, vector extension on, backups on.
- [ ] Customer's own passwords, tokens, AI key, GitHub App key and `JIRA_TOKEN_KEY`; none copied from another copy.
- [ ] Both Railway services: one copy each, always on, health checks pass, AI service not public.
- [ ] Frontend on the customer's domain; CORS, `APP_URL` and Supabase URLs all match it.
- [ ] Resend verified; a password reset email arrives.
- [ ] AI provider spend cap and alert set.
- [ ] First Owner signed up and created the organization.
- [ ] Organization moved to `INTERNAL` and `ACTIVE`, or given the agreed limits.
- [ ] **Organizations open** turned off, and Supabase sign-up turned off.
- [ ] Customer's administrator added as operator, if agreed.
- [ ] Written consent, retention and deletion rules agreed (go-live section 13, "Before the first client").
- [ ] Smoke test passed on the customer's site.

## 8. What is not automated

- Creating the Supabase project, the Railway services, the Vercel project, domains, DNS and email: all by hand.
- Environment variables: copied by hand, so check each one.
- Adding an operator: one line of SQL.
- Upgrades, backups and restores: by hand, with the customer's agreement.
- Deleting a customer's data: there is no delete screen for documents, projects or organizations. It is manual database work.
- Moving the Owner role to another person: not possible in the app today.
- Payments for a subscription: not built yet. Plans, trials and limits exist, and the operator moves an organization between plans by hand. Subscription payments wait for a payment account and a first customer.
- Monitoring and alerts: look at the Railway logs and usage, and the AI provider's spend, once a week.
