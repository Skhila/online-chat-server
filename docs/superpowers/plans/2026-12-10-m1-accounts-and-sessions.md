# M1 — Accounts and Sessions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship registration, sign-in, server-side cookie sessions, sign-out, password change/reset (via Mailpit), session management and account deletion: every R1.x and R2.x acceptance criterion that does not depend on rooms, messages or presence.

**Architecture:** A Spring Boot app packaged by feature (`auth/`, `session/`, `user/`, `realtime/`, `common/`, `config/`) behind nginx, with PostgreSQL as the only datastore. Authentication is one mechanism: an opaque 256-bit `sid` cookie whose SHA-256 is looked up in `user_session` on every request (REST and the WebSocket handshake). Cross-module side effects travel as Spring events (`SessionsRevokedEvent`, `AccountDeletingEvent`), so later milestones plug in without editing M1 code.

**Tech Stack:** Java 21, Spring Boot 3.x (latest 3.x patch: Web, Security, Validation, WebSocket, Mail, Data JPA), Flyway, PostgreSQL 16, `com.fasterxml.uuid:java-uuid-generator` (UUIDv7), JUnit 5 + Testcontainers + MockMvc + Awaitility. Frontend: React 18 + TypeScript + Vite + react-router-dom 6, Vitest + Testing Library. Docker Compose with nginx and Mailpit.

