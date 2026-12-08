# Workflow Orchestration Engine

A backend workflow orchestration engine built with **Spring Boot 3.4 (Java 21)**. Users define workflows as a graph of typed steps (send email, check inbox, call an AI model, wait, ...), trigger runs, and the engine executes them asynchronously with retries, distributed locking and persistent scheduling.

## Features

- **Workflow definitions**: create workflows and add steps with linear (`next step`) or conditional (`on true` / `on false`) branching.
- **Pluggable step executors**: each step type implements a common `StepExecutor` interface and is wired through a `StepExecutorRegistry`, so a new step type is one class plus one enum value.
- **Async execution**: runs execute on background threads and hand off from step to step, with the run's context (outputs of earlier steps) accumulated as JSON.
- **Step dependencies**: a step can declare `depands_on` other steps; their outputs are pulled from the run context and fed into the step (for example into an AI prompt or an email body).
- **Retries and failure handling**: failed steps move to `RETRY_PENDING`, are re-picked by a scheduled job every minute, and the run fails after the step's max attempts.
- **Loop protection**: a step already executed in a run cannot be executed again.
- **Distributed locks**: Redis `SETNX` locks (5 min TTL) stop two workers from processing the same step run.
- **Durable delays**: `DELAY` steps are scheduled with Quartz (JDBC job store), so they survive restarts.
- **JWT authentication**: register/login, access and refresh tokens, stateless security filter.
- **Encrypted credentials**: user mail credentials and OAuth tokens are stored AES-encrypted.
- **OAuth token refresh**: Quartz job to refresh stored OAuth tokens.

## Step Types

| Type | What it does | Status |
|------|--------------|--------|
| `EMAIL_SEND` | Sends an email using the user's stored provider credentials (`PROVIDER`, `TO_EMAIL`, `SUBJECT`, `BODY`) | Implemented |
| `EMAIL_CHECK` | Searches the inbox over IMAP by sender and subject; sets a boolean result used for conditional branching | Implemented |
| `AI` | Builds a prompt from the step config plus dependency outputs and calls Google Gemini (`gemini-2.5-flash`) | Implemented |
| `DELAY` | Pauses the run for `DELAY` minutes/days (`UNIT`) via a Quartz trigger, then resumes it | Implemented |
| `HTTP_CALL` | Generic HTTP request | Placeholder (logs only) |

## Tech Stack

| Area | Technology |
|------|-----------|
| Language / framework | Java 21, Spring Boot 3.4.3, Gradle |
| Persistence | Spring Data JPA, PostgreSQL |
| Locking / caching | Redis (Spring Data Redis) |
| Scheduling | Quartz (JDBC store), Spring `@Scheduled` |
| Security | Spring Security, JWT (jjwt 0.11.5), AES encryption |
| Email | Spring Mail / Jakarta Mail (SMTP send, IMAP read) |
| AI | Google Gemini REST API |
| Other | Lombok, Actuator, Bean Validation |

## Project Structure

```
workflow/
├── build.gradle
└── src/main/
    ├── resources/application.yaml
    └── java/com/example/workflow/
        ├── Controller/    UserController, WorkflowController
        ├── service/       WorkflowCreationService, WorkflowExecutionService,
        │                  UserService, CredentialsService, OAuthService,
        │                  JwtService, GeminiService, TokenRefreshJob
        ├── engine/        StepExecutor (interface), StepExecutorRegistry,
        │                  EmailSend / EmailCheck / Ai / Delay / Http executors,
        │                  WorkflowJob (Quartz resume job)
        ├── model/         JPA entities and status enums
        ├── Repository/    Spring Data repositories
        ├── dto/           Request / response records
        ├── config/        SecurityConfig, JwtAuthenticationFilter
        ├── exception/     BusinessException, GlobalException
        └── utils/         CryptoUtils (AES)
```

## How Execution Works

