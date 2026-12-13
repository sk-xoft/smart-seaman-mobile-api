# Repository Guidelines

## Project Structure & Module Organization

This repository is a Java 11, Spring Boot 2.6 REST API. Application code lives in `src/main/java/com/seaman`: `controller` defines endpoints, `service` holds business logic, `repository` handles data access, `entity` maps data, and `model/request` and `model/response` hold API payloads. Cross-cutting code is in `config`, `filter`, `interceptor`, and `exception`. Runtime configuration, app-link files, and SQL view definitions are in `src/main/resources`; tests are in `src/test/java`.

## Build, Test, and Development Commands

- `./mvnw test` runs the Maven test suite.
- `./mvnw clean package` builds the executable JAR and runs tests.
- `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` starts the API with the local profile; configure `src/main/resources/application-local.properties` first. The README documents port `8081` and Swagger UI at `/smart-seaman-swagger`.
- `docker build -t smart-seaman-mobile-api .` builds the container after packaging the JAR.

Use the included Maven wrapper so contributors use the project's expected build entry point.

## Coding Style & Naming Conventions

Follow the existing Java style: four-space indentation, `com.seaman` packages, `PascalCase` types, and `camelCase` methods and fields. Name classes by role, such as `AuthController`, `AuthService`, and `UserRepository`. Put request and response DTOs in their respective `model` subpackages. Lombok is already used for constructors and boilerplate. No formatter or lint plugin is configured in `pom.xml`; keep imports and formatting consistent with nearby code.

## Testing Guidelines

`spring-boot-starter-test` provides JUnit 5 and Spring test support. Existing `src/test/java` coverage is sparse, so add focused tests for changed behavior. Name test classes `*Test` (or `*Tests`) and test methods for the behavior they verify. Run all tests with `./mvnw test`, or one class with `./mvnw test -Dtest=ClassName`. Tests that load Spring may require local service configuration.

## Commit & Pull Request Guidelines

Recent non-merge commits use short, imperative descriptions such as `update asset links` and `fix path active path`; follow that pattern and keep each commit focused. In pull requests, describe the behavior changed, configuration or SQL changes, and how you verified it. Link the relevant issue when one exists; include sample requests or responses for API changes.

## Security & Configuration

Use `.env.example` as the list of required environment variables. Keep credentials, Firebase files, and local profile settings out of commits. `application-local.properties` is ignored by Git. Review `src/main/resources/application.properties` placeholders before running the app.
