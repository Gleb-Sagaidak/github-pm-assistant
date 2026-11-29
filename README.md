# GitHub PM Assistant

LLM agents that help a team lead manage the issues of their GitHub repositories. An agent reads issues, comments
and (optionally) a Projects v2 board, and *proposes* changes such as labels and assignees. Nothing is written to
GitHub until the team lead approves the proposal. Built as a semester project at CTU in Prague.

## Repository layout

| Path | Content |
|---|---|
| `backend/` | Spring Boot application (Java 21, Postgres, Flyway) |
| `frontend/` | Web UI (not started yet) |
| `eval/` | Evaluation scenarios |
| `docs/architecture/` | C4 diagrams (PlantUML sources and SVG) |
| `docker-compose.yml` | Postgres for local development |

## Running it

Requirements: JDK 21, Docker (for Postgres, and for Testcontainers in the tests) and a GitHub App.

1. Copy `.env.example` to `.env` and fill it in. The file stays outside git. Secrets, the App's private key
   (PKCS#8 PEM) and the LLM settings are described there.
2. Start the database: `docker compose up -d`
3. Start the application, from `backend/`: `./mvnw spring-boot:run`
4. Run all tests, from `backend/`: `./mvnw verify`

The LLM is any OpenAI-compatible server (OpenAI itself, or a local one such as Ollama); see `LLM_*` in
`.env.example`.

### GitHub App settings the onboarding relies on

* *Where can this GitHub App be installed*: any account.
* *Callback URL*: `http://localhost:8080/login/oauth2/code/github` (sign-in).
* *Setup URL*: `http://localhost:8080/github/setup`. *Request user authorization (OAuth) during installation* must be
  **off**, otherwise GitHub does not use the Setup URL.
* `GITHUB_APP_SLUG` is the short name of the App (`my-app`), as in `https://github.com/apps/my-app`.
* *Repository permissions*: **Issues: read and write** (read to triage; write only for carrying out a proposal
  that a person approved, with a token of its own that nothing else uses), *Metadata: read*.

## Workspaces and onboarding

A **workspace** belongs to the team lead who created it. It holds one GitHub App installation (one account), one
or more repositories of that account, and optionally one Projects v2 board. A repository is in at most one
workspace. Nobody but the owner can see a workspace; asking for somebody else's answers `404`, exactly as for one
that does not exist.

How a team lead connects (the web UI for these steps comes later; the API is ready):

1. Sign in with GitHub (`/oauth2/authorization/github`).
2. `GET /api/github/install-url` gives the GitHub page where the App is installed on an account and its
   repositories are chosen.
3. GitHub sends the team lead back to `GET /github/setup`. The installation id in that URL is not trusted: it is
   accepted only if GitHub lists it for the team lead's own token.
4. `GET /api/github/installations/{id}/repositories` and `.../projects` list what can be chosen. A repository
   needs the maintain role for the team lead and must not be in another workspace.
5. `POST /api/workspaces` creates the workspace (`name`, `installationId`, `repoIds`, optional `projectNumber`).
   The labels of the repositories are loaded from GitHub right after.
6. For every repository the team lead reviews the **roles of its labels** and confirms them.

| Endpoint | What it does |
|---|---|
| `GET /api/workspaces`, `GET /api/workspaces/{wid}` | the signed-in user's own workspaces |
| `POST /api/workspaces/{wid}/repositories/{rid}/labels/sync` | reload the labels of a repository from GitHub |
| `GET /api/workspaces/{wid}/repositories/{rid}/labels` | labels with their roles and the confirmation state |
| `PUT /api/workspaces/{wid}/repositories/{rid}/labels` | set roles: `[{labelId, role, definition?, priorityRank?}]` |
| `POST /api/workspaces/{wid}/repositories/{rid}/labels/confirm` | confirm the roles as they are |

Labels are data of a repository, not configuration: every team has its own scheme. A label has one of the roles
`CATEGORY` (the kind of issue), `PRIORITY` (urgency, ranked), `TOPIC` (area) or `IGNORE`; a label without a role is
treated as `IGNORE`. Agents use only confirmed roles, so changing roles after the confirmation asks for a new one.

Instead of classifying every label by hand, the team lead can ask a model for a first draft with
`POST /api/workspaces/{wid}/repositories/{rid}/labels/suggest-roles`. The draft is marked as the model's, roles that a
person has set are never replaced, and the repository is unconfirmed again: nothing is used until the team lead
reviews the roles and confirms them. The call is recorded as a run, like every model call.

The user's GitHub token stays in the session (in memory) and is never stored in the database. Agents and the
executor use the installation's token only. Before a proposal is approved, GitHub is asked again: the user needs at
least the `triage` role on the repository *now*.

### Limits

All workspaces share one LLM key, so every workspace has a daily token limit and a limit on runs in progress
(`app.defaults.*` in `application.yml`). A workspace whose installation was removed on GitHub cannot run agents.

## Triage

The triage agent prepares a proposal for one issue: its category, priority, topic labels and a person who could
take it, each with a reason. It reads the issue, looks for similar ones, checks the labels and the collaborators of
the repository, and answers with a result that must match a schema built from the repository's own confirmed
labels and then pass a second check (the labels and the assignee exist, the cited issues are real). A result that
fails twice is not turned into a proposal. The agent only reads: it changes nothing on GitHub, and a person reviews
what it proposes.

| Endpoint | What it does |
|---|---|
| `POST /api/workspaces/{wid}/runs/triage` | start a run: `{"repoId": <GitHub id of the repository>, "issueNumber": 12}`; answers `202` with `runId` at once |
| `GET /api/workspaces/{wid}/runs/{id}` | status (`QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`), the steps, tokens, and the result or the reason it failed |

Asking again for an issue that is already being triaged returns the run in progress (`alreadyRunning: true`). A
request is refused with `409` if the label roles of the repository are not confirmed or the installation is gone,
with `429` if the workspace is over its limits (see Limits above), and with `404` for an issue that does not exist; a pull
request is a `400`. The labels are loaded from GitHub again at the start of every run, and the run keeps them as
they were then.

The limits of one run are set in `app.triage.limits` (`application.yml`): the number of model calls, the time, the
tokens, the time of one tool call and the length of one answer. A run that reaches one fails. Slow local models
may need a longer `max-duration`.

To try it against a real model and the test repository, without the web application:

```powershell
./mvnw test -Plive -Dtest=TriageLiveTest
```

It needs the same settings as the other live tests (`LLM_MODEL` and friends, `LIVE_GITHUB_INSTALLATION_ID`,
`LIVE_GITHUB_REPO`); `LIVE_TRIAGE_ISSUES` lists the issue numbers, `LIVE_TRIAGE_ROLES_FILE` gives the label roles
(otherwise the model suggests them). It only reads, and prints every step with its tokens and time.

## Proposals, approval and the audit log

A completed triage run becomes a *proposal*: the changes it asks for (labels to add or remove, an assignee), each with
its reason, planned against the issue as it was when the run began. If the issue already looks as the agent would
have it, there is no proposal and the audit log says so (`NO_ACTIONS_NEEDED`). Nothing reaches GitHub until a person
decides.

| Endpoint | What it does |
|---|---|
| `GET /api/workspaces/{wid}/proposals?status=PENDING&page=0` | the proposals of the workspace, newest first |
| `GET /api/workspaces/{wid}/proposals/{id}` | the actions, the issue as the agent saw it, the issue as it is now (and whether it changed), the decision and the result of each action |
| `POST /api/workspaces/{wid}/proposals/{id}/approve` | `{"comment": "..."}` is optional; answers `202`, the changes are made in the background |
| `POST /api/workspaces/{wid}/proposals/{id}/reject` | the same body; answers `200` |
| `GET /api/workspaces/{wid}/audit?proposalId=&runId=&issue=&type=&from=&to=&page=` | the events of the workspace, oldest first, 50 to a page |

Deciding needs the workspace *and* at least the `triage` role on the repository in GitHub at that moment; a refusal is
a `403` and is on record (`DECISION_DENIED`). A proposal that is no longer pending answers `409`, so a double click or
two people deciding at once cannot approve it twice.

Approved proposals are carried out by `ActionExecutor`, the only class that may write to GitHub (an architecture test
fails the build otherwise). It first reads the issue again: if the title, text, state, labels or assignees differ from
what the agent saw, the proposal is stale and ends as `FAILED` without a single write. Comments do not count, so a
new comment does not make a proposal stale. Then it applies the actions in order, skipping any that is already true.
GitHub has no transactions: if an action fails, the ones done before it are taken back, newest first. If even that
fails, or the application stopped in the middle of a proposal, the proposal is `FAILED` and its event says that the
issue needs a manual check.

The audit log is append-only: a database trigger refuses every `UPDATE` and `DELETE` on `audit_event`. A run leaves
`RUN_STARTED`, a `TOOL_CALLED` for each tool call, `OUTPUT_INVALID` for a rejected answer, and `RUN_COMPLETED` or
`RUN_FAILED`; a proposal adds `PROPOSAL_CREATED`, `DECISION_APPROVED` or `DECISION_REJECTED`, an `ACTION_*` event for
each action, and `PROPOSAL_APPLIED`, `PROPOSAL_STALE` or `PROPOSAL_FAILED`.


## Development

In the `dev` profile (the default) the application can create a workspace for the test repository at startup, so
the onboarding need not be repeated after the database is reset. Set `DEV_USER_GITHUB_ID`, `DEV_USER_LOGIN`,
`DEV_INSTALLATION_ID` and `DEV_REPO` (`owner/name`) in `.env`. The roles of the labels come from
`backend/dev-label-roles.yaml`; roles that a person has set through the API are never overwritten.

To check isolation by hand, sign in with two different GitHub accounts, each with its own installation and
repository: neither of them should see the other's workspace, repositories or labels.