```
POST create-workflow  ->  POST create-workflow-step (x N)  ->  POST create-workflow-Run
                                                                        |
                                                  POST execute-workflow-Run
                                                                        |
                    load run -> get/create StepRun -> loop & retry guards -> Redis lock
                                                                        |
                          executor = registry.getExecutor(stepType) -> executor.executeStepRun()
                                                                        |
        SUCCESS  -> merge output into run context -> pick next step (linear or true/false branch) -> repeat
        RETRY    -> attempt + 1, retry in 5 min (picked up by the scheduled job)
        FAILED   -> run marked FAILED with last error
        DELAY    -> Quartz trigger fires later, marks step done and resumes the run
```

**Statuses**

- Run: `PENDING`, `RUNNING`, `WAITING`, `SUCCESS`, `FAILED`, `CANCELED`, `RETRY_PENDING`
- Step run: `PENDING`, `RUNNING`, `SUCCESS`, `FAILED`, `SKIPPED`, `TIMEOUT`, `CANCELED`, `RETRY_PENDING`, `CREATED`

## API

Login and register are public; every other endpoint needs a JWT.

| Method | Endpoint | Purpose |
|--------|----------|---------|
| POST | `/api/user/register` | Register a user |
| POST | `/api/user/login` | Log in and receive a JWT |
| POST | `/api/user/register-user-credentials` | Store (encrypted) mail credentials for a provider |
| POST | `/api/user/workflow/create-workflow` | Create a workflow |
| POST | `/api/user/workflow/create-workflow-step` | Add a step to a workflow |
| POST | `/api/user/workflow/create-workflow-Run` | Create a run for a workflow |
| POST | `/api/user/workflow/execute-workflow-Run` | Start executing a run |
| POST | `/api/user/workflow/get-workflow-Run` | Fetch run status and context |

### Example: step definitions

```json
{
  "workflowName": "welcome-flow",
  "stepKey": "write_mail",
  "stepOrder": 1,
  "stepType": "AI",
  "isCritical": true,
  "attemptCount": 3,
  "timeoutSeconds": 30,
  "config_json": "{\"prompt\": \"Write a short welcome email for a new user.\"}",
  "depands_on": []
}
```

```json
{
  "workflowName": "welcome-flow",
  "stepKey": "send_mail",
  "stepOrder": 2,
  "stepType": "EMAIL_SEND",
  "attemptCount": 3,
  "config_json": "{\"PROVIDER\": \"GOOGLE\", \"TO_EMAIL\": \"user@example.com\", \"SUBJECT\": \"Welcome\", \"BODY\": \"\"}",
  "depands_on": ["write_mail"]
}
```

## Getting Started

### Prerequisites

- JDK 21
- PostgreSQL (database `workflow_db`)
- Redis on the default port (6379)
- A Gemini API key (only needed for `AI` steps)

### Configure

Settings live in `workflow/src/main/resources/application.yaml`. Pass secrets through environment variables instead of editing the file:

| Variable | Purpose |
|----------|---------|
| `JWT_SECRET` | Key used to sign JWTs |
| `SECURITY_SECRET` | Key used for AES encryption of stored credentials |
| `GEMINI_API_KEY` | Google Gemini API key |

Also set the PostgreSQL URL, username and password for your environment. Hibernate creates and updates tables automatically (`ddl-auto: update`) and Quartz initialises its own tables.

### Run

```bash
cd workflow
./gradlew bootRun
```

The server starts on **http://localhost:9090**.

### Test

```bash
./gradlew test
```

## Roadmap

- Implement the `HTTP_CALL` step executor
- Enforce per-step timeouts (field exists, enforcement pending)
- Parallel branches for steps that share dependencies
- Integration tests for the execution engine
- Docker Compose file for Postgres + Redis + app
- Look up runs by run ID instead of trigger source

## Author

**Shiva** ([@cloudKranthi](https://github.com/cloudKranthi))
