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

The user's GitHub token stays in the session (in memory) and is never stored in the database. Agents and the
executor use the installation's token only. Before a proposal is approved, GitHub is asked again: the user needs at
least the `triage` role on the repository *now*.

### Limits

All workspaces share one LLM key, so every workspace has a daily token limit and a limit on runs in progress
(`app.defaults.*` in `application.yml`). A workspace whose installation was removed on GitHub cannot run agents.

## Development

In the `dev` profile (the default) the application can create a workspace for the test repository at startup, so
the onboarding need not be repeated after the database is reset. Set `DEV_USER_GITHUB_ID`, `DEV_USER_LOGIN`,
`DEV_INSTALLATION_ID` and `DEV_REPO` (`owner/name`) in `.env`. The roles of the labels come from
`backend/dev-label-roles.yaml`; roles that a person has set through the API are never overwritten.

To check isolation by hand, sign in with two different GitHub accounts, each with its own installation and
repository: neither of them should see the other's workspace, repositories or labels.
