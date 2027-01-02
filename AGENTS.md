# AGENTS.md

Use JDK 25 and the Maven wrapper from the repository root. The compiler release in `pom.xml` and the Docker runtime both target Java 25.

## Build & Run Commands

```bash
# Build
./mvnw clean install

# Run application
./mvnw spring-boot:run

# Run tests
./mvnw test

# Run a single test class
./mvnw test -Dtest=ClassName

# Package the JAR before building the Docker image (Dockerfile uses target/*.jar)
./mvnw clean package

# Docker build
docker build -t xoftspace/smart-seaman-mobile-api:0.2 .

# Docker run
docker run --name smart-seaman-mobile-api -d \
  -e COMPANY='smart-seaman' \
  -e ENV='dev' \
  -it -p 30000:8080/tcp \
  xoftspace/smart-seaman-mobile-api:0.2
```

## Git Commit Messages

Follow [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/) whenever suggesting or creating commit messages, including messages supplied with `git commit -m`.

- Write `<type>[optional scope][!]: <description>`, for example `fix(renewal): exclude cancelled requests from pending totals`. Omit the square brackets.
- Use `feat` for new features and `fix` for bug fixes. See `.gitmessage` for other common types and examples.
- Separate the optional body and footer sections with blank lines. Mark breaking changes with `!` immediately before the colon or a `BREAKING CHANGE: <description>` footer, or both.
- Enable the editor template once per clone from the repository root with `git config --local commit.template .gitmessage`.

## Architecture Overview

Spring Boot 4.2.1 REST API for maritime training, certification, document renewal and payments. Authentication uses stateless JWTs.

**Layer structure** under `src/main/java/com/seaman/`:

| Package | Role |
|---------|------|
| `controller/` | REST endpoints including document renewal, delivery addresses and Omise webhooks |
| `service/` | Business logic — mirrors controller domains, plus Email and FCM notifications |
| `repository/` | JPA repositories for all entities |
| `entity/` | JPA entities (User, Certificate, Course, Document, Company, etc.) |
| `model/` | Request/Response DTOs |
| `config/` | Spring beans — Security, DataSource, Cache, S3, Crypto, Scheduler, REST |
| `filter/` | JWT token filter applied to all secured requests |
| `controller/advice/`, `exception/` | Error handling and custom exceptions |
| `component/`, `event/` | FCM notification delivery and event handling |
| `utils/` | Utility helpers |
| `constant/` | Application-wide constants |

## Key Configuration

Review `src/main/resources/application.properties` and the relevant configuration classes for runtime settings. Keep credentials and tokens out of examples, logs and test fixtures.
- **Database**: MySQL via HikariCP (3–5 connections), DigitalOcean hosted
- **Object storage**: DigitalOcean Spaces (S3-compatible), bucket `smart-seaman-bucket`
- **Auth**: JWT with key in `application.properties`
- **Email**: Gmail SMTP
- **FCM**: Firebase Cloud Messaging for push notifications
- **Swagger UI**: `/smart-seaman-swagger`
- **Timezone**: Asia/Bangkok

## Security Model

- `SecurityConfiguration.java` — CSRF disabled, CORS enabled, stateless sessions
- Check `SecurityConfiguration.publicPaths()` for public routes. All other requests require authentication.
- Trace JWT handling through `filter/TokenFilter.java` and `service/JwtTokenService.java`. Check `interceptor/AuthInterceptor.java` for additional access checks.
- BCrypt password encoding

## API Change Rule

For MVP1 renewal work, consult `documents/mvp1/document_service_flow.md` and the task file below. For MVP2 requirements, see `documents/mvp2/requirement_mar_2026_mvp2.md`.

Find focused tests under `src/test/java/com/seaman/`. For example, run `./mvnw test -Dtest=DocumentRenewalListServiceTest` for renewal list behavior.

Every time an API is created or updated:
- Update the related documentation under `documents/`, especially task/API files such as `documents/mvp1/task/task_mobile_document_renewal_api.md` when the change belongs to MVP1 document renewal.
- Document the endpoint method/path, required headers, path/query parameters, request body, response shape, validation rules, authorization/owner-scope behavior, error behavior, and cURL example using `${base_url}` and `${access_token}`.
- Update the task status/progress/evidence sections when the API task is done, including the focused test class and latest test command/result.
- Add or update focused tests for controller/service/repository behavior before marking the documentation task as `[x]`.
- If the API changes database tables, columns, indexes, constraints, seed data, or migration scripts, also update the matching schema docs and SQL task references.

## Database

MySQL schema changes are managed manually. Check `documents/mvp1/db_script_new_feature_v1.md` and `documents/mvp1/script/` for MVP1 migrations and seeds. Use `documents/non_prod_db_schema.md` as a non-production reference.

SQL view definitions live in `src/main/resources/SQL/CreateView.sql`:
- Course listing view
- User notification view aggregating certificate expiry dates (18/12/6/3 months ahead)

`SchedulingConfig.java` uses `cache.scheduled.notification` to schedule cache eviction.

## External Services

- **DigitalOcean Spaces** — file uploads (certificates, documents, images) via AWS SDK v1 client configured in `ObjectStorageConfig.java`
- **FCM** — see `service/FcmNotificationService.java` and `component/FcmSendNotificationComponent.java`
- **Omise** — payment integration and webhook processing. See `OmisePaymentClientTest` and `OmiseWebhookServiceTest` for focused tests.
- **Gmail SMTP** — transactional email
- **ZXing** — QR code generation

## Logging

Logback config in `src/main/resources/logback-spring.xml`:
- Rolling daily log files, max 10MB each
- Separate severe log for WARN/ERROR
- Log path: `/apps-logs-service/smart-seaman-mobile-api/logs`
