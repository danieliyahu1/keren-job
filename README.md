# keren-job

[![publish](https://github.com/danieliyahu1/keren-job/actions/workflows/publish.yaml/badge.svg)](https://github.com/danieliyahu1/keren-job/actions/workflows/publish.yaml)

**Live:** https://kerenjob.danieliyahu.com

Describe a job in plain language; an agent searches HireMe and returns matches.

One pod, two containers: a Spring Boot UI/API and a headless OpenCode agent
runtime. The app never searches a job board itself — it asks the agent, and the
agent calls HireMe's public JSON API. The agent image also carries Playwright
Chromium: anonymous visitors can search, tailor a CV and ask the agent to apply,
while signed-in users can save a master CV, switch on hourly auto-apply and follow
each application on their board.

## Architecture

```mermaid
flowchart TB
    user(["Job seeker<br/>browser"])
    cf["Cloudflare Tunnel<br/>kerenjob.danieliyahu.com"]
    vault["OCI Vault"]

    subgraph k8s["k3s node (arm64) · namespace kerenjob"]
        svc["Service kerenjob<br/>ClusterIP :8080"]

        subgraph pod["Pod kerenjob · 1 replica · Recreate"]
            app["app container<br/>Spring Boot 4 · Java 21<br/>:8080 UI/API · :9090 actuator"]
            oc["opencode container<br/>opencode serve :4096<br/>HireMe skill"]
            app -->|"REST + Basic auth<br/>127.0.0.1:4096"| oc
        end

        ext["ExternalSecret<br/>kerenjob-secrets"]
        vm["VictoriaMetrics"]
        grafana["Grafana<br/>kerenjob / Overview"]

        ext -.->|"env vars"| pod
        app -.->|"metrics :9090"| vm
        vm --> grafana
    end

    model["OpenCode model<br/>longcat-2.5-free"]
    hireme["HireMe API<br/>hiremetech.com/api/jobs"]

    user -->|"HTTPS"| cf
    cf -->|"HTTP :8080"| svc
    svc --> app
    vault -.->|"2 secrets"| ext
    oc -->|"model calls"| model
    oc -->|"public JSON API"| hireme
```

| Container | Image | Role |
|---|---|---|
| `app` | `ghcr.io/danieliyahu1/keren-job` | Spring Boot 4 UI/API on `:8080`; operational endpoints on `:9090` |
| `opencode` | `ghcr.io/danieliyahu1/keren-job-opencode` | `opencode serve` on `:4096`: the agent runtime with `hiremetech-jobs` and `job-application` skills plus Playwright Chromium |

The containers share a pod so the app can reach OpenCode on loopback
(`http://127.0.0.1:4096`); the port is never exposed through a Service. Both
images are pinned to a commit SHA **and** a registry digest.

## How a search flows

```mermaid
sequenceDiagram
    autonumber
    actor U as Job seeker
    participant UI as Browser (htmx)
    participant APP as Spring Boot app
    participant JOB as Search job (virtual thread)
    participant OC as OpenCode V2 server
    participant AG as Agent + HireMe skill
    participant HM as HireMe API

    U->>UI: Describe the job
    UI->>APP: POST /api/search
    APP-->>UI: fragments/pending (HTML, polls every 1 s)
    APP->>JOB: start job for this browser
    JOB->>OC: one session per browser: POST prompt with the raw user text
    OC->>AG: run the agent loop in the background
    AG->>HM: search jobs (public JSON API)
    HM-->>AG: job listings
    loop until the turn's final message
        JOB->>OC: wait, then read newest assistant message
    end
    OC-->>JOB: final assistant text

    loop GET /api/search/{jobId} every 1 s
        UI->>APP: poll job state
        APP-->>UI: fragments/pending while running
    end
    APP-->>UI: fragments/response or fragments/question (HTML)
    UI-->>U: up to 3 matches with links

    opt the agent asks a question
        U->>UI: answer the form
        UI->>APP: POST /api/search/answer
        APP-->>UI: fragments/pending (HTML, polls every 1 s)
    end

    opt Tailor my CV for this job
        U->>UI: upload CV and paste the job description
        UI->>APP: POST /api/tailor
        APP-->>UI: fragments/response with the tailored CV
    end
```

A search turn runs as a background job (`SearchJobs`): `POST /api/search` returns
the pending fragment at once and the browser polls `GET /api/search/{jobId}`
until the answer, an error, or the plain "search is no longer available"
message is ready. A question the agent asks comes back as `fragments/question`,
and submitting it starts the answer turn as another polled job through
`POST /api/search/answer`. No request is held open long enough for Cloudflare's
100 s limit. Job state is kept in memory for 10 minutes.

The app keeps **one** OpenCode session per browser, so the answer turn and
follow-up questions reuse the same conversation. A search from a second tab
waits for that browser's conversation lock instead of failing, and after 30 idle
minutes the next search starts a fresh OpenCode session. The prompt is the raw
text the user typed; the behaviour instructions live with the agent, including
when it should ask the user a clarifying question.

`OpenCodeAgentClient` speaks the OpenCode V2 REST API directly: it creates the
session, prompts it, surfaces a pending question as a form, replies with the
user's answers, and polls until the newest assistant message is finished.
Behavior instructions live in `agent/AGENTS.md`, not in the Java code.

## Project layout

```
src/main/java/com/akatsuki/keren_job/
├── controller/         HomeController, SearchController, TailorController, GlobalExceptionHandler
├── service/            OpenCodeService (per-browser conversation), SearchJobs, TailorService
├── opencode/           OpenCodeAgentClient — sessions, prompts, polling, forms, replies
└── config/             OpenCodeProcessManager (local auto-start)
src/main/resources/
├── templates/          Thymeleaf index and HTMX fragments (pending, question, response, error)
└── application.properties
agent/                  opencode.json, AGENTS.md, hiremetech-jobs and job-application skills
deploy/                 namespace, Deployment, Services, ConfigMap, ExternalSecret,
                        VMServiceScrape, Grafana dashboard
scripts/                manifest pinning and delivery-contract validation
Dockerfile              multi-stage build for the Spring Boot app
Dockerfile.opencode     OpenCode sidecar with Playwright Chromium
```

## Run locally

```bash
cp .env .env.local   # fill in the secrets, then use that file
docker compose up --build
```

`docker-compose.yml` runs both services and publishes the app on
<http://localhost:8080>. The app talks to OpenCode at `OPENCODE_BASE_URL`
(`http://opencode:4096` under compose, loopback in Kubernetes).

## Configuration

| Variable | Used by | Meaning |
|---|---|---|
| `OPENCODE_API_KEY` | opencode | Credential for the free `opencode/*` model in `agent/opencode.json` |
| `OPENCODE_PASSWORD` | both | Shared HTTP Basic password for the OpenCode V2 server (user `opencode`) |
| `OPENCODE_BASE_URL` | app | Where the app reaches the OpenCode server |
| `OPENCODE_AUTO_START` | app | Keep `false` in containers; the runtime owns its lifecycle |
| `OPENCODE_TIMEOUT_SECONDS` | app | Agent turn budget for a search (default 600) |
| `TURSO_DATABASE_URL` | app | Turso/libSQL database for accounts, CVs and jobs; empty falls back to in-memory |
| `TURSO_AUTH_TOKEN` | app | Turso auth token (from OCI Vault in the cluster) |
| `AUTO_APPLY_ENABLED` | app | `true` enables the hourly auto-apply worker (default `false`) |
| `AUTO_APPLY_CRON` | app | Worker schedule, default `0 0 * * * *` (UTC) |
| `AUTO_APPLY_TIMEOUT_SECONDS` | app | Turn budget for one auto-apply (default 1800, separate from the search timeout) |
| `CV_DIR` | app | Shared directory where the CV is staged for the agent (`/data/cv` in the pod) |
| `PORT`, `METRICS_PORT` | app | Public HTTP port (8080) and internal actuator port (9090) |

The committed `.env` is gitignored. Never commit real credentials.

## Saved users and auto-apply

- **Anonymous:** search, one-off CV tailoring, and can ask the agent in chat to
  apply with an uploaded CV. Nothing is stored.
- **Signed in** (`/login`, email + password): upload a master `.docx` CV and turn
  on auto-apply. Every hour the server worker gives each opted-in user one
  `AUTO_APPLY` turn: the agent finds one matching HireMe job, tailors the CV with
  the `job-application` skill, fills the public form, submits, and records
  `Applied` or `Blocked` on the user's board (`/board`).
- Same guardrails as the VM job searcher: no accounts, no CAPTCHA/bot gates,
  Greenhouse excluded, employer no-AI clauses block, truthful CV, tailored copies
  deleted after the attempt. A user whose previous run is still going is skipped
  for that hour.
- One auto-apply turn does more than a search, so it has its own budget
  (`AUTO_APPLY_TIMEOUT_SECONDS`, 30 minutes by default) instead of the search
  timeout. A turn that outlives it is interrupted, given a few seconds to stop,
  and then its session and work directory are deleted; the board records it as
  `Blocked` with the timeout as the reason.
- Without `TURSO_DATABASE_URL` the app uses an in-memory store (local dev/tests);
  saved data is lost on restart.
- **Stop it without signing in:** the board shows a pause link for the account
  (`/pause-auto-apply?token=…`). Opening the link only asks; confirming it turns
  auto-apply off without a password, so a user who is locked out of their account
  can still stop the hourly applications. The link needs no sign-in, so treat it
  as private: anyone holding it can stop auto-apply for that account.

## Sign-in limits

- Five wrong passwords for one email, or twenty failed sign-ins from one address, stop further
  attempts for fifteen minutes; a successful sign-in clears that email's count.
- Ten new accounts from one address per hour. Only a created account spends the quota: a rejected
  sign-up (a malformed email, a password that is too short, or an email that already has an account)
  spends nothing.
- The counts live in memory (one replica), so a restart clears them, and every refusal stays
  generic: it never says whether an email has an account.
- The per-address key is the visitor address from `X-Forwarded-For`, read only when the request
  arrives from a private (in-cluster) address, which is what the tunnel looks like; otherwise the
  socket peer is used, so a client outside the cluster cannot choose its own key. When the request
  comes from that proxy without a forwarded address, no address is counted at all rather than
  grouping every visitor under the proxy's own address, which would be a site-wide lockout switch.
- A slot is taken before the password is checked and handed back when the attempt turns out not to
  count, so a burst of concurrent requests cannot race past a limit.
- The counters are capped: past 10,000 tracked keys, expired keys go first, then the keys with the
  oldest attempts.

## Tests

```bash
./mvnw verify
```

Unit and slice tests cover the OpenCode client, the search service, search jobs,
the controllers, the templates, and the Spring context. `SearchFlowComponentTest`
boots the app and drives a polled search over HTTP with only the OpenCode sidecar
mocked. `scripts/validate-deploy.mjs` additionally checks the delivery contract
(image pins, probes, scrape target, dashboard).

## Deploy

`deploy/` is the whole deployment. Argo CD watches it directly
(`kubernetes/applications/kerenjob.yaml` in `oci-k3s-starter`), so pushing to
`master` is the deploy action:

```mermaid
flowchart LR
    push["git push to master"] --> ci["GitHub Actions<br/>publish"]
    ci --> verify["verify<br/>mvnw verify · kubeconform<br/>validate-deploy.mjs"]
    verify --> build["build (arm64)<br/>app + opencode images"]
    build --> smoke["smoke tests<br/>health, UI, metrics, Basic auth"]
    smoke --> pin["update-manifest<br/>commit sha + digest pins"]
    pin --> argo["Argo CD<br/>reconciles deploy/"]
    argo --> cluster["k3s<br/>Recreate rollout"]
```

1. `publish` verifies the build and manifests, publishes both arm64
   images to ghcr.io, and commits the pinned `sha-<commit>@sha256:<digest>` refs
   into `deploy/deployment.yaml`.
2. Argo reconciles the cluster to that commit.

The opencode image is rebuilt only when its inputs change
(`Dockerfile.opencode`, `opencode-entrypoint.sh`, `agent/**`, or the workflow
that builds and smoke-tests it), so app-only commits do not republish it.

Secrets never live in Git. `deploy/externalsecret.yaml` names four OCI Vault
entries and the `oci-vault` ClusterSecretStore resolves them at runtime:

```
kerenjob-opencode-api-key
kerenjob-opencode-password
kerenjob-turso-url
kerenjob-turso-token
```

The OpenCode V2 server always requires HTTP Basic auth (user `opencode`). If
`OPENCODE_PASSWORD` is empty it generates a random password that nothing can
read, and every client and probe gets 401 — so the password is a required
secret, shared by the server and the app, and the sidecar probes authenticate
from inside the container.

Public traffic arrives through the Cloudflare tunnel at
`kerenjob.danieliyahu.com` → `kerenjob.kerenjob.svc.cluster.local:8080`. The
service is intentionally public (no Access policy), which means anyone with the
URL can spend your model quota.

## Monitoring

- `/actuator/health`, `/actuator/prometheus` on the internal port 9090.
- `VMServiceScrape kerenjob` scrapes it every 20 s as `job="kerenjob"`.
- Grafana dashboard `kerenjob / Overview` (ConfigMap in `observability`).

## Known limits

- **Search state lives in memory in the single replica.** A pod restart loses
  running searches; the next poll returns "This search is no longer available."
- CV tailoring is still one synchronous request, so a slow model can still run
  into Cloudflare's 100 s limit on `POST /api/tailor`.
- HireMe is the only source: a rate limit (HTTP 429) or an API error fails the
  whole search. There is no fallback board.
- `Dockerfile.opencode` installs the OpenCode CLI and Playwright without a version
  pin, so a rebuild follows upstream releases. Pin them if you need reproducible
  rebuilds.
- Auto-apply is limited to non-authenticated forms that need no CAPTCHA or
  employer-prohibited AI answers; everything else is recorded as `Blocked` with
  the reason. One hourly agent run per user can take several minutes and the
  sidecar Chromium raises its memory ceiling.
- A browser's OpenCode conversation lives in memory; after 30 idle minutes the
  next search starts a fresh OpenCode session, so earlier turns are forgotten.
- A search from a second tab waits for the search already running for that
  browser instead of failing.
- A new search dismisses a pending question and starts a fresh turn.