**Spec:** `docs/SPEC.md` (requirements R1, R2; constants §4) and `docs/ARCHITECTURE.md` (sections 4.2, 5.1, 8.1, 11, 12, 13). Where the two disagree, ARCHITECTURE wins (it supersedes SPEC §6, and its endpoint `DELETE /api/me/sessions?except=current` replaces SPEC §7's `/others`).

**Prerequisites on the dev machine (installed and verified 2026-12-10):** JDK 21 (user `JAVA_HOME` = Corretto 21.0.7; plain `java` on PATH is JDK 25, so Gradle must be launched via `JAVA_HOME`). Gradle 8.14.8 and Node 26 LTS / npm 11 are on the user PATH. Docker is the engine inside WSL `Ubuntu` on `tcp://localhost:2375` (docker context `wsl2`; `~/.testcontainers.properties` points there). It only runs while the distro is up, so start it with `wsl -d Ubuntu -- sleep infinity` if `docker info` fails. Generate the wrapper with the local Gradle: `cd server && gradle wrapper --gradle-version 8.14.8`.

### Deferred to later milestones (by design, not gaps)

| AC | Why it is not in M1 | Hook M1 provides |
|---|---|---|
| R1.11 AC2–AC6 | rooms, messages, attachments and DMs don't exist yet | `AccountDeletingEvent`, published inside the deletion transaction (Task 11) |
| R1.11 AC7 (room names in the modal) | no rooms yet | `DeleteAccountDialog` takes an `ownedRooms: string[]` prop. M1 passes `[]` (Task 14) |
| R1.12 AC1 (rendering in messages) | no messages yet | `UserView.of(AppUser)` renders tombstones as `deleted user` (Task 11) |
| R2.3 AC2, R2.5 AC2 "presence is recalculated" | no presence yet | sockets are closed through `WsSessionRegistry`. Presence will consume the disconnects (Task 12) |
| R2.4 AC3 SYSADMIN exception (R10.3) | admin milestone | none needed |

## Global Constraints

- Java 21, Spring Boot 3, PostgreSQL 16, Flyway versioned SQL. `spring.jpa.hibernate.ddl-auto=validate`: the schema is never generated (R12.3 AC2).
- Primary keys are UUIDv7 (ARCH 4, 14.9). Timestamps are `timestamptz`, stored in UTC (A8).
- `SESSION_TTL` = 30 days. `RESET_TOKEN_TTL` = 60 minutes. `LOGIN_THROTTLE` = 10 failed attempts per email+IP per 15 min. `PRESENCE_BUDGET` = 2 s. `AFK_THRESHOLD` = 60 s.
- Passwords: BCrypt via Spring Security `PasswordEncoder`, cost 10 (ARCH 4.2).
- Session cookie `sid`: `HttpOnly`, `SameSite=Lax`, `Path=/`, `Secure` only when the request is HTTPS. The value is 32 random bytes in base64url, and only its SHA-256 is stored (ARCH 11).
- CSRF uses a double-submit token: cookie `XSRF-TOKEN` (readable by JS), header `X-XSRF-TOKEN`, required on every state-changing request (R11.8 AC1).
- Every error uses the envelope `{"error": CODE, "message": text, "field": name|null}` (ARCH 5). A `403`/`404` never discloses whether a resource exists.
- No secret is hard-coded or committed. All deployment settings come from environment variables with documented defaults (R12.7).
- No log line, response or error contains a plaintext password or token (R1.4 AC3).
- Server packages are by feature under `com.chat`. Tests go under `com.chat.integration`, `com.chat.realtime`, or the unit's own package (ARCH 13).
- **Password policy (the spec does not define one; decided here):** at least 8 characters and at most 72 UTF-8 bytes, because BCrypt silently truncates past 72 bytes. The seed password `password` (R12.4) satisfies it.

## Review Focus

1. **Passwords longer than 72 UTF-8 bytes.** BCrypt would truncate them, so two different passwords sharing the first 72 bytes would both work. Expect a 400 on `password`/`newPassword`. Test: Task 3 `rejectsPasswordOver72Utf8Bytes`.
2. **Email with stray whitespace or capitals at login, reset request and throttling** (`" ALICE@Example.com "`). This must behave exactly like `alice@example.com` everywhere, including sharing a throttle key. Tests: Task 3 `trimsAndLowercasesEmail`, Task 6 `emailVariantsShareThrottleKey`.
3. **Two simultaneous registrations of the same username** (double-click, two tabs). Expect exactly one 201 and one 409, never a 500. Test: Task 3 `concurrentDuplicateUsernameYieldsOne201One409`.
4. **Malformed or tampered `sid` cookie** (empty, non-base64, 5000 chars, `%00`). Expect 401 `UNAUTHENTICATED`, never a 500. Test: Task 4 `malformedCookieIs401`.
5. **Reset link submitted twice at once** (double-click on "Set password"). Exactly one request succeeds. The other gets 400 and no second session. Test: Task 10 `concurrentDoubleSubmitConsumesTokenOnce`.

---

## File Structure

```
settings.gradle.kts                      root: includes server
server/build.gradle.kts, gradlew*, gradle/wrapper/*
server/Dockerfile
server/src/main/resources/application.yml
server/src/main/resources/db/migration/V1__accounts_and_sessions.sql
server/src/main/java/com/chat/
  ChatApplication.java
  common/   Ids, SecureTokens, ErrorCode, ApiException, ApiError, GlobalExceptionHandler, ChatProperties
  config/   ClockConfig, AsyncSchedulingConfig, SecurityConfig, CsrfCookieFilter, JsonAuthHandlers
  user/     AppUser, UserStatus, UserRepository, Emails, PasswordPolicy, UserView,
            MeController, AccountDeletionService, AccountDeletingEvent
  session/  UserSession, UserSessionRepository, SessionService, CreatedSession, Authenticated,
            AuthPrincipal, SessionCookies, SessionAuthFilter, SessionsRevokedEvent,
            SessionCleanupJob, UserAgentSummary, SessionController
  auth/     AuthController, RegistrationService, LoginService, LoginThrottle, PasswordService,
            PasswordResetToken, PasswordResetTokenRepository, PasswordResetService,
            ResetMailRequested, ResetMailListener, dto/*
  realtime/ WebSocketConfig, SessionIdHandshakeInterceptor, WsSessionRegistry,
            SessionRevocationListener
server/src/test/java/com/chat/
  support/  IntegrationTestBase, WebIntegrationTestBase, Containers, MutableClock,
            AuthFixtures, MailpitClient, HttpAuthClient
  common/IdsTest, session/UserAgentSummaryTest, auth/LoginThrottleTest, auth/LoginServiceTest,
  user/UserViewTest
  integration/ SchemaIT, SecurityBaselineIT, RegistrationIT, LoginIT, SessionExpiryIT,
               ThrottleIT, LogoutIT, SessionsIT, PasswordChangeIT, PasswordResetIT, AccountDeletionIT
  realtime/    WebSocketSessionIT
web/  package.json, vite.config.ts, tsconfig.json, index.html, Dockerfile, nginx.conf
web/src/ main.tsx, test-setup.ts
  lib/api.ts
  app/ App.tsx, AuthProvider.tsx, RequireAuth.tsx, RedirectIfAuthenticated.tsx, Shell.tsx
  features/auth/ SignInPage, RegisterPage, ForgotPasswordPage, ResetPasswordPage, validation.ts (+ tests)
  features/sessions/ SessionsPage (+ test)
  features/profile/ ProfilePage, ChangePasswordForm, DeleteAccountDialog (+ test)
docker-compose.yml, .env.example, .gitignore, README.md
```

---

### Task 1: Server scaffold, schema V1 and the integration-test harness

Requirements: R1.2 AC2, R1.3 (indexes), R1.4 (column), R2.1 AC1 (columns), R2.6 (expiry index), R12.3 AC1–AC3 (for M1 tables).

**Files:**
- Create: `settings.gradle.kts`, `server/build.gradle.kts`, Gradle wrapper, `.gitignore`
- Create: `server/src/main/java/com/chat/ChatApplication.java`, `common/Ids.java`, `common/SecureTokens.java`, `common/ChatProperties.java`, `config/ClockConfig.java`, `config/AsyncSchedulingConfig.java`
- Create: `server/src/main/resources/application.yml`, `db/migration/V1__accounts_and_sessions.sql`
- Test: `support/Containers.java`, `support/MutableClock.java`, `support/IntegrationTestBase.java`, `common/IdsTest.java`, `integration/SchemaIT.java`

**Interfaces:**
- Produces:
  - `Ids.newId(): UUID` returns a UUIDv7 from `Generators.timeBasedEpochGenerator()`.
  - `SecureTokens.generate(): String` (32 bytes from `SecureRandom`, base64url without padding) and `SecureTokens.sha256(String token): byte[]`.
  - `@ConfigurationProperties("chat") record ChatProperties(Duration sessionTtl, Duration resetTokenTtl, int loginMaxFailures, Duration loginWindow, String baseUrl, String mailFrom, String cleanupCron)`, with defaults `30d`, `60m`, `10`, `15m`, `http://localhost:8080`, `no-reply@chat.local`, `0 0 3 * * *`.
  - A `Clock` bean (`Clock.systemUTC()`). Every time read in M1 goes through it.
  - `@EnableAsync` and `@EnableScheduling` on `AsyncSchedulingConfig`.
  - Test: `MutableClock extends Clock` with `advance(Duration)` and `reset()`. `IntegrationTestBase` is `@SpringBootTest @AutoConfigureMockMvc`. It registers `MutableClock` as `@Primary Clock` and exposes `mvc`, `clock`, `jdbc`. In `@BeforeEach` it runs `TRUNCATE app_user, user_session, password_reset_token CASCADE` and `clock.reset()`. `Containers` holds singleton `postgres:16-alpine` (`@ServiceConnection`) and `axllent/mailpit` containers, the latter wired via `@DynamicPropertySource` to `spring.mail.host`/`port` plus a `mailpitApi()` base URL.

- [ ] **Step 1: Generate the wrapper and the build file**

Run `cd server && gradle wrapper --gradle-version 8.14.8`. In `build.gradle.kts`, declare the Spring Boot 3.x plugin and a Java toolchain of 21, and apply the `org.gradle.toolchains.foojay-resolver-convention` plugin in `settings.gradle.kts`. Starters: web, security, validation, websocket, mail, data-jpa. Also add `flyway-core`, `flyway-database-postgresql`, `postgresql`, and `java-uuid-generator`. Test dependencies: `spring-boot-starter-test`, `spring-security-test`, `spring-boot-testcontainers`, `org.testcontainers:postgresql`, `org.testcontainers:junit-jupiter`, `org.awaitility:awaitility`. Name integration tests `*IT` and run them in the same `test` task (`include("**/*Test.class", "**/*IT.class")`).

- [ ] **Step 2: Write `application.yml`**

Map env vars to properties: `DB_URL` (default `jdbc:postgresql://localhost:5432/chat`), `DB_USER`/`DB_PASSWORD` (default `chat`/`chat`), `SMTP_HOST` (`localhost`), `SMTP_PORT` (`1025`), `APP_BASE_URL` (`http://localhost:8080`). Set `spring.jpa.hibernate.ddl-auto: validate`, `spring.jpa.open-in-view: false`, `hibernate.jdbc.time_zone: UTC`, `server.forward-headers-strategy: native`.

- [ ] **Step 3: Write the failing tests**

```java
// common/IdsTest
@Test void idsAreVersion7AndTimeOrdered() {
  UUID a = Ids.newId(), b = Ids.newId();
  assertThat(a.version()).isEqualTo(7);
  assertThat(a.compareTo(b)).isNegative();
}
@Test void tokensAre256BitAndHashIsSha256() {
  String t = SecureTokens.generate();
  assertThat(Base64.getUrlDecoder().decode(t)).hasSize(32);
  assertThat(SecureTokens.sha256(t)).hasSize(32);
  assertThat(SecureTokens.generate()).isNotEqualTo(t);
}

// integration/SchemaIT extends IntegrationTestBase
@Test void migrationCreatesRequiredIndexes() {
  var idx = jdbc.queryForList("select indexname from pg_indexes where schemaname='public'", String.class);
  assertThat(idx).contains("ux_user_email", "ux_user_username", "ux_session_token",
      "ix_session_user", "ix_session_expiry", "ux_reset_token");
}
@Test void emailAndUsernameIndexesAreOnLowerAndPartial() {
  String def = jdbc.queryForObject("select indexdef from pg_indexes where indexname='ux_user_username'", String.class);
  assertThat(def).contains("lower(username)").contains("'ACTIVE'");
}
@Test void schemaIsNeverGenerated(@Value("${spring.jpa.hibernate.ddl-auto}") String ddl) {
  assertThat(ddl).isEqualTo("validate");
}
@Test void flywayIsIdempotent(@Autowired Flyway flyway) {
  flyway.migrate();
  assertThat(flyway.info().pending()).isEmpty();
}
```

- [ ] **Step 4: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.common.IdsTest' --tests 'com.chat.integration.SchemaIT'`
Expected: FAIL. Compilation fails because `Ids` and `SecureTokens` don't exist.

- [ ] **Step 5: Implement `Ids`, `SecureTokens`, `ChatProperties`, the config classes, and `V1__accounts_and_sessions.sql`**

The migration is the schema contract from ARCH 4.2 and is fixed exactly:

```sql
CREATE EXTENSION IF NOT EXISTS citext;
CREATE TYPE user_status AS ENUM ('ACTIVE', 'DELETED');
CREATE TABLE app_user (
  id uuid PRIMARY KEY, email citext NULL, username text NOT NULL, password_hash text NULL,
  is_system_admin boolean NOT NULL DEFAULT false, status user_status NOT NULL DEFAULT 'ACTIVE',
  created_at timestamptz NOT NULL, deleted_at timestamptz NULL);
CREATE UNIQUE INDEX ux_user_email ON app_user (lower(email)) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX ux_user_username ON app_user (lower(username)) WHERE status = 'ACTIVE';
CREATE TABLE user_session (
  id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id), token_hash bytea NOT NULL,
  user_agent text NULL, ip inet NULL, persistent boolean NOT NULL,
  created_at timestamptz NOT NULL, last_seen_at timestamptz NOT NULL, expires_at timestamptz NOT NULL);
CREATE UNIQUE INDEX ux_session_token ON user_session (token_hash);
CREATE INDEX ix_session_user ON user_session (user_id);
CREATE INDEX ix_session_expiry ON user_session (expires_at);
CREATE TABLE password_reset_token (
  id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id), token_hash bytea NOT NULL,
  created_at timestamptz NOT NULL, expires_at timestamptz NOT NULL, used_at timestamptz NULL);
CREATE UNIQUE INDEX ux_reset_token ON password_reset_token (token_hash);
CREATE INDEX ix_reset_user ON password_reset_token (user_id);
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: same command as Step 4. Expected: PASS (6 tests).

- [ ] **Step 7: Commit**

```bash
git add settings.gradle.kts .gitignore server
git commit -m "feat(server): scaffold, V1 schema for accounts and sessions, test harness (R12.3)"
```

---

### Task 2: Error envelope, security skeleton, CSRF

Requirements: R11.8 AC1, AC5 (baseline for every later endpoint), ARCH 5 envelope.

**Files:**
- Create: `common/ErrorCode.java`, `common/ApiException.java`, `common/ApiError.java`, `common/GlobalExceptionHandler.java`
- Create: `config/SecurityConfig.java`, `config/CsrfCookieFilter.java`, `config/JsonAuthHandlers.java`
- Create: `auth/AuthController.java`, holding only `GET /api/auth/csrf` for now
- Test: `integration/SecurityBaselineIT.java`

**Interfaces:**
- Produces:
  - `enum ErrorCode(HttpStatus status)`: `VALIDATION_FAILED(400)`, `WRONG_PASSWORD(400)`, `CONFIRMATION_MISMATCH(400)`, `INVALID_RESET_TOKEN(400)`, `UNAUTHENTICATED(401)`, `INVALID_CREDENTIALS(401)`, `FORBIDDEN(403)`, `NOT_FOUND(404)`, `METHOD_NOT_ALLOWED(405)`, `EMAIL_TAKEN(409)`, `USERNAME_TAKEN(409)`, `TOO_MANY_ATTEMPTS(429)`, `INTERNAL(500)`.
  - `class ApiException extends RuntimeException` with `ApiException(ErrorCode code, String message)` and `ApiException(ErrorCode code, String field, String message)`, plus `code()` and `field()`.
  - `record ApiError(String error, String message, String field)`.
  - `GlobalExceptionHandler` maps `ApiException` to its status. `MethodArgumentNotValidException` and `HttpMessageNotReadableException` become 400 `VALIDATION_FAILED` with the first field error's name. `HttpRequestMethodNotSupportedException` becomes 405, `NoResourceFoundException` becomes 404, and anything else becomes 500 `INTERNAL`. The 500 path logs the exception class and message, never the request body.
  - `SecurityConfig`: stateless (`SessionCreationPolicy.STATELESS`); formLogin, httpBasic and logout are disabled. `permitAll` covers `GET /api/auth/csrf` and `POST /api/auth/{register,login,logout,password/reset-request,password/reset}`. Every other `/api/**` path and `/ws` require authentication. Non-API paths are permitted (the SPA is served by nginx anyway). CSRF uses `CookieCsrfTokenRepository.withHttpOnlyFalse()` with the plain `CsrfTokenRequestAttributeHandler`, which skips BREACH masking so the SPA can echo the cookie value. `JsonAuthHandlers` writes 401 `UNAUTHENTICATED` (entry point) and 403 `FORBIDDEN` (access denied) envelopes. `CsrfCookieFilter`, placed after `CsrfFilter`, calls `csrfToken.getToken()` so the cookie is always issued. Task 4 inserts `SessionAuthFilter` before `AnonymousAuthenticationFilter`.

- [ ] **Step 1: Write the failing tests**

```java
@Test void unauthenticatedApiRequestIs401Envelope() throws Exception {
  mvc.perform(get("/api/me")).andExpect(status().isUnauthorized())
     .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
}
@Test void csrfEndpointIssuesReadableXsrfCookie() throws Exception {
  mvc.perform(get("/api/auth/csrf")).andExpect(status().isNoContent())
     .andExpect(cookie().exists("XSRF-TOKEN")).andExpect(cookie().httpOnly("XSRF-TOKEN", false));
}
@Test void stateChangingRequestWithoutCsrfIs403() throws Exception {
  mvc.perform(post("/api/auth/register").contentType(APPLICATION_JSON).content("{}"))
     .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("FORBIDDEN"));
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.SecurityBaselineIT'`
Expected: FAIL. With Spring Boot's default security, `/api/auth/csrf` returns 401 and there is no envelope.

- [ ] **Step 3: Implement the classes listed in Interfaces**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(server): error envelope, stateless security, double-submit CSRF (R11.8)"
```

---

### Task 3: Registration

Requirements: R1.1 AC1–AC3, R1.2 AC1–AC2, R1.3 AC1–AC3, R1.4 AC1–AC3.

**Files:**
- Create: `user/AppUser.java`, `user/UserStatus.java`, `user/UserRepository.java`, `user/Emails.java`, `user/PasswordPolicy.java`
- Create: `auth/RegistrationService.java`, `auth/dto/RegisterRequest.java`, `auth/dto/RegisterResponse.java`
- Modify: `auth/AuthController.java` (add `POST /api/auth/register`)
- Create: `config/PasswordEncoderConfig.java` (`new BCryptPasswordEncoder(10)`)
- Test: `integration/RegistrationIT.java`, `support/AuthFixtures.java`

**Interfaces:**
- Consumes: `Ids.newId()`, `Clock`, `ApiException`/`ErrorCode` (Tasks 1–2).
- Produces:
  - `@Entity AppUser` with fields `id`, `email`, `username`, `passwordHash`, `systemAdmin`, `status`, `createdAt`, `deletedAt`. Map `email` with `@Column(columnDefinition = "citext")` and `status` with `@Enumerated(STRING) @JdbcTypeCode(SqlTypes.NAMED_ENUM)` so that `validate` accepts the PG types. Method: `void tombstone(Instant now)` nulls `email` and `passwordHash`, and sets `DELETED` and `deletedAt`.
  - `UserRepository extends JpaRepository<AppUser, UUID>` with `Optional<AppUser> findActiveByEmail(String normalizedEmail)`: `@Query` on `lower(email) = :email and status = ACTIVE`.
  - `Emails.normalize(String raw): String` returns `raw.strip().toLowerCase(Locale.ROOT)`, or `null` for null.
  - `PasswordPolicy.check(String field, String raw)` throws `ApiException(VALIDATION_FAILED, field, …)` when `raw` is null, shorter than 8 chars, or longer than 72 UTF-8 bytes.
  - `RegistrationService.register(RegisterRequest req): AppUser`.
  - `record RegisterRequest(@NotBlank @Email @Size(max=254) String email, @NotNull @Pattern(regexp="^[a-zA-Z0-9_.-]{3,32}$") String username, @NotNull String password)`. The email is stripped *before* validation (normalize in a compact constructor) so `" a@b.com "` is valid.
  - `POST /api/auth/register` returns `201 {id, username}`.
  - Test `AuthFixtures.register(MockMvc, String email, String username, String password): UUID`. Every fixture request uses `.with(csrf())`.

- [ ] **Step 1: Write the failing tests**

```java
@Test void registersAndNeverReturnsPassword() // R1.1 AC1, AC2
  // POST {"email":"alice@example.com","username":"Alice","password":"correct-horse"}
  // → 201, $.id is a UUID, $.username == "Alice"; body contains neither "correct-horse" nor "$2"
@ParameterizedTest @NullSource @ValueSource(strings = {"", "not-an-email", "a@"})
void rejectsMissingOrMalformedEmail(String email) // R1.1 AC3 → 400, $.error VALIDATION_FAILED, $.field "email"
@Test void emailIsUniqueIgnoringCase()           // R1.2 AC1: a@example.com then A@example.com → 409 EMAIL_TAKEN, field "email"
@Test void trimsAndLowercasesEmail()             // R1.2 AC2 + Review Focus 2: " Bob@Example.COM " → db email "bob@example.com"
@Test void usernameIsUniqueIgnoringCase()        // R1.3 AC1: alice then Alice (different emails) → 409 USERNAME_TAKEN, field "username"
@ParameterizedTest @ValueSource(strings = {"ab", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" /*33*/, "al ice", "al!ce", "Алиса", "😀abc"})
void rejectsBadUsernames(String u)               // R1.3 AC2 → 400, field "username"
@ParameterizedTest @ValueSource(strings = {"abc", "a.b-c_9", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" /*32*/})
void acceptsValidUsernames(String u)             // R1.3 AC2 → 201
@Test void preservesUsernameCapitalisation()     // R1.3 AC3: "AlIcE" → response and db username "AlIcE"
@Test void storesBcryptWithDistinctSalts()       // R1.4 AC1, AC2: two users, same password
  // both password_hash start with "$2", neither contains the plaintext, hashes differ
@Test void rejectsPasswordOver72Utf8Bytes()      // Review Focus 1: "é".repeat(37) (74 bytes) → 400 field "password";
                                                 // "a".repeat(72) → 201; "short7!" → 400
@Test void concurrentDuplicateUsernameYieldsOne201One409() // Review Focus 3
  // two threads via CountDownLatch POST username "race" (different emails); sorted statuses == [201, 409]
@Test void registrationNeverLogsPassword(CapturedOutput out) // R1.4 AC3, @ExtendWith(OutputCaptureExtension.class)
  // register with "Sup3r-Secret-Pa55", plus a 409 duplicate with it → out.getAll() doesn't contain it
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.RegistrationIT'`
Expected: FAIL with 404 / compilation errors.

- [ ] **Step 3: Implement the registration path**

`register` runs `PasswordPolicy.check("password", …)`, encodes, and calls `saveAndFlush`. It catches `DataIntegrityViolationException` and inspects the Hibernate `ConstraintViolationException.getConstraintName()`: `ux_user_email` becomes `EMAIL_TAKEN` and `ux_user_username` becomes `USERNAME_TAKEN`. This single path is race-safe, so don't add a pre-check.

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(auth): registration with case-insensitive uniqueness and BCrypt (R1.1-R1.4)"
```

---

### Task 4: Sign-in, the session cookie, and `GET /api/me`

Requirements: R1.1 AC5, R1.2 AC3, R1.5 AC1–AC4, R1.4 AC3, R2.1 AC1–AC4, R2.2 AC1–AC2.

**Files:**
- Create: `session/UserSession.java`, `session/UserSessionRepository.java`, `session/SessionService.java`, `session/CreatedSession.java`, `session/Authenticated.java`, `session/AuthPrincipal.java`, `session/SessionCookies.java`, `session/SessionAuthFilter.java`
- Create: `auth/LoginService.java`, `auth/dto/LoginRequest.java`, `auth/dto/LoginResponse.java`, `user/MeController.java`
- Modify: `auth/AuthController.java` (add `POST /api/auth/login`), `config/SecurityConfig.java` (register the filter)
- Test: `integration/LoginIT.java`, `auth/LoginServiceTest.java`. Modify `support/AuthFixtures.java`.

**Interfaces:**
- Consumes: `UserRepository.findActiveByEmail`, `Emails.normalize`, `SecureTokens`, `ChatProperties.sessionTtl()`.
- Produces:
  - `record AuthPrincipal(UUID userId, UUID sessionId)`. The `Authentication` placed in the context has `getName()` equal to `userId.toString()`, which Task 12's `/user/{id}` routing relies on. Controllers take `@AuthenticationPrincipal AuthPrincipal me`.
  - `record CreatedSession(UUID sessionId, String token, boolean persistent)`.
  - `record Authenticated(AuthPrincipal principal, boolean persistent, boolean refreshed)`.
  - `SessionService.create(UUID userId, boolean persistent, String userAgent, String ip): CreatedSession` stores `sha256(token)` and sets `created_at = last_seen_at = now` and `expires_at = now + sessionTtl`.
  - `SessionService.authenticate(String token): Optional<Authenticated>`. Task 5 adds expiry and sliding. Here it is a lookup by hash only.
  - `SessionCookies.issue(String token, boolean persistent, boolean secure): ResponseCookie` uses `Max-Age = sessionTtl` only when persistent. Also `SessionCookies.clear(boolean secure): ResponseCookie` (Max-Age 0) and `SessionCookies.read(HttpServletRequest): Optional<String>`. The cookie name is `sid`, and `secure` is `request.isSecure()`.
  - `SessionAuthFilter extends OncePerRequestFilter`. It reads `sid`, calls `authenticate`, and sets the context. Any malformed value is treated as absent and never throws. When `refreshed && persistent` it appends a re-issued cookie (used by Task 5).
  - `LoginService.login(String email, String password, boolean keepSignedIn, String userAgent, String ip): LoginResult(AppUser user, CreatedSession session)`. It throws `ApiException(INVALID_CREDENTIALS, "Invalid email or password.")` for a wrong password, an unknown email and a deleted account alike. For an unknown email it still calls `passwordEncoder.matches(password, DUMMY_HASH)`, where `DUMMY_HASH` is encoded once at construction (R1.5 AC3).
  - `POST /api/auth/login {email, password, keepSignedIn}` returns `200 {user: {id, username, email, isSystemAdmin}, sessionId}` plus `Set-Cookie`. The user agent comes from the `User-Agent` header and the IP from `request.getRemoteAddr()`.
  - `GET /api/me` returns `{id, username, email, isSystemAdmin}`.
  - Test `AuthFixtures.login(MockMvc, String email, String password, boolean keep): Cookie` returns the `sid` cookie. Test `AuthFixtures.registerAndLogin(MockMvc, String email, String username): Cookie` uses password `correct-horse`.

- [ ] **Step 1: Write the failing tests**

```java
// LoginIT: all requests send header User-Agent "JUnit-Agent"
@Test void loginReturns200CookieAndUser()        // R1.5 AC1, R2.1 AC2
  // → 200, $.user.username "Alice", $.sessionId present; Set-Cookie header matches
  //   "sid=[A-Za-z0-9_-]{43}; Path=/; .*HttpOnly; SameSite=Lax" and has no "Secure"
@Test void cookieIsSecureOverHttps()             // R2.1 AC2: .secure(true) → Set-Cookie contains "Secure"
@Test void accountUsableImmediatelyAfterRegistration() // R1.1 AC5
@Test void loginWorksWithAnyEmailCapitalisation()      // R1.2 AC3: registered alice@example.com, login "ALICE@Example.com" → 200
@Test void wrongPasswordAndUnknownEmailAreIndistinguishable() // R1.5 AC2, AC3
  // both 401; response bodies are byte-identical; $.error "INVALID_CREDENTIALS"
@Test void unknownEmailTakesComparableTime()     // R1.5 AC3: median of 5 runs each;
  // unknownMedian >= 0.5 * wrongPasswordMedian
@Test void signInCreatesExactlyOneSessionRow()   // R1.5 AC4, R2.1 AC1
  // count(user_session)==1; user_agent "JUnit-Agent"; ip "127.0.0.1";
  // created_at == last_seen_at == clock.instant(); expires_at == created_at + 30 days
@Test void cookieIsOpaqueRandomAndOnlyHashStored() // R2.1 AC3
  // base64url-decoded value has 32 bytes; value contains neither user id nor "alice";
  // db token_hash == SecureTokens.sha256(value); two logins → different values
@Test void keepSignedInSetsMaxAgeToSessionTtl()  // R2.2 AC1: Set-Cookie contains "Max-Age=2592000"
@Test void withoutKeepSignedInCookieIsSessionCookie() // R2.2 AC2: no "Max-Age", no "Expires"
@Test void meReturnsCurrentUser()                // R1.5 AC1: {id, username "Alice", email "alice@example.com", isSystemAdmin false}
@Test void deletingRowRevokesImmediately()       // R2.1 AC4: jdbc DELETE FROM user_session → GET /api/me 401
@ParameterizedTest @ValueSource(strings = {"", "garbage!!", "%00", "<5000 x 'a'>"})
void malformedCookieIs401(String v)              // Review Focus 4 → 401 UNAUTHENTICATED (build the 5000-char value in a @MethodSource)
@Test void failedLoginNeverLogsPassword(CapturedOutput out) // R1.4 AC3

// LoginServiceTest (Mockito, no Spring)
@Test void unknownEmailStillRunsBcrypt()         // verify(encoder).matches(eq("pw"), anyString()); throws INVALID_CREDENTIALS
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.LoginIT' --tests 'com.chat.auth.LoginServiceTest'`
Expected: FAIL (404 on `/api/auth/login`).

- [ ] **Step 3: Implement the classes listed in Interfaces**

Map `ip` with `@JdbcTypeCode(SqlTypes.INET)` and `java.net.InetAddress`.

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(session): opaque sid cookie sessions, login, /api/me (R1.5, R2.1, R2.2)"
```

---

### Task 5: Expiry, sliding renewal, no idle logout, cleanup job

Requirements: R2.2 AC3–AC4, R2.3 AC1, R2.6 AC1–AC2.

**Files:**
- Modify: `session/SessionService.java` (`authenticate`), `session/UserSessionRepository.java`
- Create: `session/SessionCleanupJob.java`
- Test: `integration/SessionExpiryIT.java`

**Interfaces:**
- Produces:
  - `SessionService.authenticate(token)`, extended:
    - If `expires_at <= now`, delete the row and return empty (R2.6 AC2).
    - Otherwise, if `now - last_seen_at >= 60 s`, set `last_seen_at = now` and `expires_at = now + sessionTtl`, and return `refreshed = true`.
    - Persistent and browser-session rows both slide server-side. Only persistent cookies are re-issued (by the filter from Task 4).
  - `UserSessionRepository.deleteByExpiresAtLessThanEqual(Instant now): int`, annotated `@Modifying`.
  - `SessionCleanupJob.purgeExpired(): int`, annotated `@Scheduled(cron = "${chat.cleanup-cron}")` (default daily at 03:00). Task 10 extends it to reset tokens.

- [ ] **Step 1: Write the failing tests**

```java
@Test void persistentSessionSlidesOnUse()        // R2.2 AC3: keep=true;
  // +29d → /api/me 200 and Set-Cookie re-issued with Max-Age=2592000; +29d → 200; +31d → 401
@Test void browserSessionRefreshDoesNotAddMaxAge() // keep=false; +2min → 200, no Set-Cookie for sid
@Test void lastSeenRefreshedAtMostOncePerMinute() // +10s request → last_seen_at unchanged; +61s → equals clock.instant()
@Test void expiredCookieIs401AndRowRemoved()     // R2.2 AC4, R2.6 AC2: +30d+1s (job NOT run) → 401, count(user_session)==0
@Test void idleNeverLogsOut()                    // R2.3 AC1: from login, +61s, then +1d, then +29d (no requests between) → each 200
@Test void cleanupJobDeletesOnlyExpiredRows(@Autowired SessionCleanupJob job) // R2.6 AC1
  // two sessions; UPDATE one's expires_at to now-1s; job.purgeExpired()==1; other still authenticates
@Test void cleanupRunsAtLeastDaily(@Value("${chat.cleanup-cron}") String cron) // R2.6 AC1
  // CronExpression.parse(cron): next(t) - t <= 24h for t = clock.instant()
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.SessionExpiryIT'`
Expected: FAIL (expired session still authenticates, and `SessionCleanupJob` is missing).

- [ ] **Step 3: Implement the extended `authenticate` and the cleanup job**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2, plus `--tests 'com.chat.integration.LoginIT'`. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(session): sliding expiry, no idle logout, daily cleanup (R2.2, R2.3, R2.6)"
```

---

### Task 6: Failed-login throttling

Requirements: R1.6 AC1–AC3.

**Files:**
- Create: `auth/LoginThrottle.java`
- Modify: `auth/LoginService.java`, `common/GlobalExceptionHandler.java` (Retry-After), `session/SessionCleanupJob.java` (evict), `support/IntegrationTestBase.java` (call `clearAll()` in `@BeforeEach`)
- Test: `auth/LoginThrottleTest.java`, `integration/ThrottleIT.java`

**Interfaces:**
- Consumes: `Clock`, `ChatProperties.loginMaxFailures()/loginWindow()`.
- Produces:
  - `LoginThrottle` is in-memory (single instance, ARCH 2): `ConcurrentHashMap<String, Deque<Instant>>` of failure times inside the window. Methods:
    - `static String key(String normalizedEmail, String ip)`
    - `Optional<Duration> blockedFor(String key)`: present when the count of failures within `loginWindow` is ≥ `loginMaxFailures`. The duration runs until the oldest of them leaves the window, rounded up to whole seconds and at least 1 s.
    - `void recordFailure(String key)`, `void reset(String key)`, `void evictStale()`, and `void clearAll()` (for tests; `IntegrationTestBase` calls it in `@BeforeEach`).
  - `LoginService.login` checks `blockedFor` **first**. A blocked attempt neither checks the password nor counts as a failure. Failures for unknown emails are recorded too, so 429 cannot reveal whether an account exists. A success calls `reset`.
  - `class TooManyAttemptsException extends ApiException(TOO_MANY_ATTEMPTS)` with `Duration retryAfter()`. The handler adds a `Retry-After: <seconds>` header.
  - `SessionCleanupJob` also calls `loginThrottle.evictStale()` on a `@Scheduled(fixedDelay = 15 min)` method.

- [ ] **Step 1: Write the failing tests**

```java
// LoginThrottleTest (MutableClock, max=10, window=15m)
@Test void ninthFailureDoesNotBlockTenthDoes()   // after 9: blockedFor empty; after 10: present, <= 15m
@Test void unblocksWhenOldestFailureLeavesWindow() // 10 failures at t0; +15m+1s → empty
@Test void resetClearsKey()
@Test void keysAreIndependent()                  // 10 failures on key A; key B not blocked

// ThrottleIT
@Test void eleventhAttemptIs429EvenWithCorrectPassword() // R1.6 AC1
  // 10 wrong → 401 each; correct → 429, $.error TOO_MANY_ATTEMPTS, header Retry-After parses to int in 1..900
@Test void successResetsCounter()                // R1.6 AC2: 9 wrong, 1 correct (200), 9 wrong → all 401, next correct 200
@Test void throttleIsPerEmailAndIp()             // R1.6 AC3: 10 wrong from remoteAddr 10.0.0.1 → correct from 10.0.0.2 → 200
@Test void unknownEmailIsThrottledToo()          // 10 wrong for nobody@example.com → 11th is 429
@Test void emailVariantsShareThrottleKey()       // Review Focus 2: 10 wrong as " ALICE@example.com " → "alice@example.com" correct → 429
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.auth.LoginThrottleTest' --tests 'com.chat.integration.ThrottleIT'`
Expected: FAIL.

- [ ] **Step 3: Implement `LoginThrottle` and wire it into `LoginService`**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(auth): per email+IP failed-login throttling with Retry-After (R1.6)"
```

---

### Task 7: Sign-out of the current session only

Requirements: R1.7 AC1, AC2, AC4. AC3 (sockets) is completed in Task 12 through the event published here.

**Files:**
- Create: `session/SessionsRevokedEvent.java`
- Modify: `session/SessionService.java`, `auth/AuthController.java`
- Test: `integration/LogoutIT.java`

**Interfaces:**
- Produces:
  - `record SessionsRevokedEvent(UUID userId, List<UUID> sessionIds)`.
  - `SessionService.revoke(UUID sessionId)` deletes the row and publishes `SessionsRevokedEvent` inside the transaction. Listeners use `AFTER_COMMIT`.
  - `POST /api/auth/logout` returns `204` and always sends `SessionCookies.clear(...)`. It revokes the current session when authenticated, and is idempotent when not.

- [ ] **Step 1: Write the failing tests**

```java
@Test @RecordApplicationEvents
void logoutRevokesOnlyCurrentSession(ApplicationEvents events) // R1.7 AC1, AC2
  // cookies A, B for alice; POST logout with A → 204, Set-Cookie "sid=; Max-Age=0"
  // user_session has exactly B's row; GET /api/me with B → 200
  // events.stream(SessionsRevokedEvent.class) has one event with sessionIds == [A.sessionId]
@Test void oldCookieIs401AfterLogout()          // R1.7 AC4: reuse A → 401
@Test void logoutWithoutSessionIsIdempotent()   // no/unknown cookie → 204 and clearing Set-Cookie
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.LogoutIT'`
Expected: FAIL (logout returns 404).

- [ ] **Step 3: Implement `revoke`, the event, and the endpoint**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(auth): sign-out revokes only the current session (R1.7)"
```

---

### Task 8: Active sessions list and remote revocation

Requirements: R2.4 AC1–AC3, R2.5 AC1, AC3, AC4. AC2 (sockets within 2 s) is completed in Task 12.

**Files:**
- Create: `session/UserAgentSummary.java`, `session/SessionController.java`
- Modify: `session/SessionService.java`
- Test: `session/UserAgentSummaryTest.java`, `integration/SessionsIT.java`

**Interfaces:**
- Produces:
  - `record UserAgentSummary(String browser, String os)` with `static UserAgentSummary parse(String userAgent)`. It uses ordered regex checks: Edge (`Edg/`) before Chrome, Opera (`OPR/`) before Chrome, Chrome, Firefox, Safari (`Version/…Safari`). For the OS: iOS (`iPhone|iPad`) before macOS, Android before Linux, then Windows and macOS. Anything else gives `"Unknown"`. This is a deliberately small parser with no library (YAGNI).
  - `SessionService.listFor(UUID userId): List<UserSession>`, ordered by `last_seen_at desc`.
  - `SessionService.revokeOwned(UUID userId, UUID sessionId): boolean` returns false when the row isn't the user's.
  - `SessionService.revokeAllExcept(UUID userId, UUID keepSessionId /* nullable */): List<UUID>` deletes and publishes one `SessionsRevokedEvent`. Tasks 10 and 11 reuse it.
  - `GET /api/me/sessions` returns `[{id, browser, os, ip, createdAt, lastSeenAt, current}]`, where `current` is `id == me.sessionId()`.
  - `DELETE /api/me/sessions/{id}` returns `204`. A session that isn't the caller's gives `404 NOT_FOUND` (non-disclosure). Revoking one's own current session is allowed and also clears the cookie.
  - `DELETE /api/me/sessions?except=current` returns `204`. When `except` is missing or not `current`, it returns `400 VALIDATION_FAILED` on field `except`, so a malformed call can never sign out every device.

- [ ] **Step 1: Write the failing tests**

```java
// UserAgentSummaryTest, @ParameterizedTest @CsvSource (UA strings abbreviated to their distinguishing tokens)
//  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36" → Chrome, Windows
//  "Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 Chrome/131.0 Safari/537.36 Edg/131.0"   → Edge, Windows
//  "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0"                 → Firefox, Linux
//  "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_7) AppleWebKit/605.1.15 Version/18.1 Safari/605.1.15" → Safari, macOS
//  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 Version/18.1 Mobile/15E148 Safari/604.1" → Safari, iOS
//  "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"  → Chrome, Android
//  "curl/8.5.0" → Unknown, Unknown;   null → Unknown, Unknown

// SessionsIT
@Test void listsOwnSessionsWithDetailsAndMarksCurrent() // R2.4 AC1, AC2
  // alice logs in twice (UAs: Chrome/Windows, Firefox/Linux); GET with 2nd cookie →
  // 2 items with browser, os, ip "127.0.0.1", createdAt, lastSeenAt; exactly one current==true, the 2nd
@Test void listContainsOnlyRequestersSessions() // R2.4 AC3: bob's GET returns only bob's single session
@Test void revokingSelectedSessionLogsItOut()   // R2.5 AC1, AC3: sessions A, B, C; B deletes A → 204;
  // A → 401; B, C → 200; SessionsRevokedEvent with [A]
@Test void cannotRevokeAnotherUsersSession()    // R2.4 AC3: bob DELETE alice's id → 404; alice still 200
@Test void signOutAllOthersKeepsOnlyCurrent()   // R2.5 AC4: A, B, C; C calls ?except=current → 204;
  // A, B → 401; C → 200; one event with {A, B}
@Test void bulkRevokeWithoutExceptIs400()       // DELETE /api/me/sessions → 400, field "except"; all sessions still valid
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.session.UserAgentSummaryTest' --tests 'com.chat.integration.SessionsIT'`
Expected: FAIL.

- [ ] **Step 3: Implement `UserAgentSummary`, the service methods and `SessionController`**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(session): active sessions list and remote revocation (R2.4, R2.5)"
```

---

### Task 9: Password change

Requirements: R1.8 AC1–AC4.

**Files:**
- Create: `auth/PasswordService.java`, `auth/dto/ChangePasswordRequest.java`
- Modify: `auth/AuthController.java`
- Test: `integration/PasswordChangeIT.java`

**Interfaces:**
- Produces:
  - `PasswordService.change(UUID userId, String currentPassword, String newPassword)`. A wrong current password throws `ApiException(WRONG_PASSWORD, "currentPassword", …)`, and the new one goes through `PasswordPolicy.check("newPassword", …)`. It does not touch sessions.
  - `POST /api/auth/password/change {currentPassword, newPassword}` returns `204`.

- [ ] **Step 1: Write the failing tests**

```java
@Test void changeWithCorrectCurrentPassword()   // R1.8 AC1: 204; login new → 200; login old → 401
@Test void wrongCurrentPasswordIs400AndHashUnchanged() // R1.8 AC2: 400 WRONG_PASSWORD field "currentPassword"; password_hash identical
@Test void otherSessionsSurviveVoluntaryChange() // R1.8 AC3: sessions A, B; change via A; B → 200, count(user_session)==2
@Test void newPasswordMustSatisfyPolicy()       // 400 VALIDATION_FAILED field "newPassword" for "short"
@Test void noForcedPeriodicChange()             // R1.8 AC4: clock +400d; fresh login with the original password → 200
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.PasswordChangeIT'`
Expected: FAIL.

- [ ] **Step 3: Implement `PasswordService` and the endpoint**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(auth): password change keeps other sessions (R1.8)"
```

---

### Task 10: Password reset via emailed link (Mailpit)

Requirements: R1.9 AC1–AC3, R1.10 AC1–AC4 (AC4's socket half is in Task 12).

**Files:**
- Create: `auth/PasswordResetToken.java`, `auth/PasswordResetTokenRepository.java`, `auth/PasswordResetService.java`, `auth/ResetMailRequested.java`, `auth/ResetMailListener.java`, `auth/dto/ResetRequest.java`, `auth/dto/ResetPasswordRequest.java`
- Modify: `auth/AuthController.java`, `session/SessionCleanupJob.java` (purge expired tokens)
- Test: `integration/PasswordResetIT.java`, `support/MailpitClient.java`

**Interfaces:**
- Consumes: `SecureTokens`, `SessionService.create`, `SessionService.revokeAllExcept`, `SessionCookies.issue`, `ChatProperties.resetTokenTtl()/baseUrl()/mailFrom()`.
- Produces:
  - `PasswordResetService.requestReset(String email)` normalizes the address and looks up an ACTIVE user, returning silently if none. Otherwise, in one transaction, it deletes that user's unused tokens (R1.10 AC3), inserts a new token with `expires_at = now + 60 min`, and publishes `ResetMailRequested(String to, String resetUrl)`, where `resetUrl = baseUrl + "/reset-password?token=" + token`.
  - `ResetMailListener` is `@Async @TransactionalEventListener(AFTER_COMMIT)` and sends through `JavaMailSender`: from `mailFrom`, subject `Reset your password`, with a text body containing `resetUrl` and the 60-minute validity. Because sending is async, request timing can't reveal whether the account exists.
  - `PasswordResetService.resetPassword(String token, String newPassword, String userAgent, String ip): CreatedSession`:
    1. Run `PasswordPolicy.check("newPassword", …)`.
    2. Consume the token with one atomic native statement: `UPDATE password_reset_token SET used_at = :now WHERE token_hash = :h AND used_at IS NULL AND expires_at > :now RETURNING user_id`. No row means `ApiException(INVALID_RESET_TOKEN)`.
    3. Re-hash the password, create a browser-session (non-persistent) session, and call `revokeAllExcept(userId, newSessionId)`.
  - `POST /api/auth/password/reset-request {email}` always returns `202` with an empty body, even for a malformed email.
  - `POST /api/auth/password/reset {token, newPassword}` returns `204` plus the `sid` cookie.
  - The `SessionCleanupJob` daily run also deletes tokens with `expires_at <= now`.
  - Test `MailpitClient(String apiBase)` provides `void clear()` (`DELETE /api/v1/messages`), `int count()`, `String latestTextTo(String email)` (search, then `GET /api/v1/message/{ID}` `.Text`), and `static String extractToken(String text)` using regex `token=([A-Za-z0-9_-]+)`.

- [ ] **Step 1: Write the failing tests**

```java
// @BeforeEach mailpit.clear()
@Test void registeredEmailReceivesSingleUseLink() // R1.9 AC1
  // reset-request alice → 202; await(5s) mailpit.count()==1;
  // latestTextTo("alice@example.com") contains "http://localhost:8080/reset-password?token="
@Test void unregisteredEmailSameResponseNoMail() // R1.9 AC2: body and status identical to the registered case; after 1s count()==0
@Test void resetUpdatesPasswordAndSignsIn()     // R1.9 AC3: POST reset {token, "new-password-1"} → 204 + sid;
  // GET /api/me with it → 200; login with new → 200; old → 401
@Test void tokenIsSingleUse()                   // R1.10 AC1: second use → 400 INVALID_RESET_TOKEN
@Test void tokenExpiresAfterTtl()               // R1.10 AC2: +59m59s works on token 1; token 2: +60m → 400
@Test void newRequestInvalidatesPreviousToken() // R1.10 AC3: request twice; first token → 400; second → 204
@Test @RecordApplicationEvents
void resetRevokesAllOtherSessions(ApplicationEvents ev) // R1.10 AC4: sessions A, B; reset → A, B 401;
  // new cookie 200; count(user_session)==1; event sessionIds == {A, B}
@Test void tokenStoredOnlyAsHash()              // token_hash == sha256(token); no column equals the token
@Test void concurrentDoubleSubmitConsumesTokenOnce() // Review Focus 5: two threads, same token →
  // sorted statuses [204, 400]; count(user_session) == 1
@Test void cleanupPurgesExpiredTokens(@Autowired SessionCleanupJob job) // +61m → purgeExpired(); count(password_reset_token)==0
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.PasswordResetIT'`
Expected: FAIL.

- [ ] **Step 3: Implement the reset service, listener and endpoints**

- [ ] **Step 4: Run the tests to verify they pass**

Run: same command as Step 2. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(auth): password reset by emailed single-use link via Mailpit (R1.9, R1.10)"
```

---

### Task 11: Account deletion and the tombstone identity

Requirements: R1.11 AC1 (plus the extension point for AC2–AC6), R1.12 AC2–AC3, R11.7 AC1 (atomicity).

**Files:**
- Create: `user/AccountDeletionService.java`, `user/AccountDeletingEvent.java`, `user/UserView.java`, `user/dto/DeleteAccountRequest.java`
- Modify: `user/MeController.java` (add `DELETE /api/me`), `session/SessionService.java` (listener), `auth/PasswordResetService.java` (listener)
- Test: `integration/AccountDeletionIT.java`, `user/UserViewTest.java`

**Interfaces:**
- Consumes: `SessionService.revokeAllExcept(userId, null)`, `AppUser.tombstone(Instant)`.
- Produces:
  - `record AccountDeletingEvent(UUID userId)` is published **synchronously inside** the deletion transaction. Listeners are plain `@EventListener`s. A listener that throws rolls the whole deletion back. Later milestones attach the room, message, DM and attachment effects of R1.11 AC2–AC6 here.
  - M1 listeners: `SessionService.onAccountDeleting` calls `revokeAllExcept(userId, null)`. `PasswordResetService.onAccountDeleting` deletes all of the user's tokens.
  - `AccountDeletionService.delete(UUID userId, String password, String confirmation)` is `@Transactional`. A wrong password throws `WRONG_PASSWORD` on field `password`. If `confirmation` doesn't exactly equal the account's username (case-sensitive), it throws `CONFIRMATION_MISMATCH` on field `confirmation`. Otherwise it publishes the event and calls `user.tombstone(now)`. The username text stays on the tombstone, and the partial unique index frees it.
  - `DELETE /api/me {password, confirmation}` returns `204` and clears the cookie.
  - `record UserView(UUID id, String username, boolean deleted)` with `static UserView of(AppUser u)`. It returns username `"deleted user"` and `deleted = true` for `DELETED` accounts. Every later API that shows an author or member must use it (R1.12 AC1).

- [ ] **Step 1: Write the failing tests**

```java
@Test void requiresCorrectPasswordAndExactUsernameConfirmation()
  // wrong password → 400 WRONG_PASSWORD field "password";
  // confirmation "alice" for username "Alice" → 400 CONFIRMATION_MISMATCH field "confirmation"; account still ACTIVE
@Test void deletionEndsAllAccessAndSessions()   // R1.11 AC1: sessions A, B; DELETE /api/me via A → 204, cookie cleared;
  // count(user_session where user_id)==0; B → 401; login → 401 INVALID_CREDENTIALS
@Test void tombstoneRetainsNoCredentials()      // R1.12 AC2: row exists; status 'DELETED'; email NULL;
  // password_hash NULL; deleted_at == clock.instant(); count(password_reset_token)==0
@Test void usernameAndEmailAreReleased()        // R1.12 AC3: re-register same email + "Alice" → 201 with a different id;
  // old row still DELETED, username "Alice"
@Test void resetTokenUnusableAfterDeletion()    // token requested before deletion → POST reset → 400 INVALID_RESET_TOKEN
@ParameterizedTest @ValueSource(strings = {"PATCH", "PUT"})
void meRejectsUsernameChange(String method)     // R1.3 AC4: {"username":"Bob"} → 405 METHOD_NOT_ALLOWED; username still "Alice"
@Test @RecordApplicationEvents
void publishesAccountDeletingEvent(ApplicationEvents ev) // exactly one AccountDeletingEvent(aliceId)
@Test void failingListenerRollsBackEverything() // R11.7 AC1: @TestConfiguration listener throws while a static flag is set
  // → 500 INTERNAL; status still ACTIVE, email/hash intact, both sessions still 200

// UserViewTest
@Test void tombstoneRendersAsDeletedUser()      // UserView.of(tombstoned "Alice") == (id, "deleted user", true)
@Test void activeUserRendersOwnName()           // ("Alice", false)
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.integration.AccountDeletionIT' --tests 'com.chat.user.UserViewTest'`
Expected: FAIL.

- [ ] **Step 3: Implement deletion, the event, the two listeners and `UserView`**

- [ ] **Step 4: Run the full server suite**

Run: `cd server && ./gradlew test`. Expected: PASS, all tests.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(user): account deletion with tombstone and AccountDeletingEvent hook (R1.11, R1.12)"
```

---

### Task 12: WebSocket handshake by cookie, and closing revoked sockets

Requirements: R2.1 AC5, R1.7 AC3, R1.10 AC4 (sockets), R2.5 AC2 (sockets closed within `PRESENCE_BUDGET`), ARCH 8.1 and 11 (Origin check).

**Files:**
- Create: `realtime/WebSocketConfig.java`, `realtime/SessionIdHandshakeInterceptor.java`, `realtime/WsSessionRegistry.java`, `realtime/SessionRevocationListener.java`
- Test: `support/WebIntegrationTestBase.java`, `support/HttpAuthClient.java`, `realtime/WebSocketSessionIT.java`

**Interfaces:**
- Consumes: `AuthPrincipal` (whose `Authentication.getName()` is the userId), `SessionsRevokedEvent`.
- Produces:
  - `WebSocketConfig` uses `@EnableWebSocketMessageBroker`. It registers the endpoint `/ws` (plain WebSocket, no SockJS) with `setAllowedOrigins(chat.baseUrl)` and the `SessionIdHandshakeInterceptor`. Configuration: simple broker on `/topic` and `/queue`, app prefix `/app`, user prefix `/user`, and `configureWebSocketTransport` with `addDecoratorFactory(registry::decorate)`. Authentication is the `SessionAuthFilter` on the HTTP upgrade request, and `/ws` is `authenticated()` (Task 2). There is no token in CONNECT.
  - `SessionIdHandshakeInterceptor` copies `AuthPrincipal.sessionId()` into handshake attribute `"chat.sessionId"`.
  - `WsSessionRegistry` holds `ConcurrentHashMap<UUID, Set<WebSocketSession>>`. Methods:
    - `WebSocketHandler decorate(WebSocketHandler h)` registers on `afterConnectionEstablished` and unregisters on `afterConnectionClosed`.
    - `int openCount(UUID sessionId)`.
    - `void closeAll(Collection<UUID> sessionIds)` closes each with `new CloseStatus(4401, "session revoked")`.
  - `SessionRevocationListener` is `@TransactionalEventListener(AFTER_COMMIT)` on `SessionsRevokedEvent`. It first sends `{type:"session.revoked", sessionId}` to `/user/{userId}/queue/session` for each revoked id, then calls `registry.closeAll(ids)`.
  - Test `WebIntegrationTestBase` is the `RANDOM_PORT` variant of `IntegrationTestBase`, with `chat.base-url=http://localhost:${local.server.port}`.
  - Test `HttpAuthClient(int port)` uses `java.net.http.HttpClient` with its own cookie jar. It fetches `/api/auth/csrf` and offers `register(email, username, pw)`, `login(email, pw): String sid`, `logout()`, `delete(path)` and `post(path, json)`. Requests send `X-XSRF-TOKEN`.
  - Test helper `StompSession connect(String sid, String origin)` uses `WebSocketStompClient(new StandardWebSocketClient())` with headers `Cookie: sid=…` and `Origin: …`. It records closure through a `CompletableFuture<Void> closed` from a decorated handler or the `StompSessionHandler.handleTransportError`.

- [ ] **Step 1: Write the failing tests**

```java
@Test void handshakeAuthenticatesWithSessionCookie() // R2.1 AC5: connect(sid, baseUrl) → connected; registry.openCount(sessionId)==1
@Test void handshakeWithoutCookieIsRejected()   // connect(null, baseUrl) → ExecutionException (HTTP 401)
@Test void handshakeFromForeignOriginIsRejected() // connect(sid, "http://evil.example") → ExecutionException (403)
@Test void logoutClosesOnlyThatSessionsSockets() // R1.7 AC3: sockets for A, B; A logs out →
  // A closed within 2s (await().atMost(2, SECONDS)); B still connected after 2s
@Test void remoteRevocationClosesSocketWithinPresenceBudget() // R2.5 AC2: B revokes A → A closed within 2s
@Test void passwordResetClosesOtherSessionsSockets() // R1.10 AC4: sockets A, B; reset completed → both closed within 2s
@Test void revokedTabIsToldWhy()                // subscriber on /user/queue/session in A receives
  // {"type":"session.revoked","sessionId": A} before the close
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd server && ./gradlew test --tests 'com.chat.realtime.WebSocketSessionIT'`
Expected: FAIL (no `/ws` endpoint).

- [ ] **Step 3: Implement the realtime classes listed in Interfaces**

- [ ] **Step 4: Run the full server suite**

Run: `cd server && ./gradlew test`. Expected: PASS, all tests.

- [ ] **Step 5: Commit**

```bash
git add server/src
git commit -m "feat(realtime): cookie-authenticated STOMP handshake, close sockets on revocation (R2.1 AC5, R2.5 AC2)"
```

---

### Task 13: Web app scaffold and authentication screens

Requirements: R1.1 AC4, R1.9 AC3 (UI), R2.2 (checkbox), R9.8 AC1–AC4, R11.8 AC1 (client sends CSRF header).

**Files:**
- Create: `web/package.json`, `web/vite.config.ts`, `web/tsconfig.json`, `web/index.html`, `web/src/main.tsx`, `web/src/test-setup.ts`
- Create: `web/src/lib/api.ts`, `web/src/app/{App,AuthProvider,RequireAuth,RedirectIfAuthenticated,Shell}.tsx`
- Create: `web/src/features/auth/{SignInPage,RegisterPage,ForgotPasswordPage,ResetPasswordPage}.tsx`, `validation.ts`
- Test: `web/src/features/auth/validation.test.ts`, `RegisterPage.test.tsx`, `SignInPage.test.tsx`, `ForgotPasswordPage.test.tsx`, `ResetPasswordPage.test.tsx`, `web/src/app/RedirectIfAuthenticated.test.tsx`

**Interfaces:**
- Consumes: the REST contract from Tasks 2–10.
- Produces:
  - `class ApiError extends Error { status: number; code: string; field?: string }`.
  - `apiFetch<T>(path: string, opts?: { method?: string; json?: unknown }): Promise<T>` uses `credentials: 'same-origin'`. For non-GET requests it adds `X-XSRF-TOKEN` from the `XSRF-TOKEN` cookie. It returns `undefined` on 204 and throws `ApiError` from the envelope.
  - `ensureCsrf(): Promise<void>` runs `GET /api/auth/csrf` once on boot.
  - `type Me = { id: string; username: string; email: string; isSystemAdmin: boolean }`.
  - `useAuth(): { me: Me | null; loading: boolean; refresh(): Promise<void>; signOut(): Promise<void> }`. `AuthProvider` loads `/api/me` on mount and treats a 401 as `me = null`.
  - Routes: `/sign-in`, `/register`, `/forgot-password`, and `/reset-password?token=` (wrapped in `RedirectIfAuthenticated`, which sends to `/`, except `/reset-password`, which works either way). `/`, `/sessions` and `/profile` are wrapped in `RequireAuth`, which sends to `/sign-in`. `Shell` renders the top bar with Sessions, a Profile link and Sign out; the remaining R9.1 entries come with their milestones.
  - `validateRegistration(v: {email; username; password; confirm}): Partial<Record<'email'|'username'|'password'|'confirm', string>>` mirrors the server rules: email shape, `^[a-zA-Z0-9_.-]{3,32}$`, 8 chars up to 72 UTF-8 bytes (`new TextEncoder().encode(p).length`), and confirm === password. Server `field` errors (409s) are displayed under the same field.
  - Fixed copy: the forgot-password confirmation is `If an account exists for that email, we've sent a reset link.`
  - `vite.config.ts`: dev proxy for `/api` and `/ws` (ws: true) to `http://localhost:8080`. `test: { environment: 'jsdom', setupFiles: './src/test-setup.ts' }`.

- [ ] **Step 1: Write the failing tests**

```ts
// validation.test.ts
it('flags confirm mismatch', () => expect(validateRegistration({email:'a@b.co', username:'abc', password:'password1', confirm:'password2'}).confirm).toBeDefined());
it('rejects usernames outside the pattern', () => ['ab','al ice','Алиса','a'.repeat(33)].forEach(u =>
   expect(validateRegistration({email:'a@b.co', username:u, password:'password1', confirm:'password1'}).username).toBeDefined()));
it('rejects passwords over 72 UTF-8 bytes', () => expect(validateRegistration({email:'a@b.co', username:'abc', password:'é'.repeat(37), confirm:'é'.repeat(37)}).password).toBeDefined());
it('accepts a valid form', () => expect(validateRegistration({email:'a@b.co', username:'a.b-c_9', password:'password', confirm:'password'})).toEqual({}));

// RegisterPage.test.tsx (vi.mock('../../lib/api'))
it('blocks submission on password mismatch (R1.1 AC4)')  // type mismatched confirm, click Register → apiFetch not called, confirm error visible
it('shows server 409 under the username field')          // apiFetch rejects ApiError(409,'USERNAME_TAKEN','username') → message near username input

// SignInPage.test.tsx
it('has email, password, keep-me-signed-in and forgot link (R9.8 AC1)')
it('sends keepSignedIn true when checked (R2.2)')         // apiFetch called with ('/api/auth/login', {method:'POST', json:{email, password, keepSignedIn:true}})

// ForgotPasswordPage.test.tsx
it('shows the neutral confirmation after submit (R9.8 AC3)') // apiFetch resolves → fixed copy shown; no mention of whether the address exists

// ResetPasswordPage.test.tsx
it('posts token from the query and enters the app (R1.9 AC3)') // at /reset-password?token=abc → POST {token:'abc', newPassword}; refresh() called; navigated to '/'

// RedirectIfAuthenticated.test.tsx
it('redirects a signed-in visitor away from /sign-in (R9.8 AC4)') // useAuth me set → renders the '/' route element
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd web && npm install && npx vitest run`
Expected: FAIL (modules not found).

- [ ] **Step 3: Implement the files listed above**

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd web && npx vitest run && npx tsc --noEmit`. Expected: all tests PASS and there are no type errors.

- [ ] **Step 5: Commit**

```bash
git add web
git commit -m "feat(web): SPA scaffold, CSRF-aware api client, auth screens (R1.1 AC4, R9.8)"
```

---

### Task 14: Sessions screen and profile (password change, delete account)

Requirements: R2.4 AC1–AC2, R2.5 AC1, AC4 (UI), R1.3 AC4, R1.8 (UI), R1.11 AC7 (modal; the room list arrives with rooms).

**Files:**
- Create: `web/src/features/sessions/SessionsPage.tsx`, `web/src/features/profile/{ProfilePage,ChangePasswordForm,DeleteAccountDialog}.tsx`
- Modify: `web/src/app/App.tsx` (routes)
- Test: `web/src/features/sessions/SessionsPage.test.tsx`, `web/src/features/profile/ProfilePage.test.tsx`

**Interfaces:**
- Consumes: `apiFetch`, `useAuth` (Task 13), and `GET/DELETE /api/me/sessions…`, `POST /api/auth/password/change`, `DELETE /api/me` (Tasks 8, 9, 11).
- Produces:
  - `SessionsPage` lists `browser · os`, `ip`, created and last-seen times (in local time, A8). The current row carries the badge `This device` and has no Revoke button. The other rows have `Revoke`, which calls `DELETE /api/me/sessions/{id}` and removes the row. The page also has a `Sign out all other sessions` button, which calls `DELETE /api/me/sessions?except=current` and reloads.
  - `ProfilePage` shows the username as plain text (not an input), then `ChangePasswordForm` (current, new, confirm), then a `Delete account` button that opens `DeleteAccountDialog`.
  - `DeleteAccountDialog({ username: string; ownedRooms: string[]; onDeleted(): void })` states that the owned rooms will be destroyed and lists `ownedRooms` by name. When the list is empty, it says the account owns no rooms. It requires the password and a typed username. Submit stays disabled until the typed value `=== username`. On success it calls `onDeleted`, which signs out locally and goes to `/sign-in`. M1 passes `ownedRooms={[]}`.

- [ ] **Step 1: Write the failing tests**

```ts
// SessionsPage.test.tsx (apiFetch mocked: GET returns two sessions, second current:true)
it('marks the requesting browser as This device (R2.4 AC2)') // badge in the row of the current session only; no Revoke in that row
it('shows browser, os, ip and times (R2.4 AC1)')
it('revokes a selected session (R2.5 AC1)')   // click Revoke on row 1 → apiFetch('/api/me/sessions/<id1>', {method:'DELETE'}); row gone
it('signs out all other sessions (R2.5 AC4)') // → apiFetch('/api/me/sessions?except=current', {method:'DELETE'})

// ProfilePage.test.tsx (useAuth mocked: me.username 'Alice')
it('renders the username read-only (R1.3 AC4)') // text 'Alice' present; no input/textbox has value 'Alice'
it('delete dialog names owned rooms and needs exact username (R1.11 AC7)')
  // render <DeleteAccountDialog username="Alice" ownedRooms={['general','dev']}/>: both names visible;
  // submit disabled after typing 'alice', enabled after 'Alice'; submit → apiFetch('/api/me', {method:'DELETE', json:{password, confirmation:'Alice'}})
it('change password posts current and new (R1.8)') // → apiFetch('/api/auth/password/change', {method:'POST', json:{currentPassword, newPassword}})
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd web && npx vitest run src/features/sessions src/features/profile`
Expected: FAIL.

- [ ] **Step 3: Implement the pages**

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd web && npx vitest run && npx tsc --noEmit`. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add web
git commit -m "feat(web): sessions screen, password change, delete-account dialog (R2.4, R2.5, R1.8, R1.11 AC7)"
```

---

### Task 15: Docker Compose stack, nginx and README

Requirements: R1.9 AC1 (Mailpit inbox on 8025 in the default environment), R12.1 AC1–AC2, R12.2 AC1, AC3, R12.7 AC1–AC2 (for M1 settings).

**Files:**
- Create: `server/Dockerfile` (multi-stage: `gradle:8-jdk21` builds `bootJar`, then `eclipse-temurin:21-jre`), `web/Dockerfile` (`node:20` build, then `nginx:1.27-alpine`), `web/nginx.conf`, `docker-compose.yml`, `.env.example`
- Modify: `README.md`, `.gitignore` (`.env`, `node_modules`, `dist`, `build`, `.gradle`)

**Interfaces:**
- Produces:
  - Compose services:
    - `postgres` runs `postgres:16-alpine` with volume `pgdata` and healthcheck `pg_isready -U chat`.
    - `mailpit` runs `axllent/mailpit` with port `8025:8025`; SMTP 1025 stays internal.
    - `app` depends on `postgres: service_healthy`. Its env is `DB_URL=jdbc:postgresql://postgres:5432/chat`, `DB_USER`, `DB_PASSWORD`, `SMTP_HOST=mailpit`, `SMTP_PORT=1025` and `APP_BASE_URL=http://localhost:8080`, each `${VAR:-default}` with dev defaults documented in `.env.example`.
    - `web` publishes `8080:80`.
    - Volumes: `pgdata`. (`filedata` arrives with attachments.)
  - `nginx.conf` serves the SPA with `try_files $uri /index.html`. `location /api/` proxies to `http://app:8080` with `proxy_set_header X-Forwarded-For $remote_addr` (this **overwrites** the header so clients can't spoof the throttle IP) and `X-Forwarded-Proto $scheme`. `location /ws` adds `proxy_http_version 1.1`, `Upgrade $http_upgrade`, `Connection "upgrade"` and `proxy_read_timeout 1h`. `client_max_body_size 21m`, sized for the later 20 MB attachments.
  - The README lists: the app URL `http://localhost:8080`, the Mailpit inbox `http://localhost:8025`, `docker compose up` as the only step, the env var table, and how to run the tests (`cd server && ./gradlew test`, `cd web && npx vitest run`). Demo credentials are added with seed data (R12.4) in a later milestone.

- [ ] **Step 1: Write the Dockerfiles, `nginx.conf`, `docker-compose.yml` and `.env.example`**

- [ ] **Step 2: Bring the stack up from clean**

Run: `docker compose down -v && docker compose up -d --build && docker compose ps`
Expected: all four services `running`, and `postgres` `healthy`.

- [ ] **Step 3: Smoke-test the reset flow end to end through nginx**

```bash
J=$(mktemp); curl -s -c $J -b $J localhost:8080/api/auth/csrf -o /dev/null
X=$(awk '/XSRF-TOKEN/{print $7}' $J)
curl -s -b $J -c $J -H "X-XSRF-TOKEN: $X" -H 'Content-Type: application/json' \
  -d '{"email":"smoke@example.com","username":"smoke","password":"password"}' localhost:8080/api/auth/register -w '%{http_code}\n'
curl -s -b $J -c $J -H "X-XSRF-TOKEN: $X" -H 'Content-Type: application/json' \
  -d '{"email":"smoke@example.com"}' localhost:8080/api/auth/password/reset-request -w '%{http_code}\n'
sleep 2; curl -s localhost:8025/api/v1/messages | grep -o 'Reset your password' | head -1
```

Expected: `201`, then `202`, then `Reset your password`. Then open `http://localhost:8080`, sign in, and check that the Sessions screen shows `This device`.

- [ ] **Step 4: Verify restart idempotency**

Run: `docker compose restart app && docker compose logs app | grep -i "flyway"`
Expected: Flyway reports the schema is up to date and no migration runs (R12.3 AC1). Registering `smoke` again returns 409 (data survived on `pgdata`).

- [ ] **Step 5: Commit**

```bash
git add docker-compose.yml .env.example .gitignore README.md server/Dockerfile web/Dockerfile web/nginx.conf
git commit -m "build: docker compose stack with nginx and Mailpit (R1.9 AC1, R12.1, R12.2, R12.7)"
```

---

## Coverage map

| Req | Tasks |
|---|---|
| R1.1 | 3 (AC1–3), 4 (AC5), 13 (AC4) |
| R1.2 | 1, 3, 4 (AC3) |
| R1.3 | 1, 3, 11 (AC4 server: 405), 14 (AC4 UI) |
| R1.4 | 3, 4 (AC3 logs) |
| R1.5 | 4 |
| R1.6 | 6 |
| R1.7 | 7, 12 (AC3) |
| R1.8 | 9, 14 |
| R1.9 | 10, 13, 15 |
| R1.10 | 10, 12 (AC4 sockets) |
| R1.11 | 11 (AC1 and hook), 14 (AC7 modal). AC2–AC6 deferred (table above) |
| R1.12 | 11 (AC2, AC3, `UserView` for AC1) |
| R2.1 | 4, 12 (AC5) |
| R2.2 | 4 (AC1–2), 5 (AC3–4) |
| R2.3 | 5 (AC1). AC2 deferred to presence |
| R2.4 | 8, 14 |
| R2.5 | 8, 12 (AC2), 14 |
| R2.6 | 5, 10 (tokens) |
