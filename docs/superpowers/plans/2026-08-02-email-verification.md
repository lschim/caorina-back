# Email Verification (Step 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Self-registered accounts must verify their email before they can log in. Add email/token fields to `AppUser`, a Resend-backed `EmailService`, verify/resend endpoints, and a login block for unverified accounts.

**Architecture:** Extend the existing `AuthController` / `AppUserService` / `AppUserRepository` / `SecurityConfig` / `RestGlobalExceptionHandler` stack from the self-registration plan. Add one new Flyway migration, three new fields on `AppUser`, a new `EmailService` interface with a `RestClient`-based Resend implementation (no new Maven dependency — `RestClient` ships with `spring-boot-starter-webmvc`), and a test-only stub implementation so integration tests never call the real Resend API.

**Tech Stack:** Java 25, Spring Boot 4.0.1 (`RestClient`, `RestClient.Builder` auto-configuration), Spring Security, Spring Data JPA, Flyway, Testcontainers (Postgres 16) + MockMvc, `MockRestServiceServer` (from `spring-boot-starter-webmvc-test`, already a dependency) for the Resend client's unit test.

## Global Constraints

- `email_verified` defaults to `FALSE` for every `AppUser` row — new registrations, admin-created accounts, and (via the migration's column default) every row that already exists in the database. No account is exempted (spec: "Modèle de données" — explicitly confirmed, including production accounts already in use).
- The `AppUser` constructor `AppUser(String email, String passwordHash, AppUserRole role)` sets `emailVerified = false` unconditionally — `AppUserService.createUser` (admin path) is not given any special-case override (spec: "AppUser").
- A verification token is a `UUID.randomUUID().toString()`, expires 24 hours after generation, and generating a new one implicitly invalidates any prior token for that account (spec: "Génération et validation du token").
- If `EmailService.sendVerificationEmail` throws, `register` and `resendVerification` must still complete successfully (account created / token generated) — log a WARN, never propagate as an HTTP error (spec: "Gestion d'erreur").
- `/auth/login` checks the password first (wrong password → 401, unchanged) and only then checks `emailVerified` (unverified + correct password → 403 via a new `EmailNotVerifiedException`) — never leak verification status through a wrong-password attempt (spec: "Blocage du login").
- `verifyEmail` does not distinguish "unknown token" from "expired token" in its error message — both produce the same `IllegalArgumentException` (spec: "`verifyEmail`").
- `ResendEmailService` must be inactive during tests (`@Profile("!test")`); `StubEmailService` (`@Profile("test")`) is the only `EmailService` bean active under the `test` Spring profile, and it must never make a network call (spec: "`EmailService` + `ResendEmailService`").
- All new integration tests use Testcontainers + MockMvc, following the existing pattern in `AuthControllerIntegrationTest` / `AppUserServiceIntegrationTest` — no mocked repository/DB (project convention).
- This plan is scoped to `caorina-back` only. The `caorina-deploy` environment-variable wiring (`RESEND_API_KEY`, `RESEND_FROM_EMAIL` in `.env.example` and `docker-compose.prod.yml`) is a separate, small follow-up in that repo — not a task in this plan.
- Work happens on the already-created branch `feature/email-verification`; each task ends with a commit on that branch.

---

## File Structure

- Create: `src/main/resources/db/migration/V6__add_email_verification.sql`
- Modify: `src/main/java/com/blacktogreen/caorina/model/AppUser.java` — add `emailVerified`, `verificationToken`, `verificationTokenExpiresAt` fields + setters; constructor sets `emailVerified = false`.
- Modify: `src/main/java/com/blacktogreen/caorina/repository/AppUserRepository.java` — add `findByVerificationToken`.
- Create: `src/main/java/com/blacktogreen/caorina/service/EmailService.java` — interface.
- Create: `src/main/java/com/blacktogreen/caorina/service/ResendEmailService.java` — Resend implementation.
- Create: `src/test/java/com/blacktogreen/caorina/service/StubEmailService.java` — test double.
- Create: `src/main/java/com/blacktogreen/caorina/controller/EmailNotVerifiedException.java`
- Modify: `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java` — add 403 handler.
- Create: `src/main/java/com/blacktogreen/caorina/command/ResendVerificationCmd.java`
- Modify: `src/main/java/com/blacktogreen/caorina/service/AppUserService.java` — modify `register`, add `verifyEmail`, `resendVerification`.
- Modify: `src/main/java/com/blacktogreen/caorina/controller/AuthController.java` — modify `login`, add `verifyEmail`, `resendVerification` endpoints.
- Modify: `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java` — permit the two new routes.
- Modify: `src/main/resources/application-dev.properties`, `src/main/resources/application-prod.properties` — add `resend.api-key`, `resend.from-email`.
- Modify: `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java`
- Modify: `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java`
- Create: `src/test/java/com/blacktogreen/caorina/service/ResendEmailServiceTest.java`

---

## Task 1: `EmailService` + `ResendEmailService` + `StubEmailService`

**Files:**
- Create: `src/main/java/com/blacktogreen/caorina/service/EmailService.java`
- Create: `src/main/java/com/blacktogreen/caorina/service/ResendEmailService.java`
- Create: `src/test/java/com/blacktogreen/caorina/service/ResendEmailServiceTest.java`
- Create: `src/test/java/com/blacktogreen/caorina/service/StubEmailService.java`
- Modify: `src/main/resources/application-dev.properties`
- Modify: `src/main/resources/application-prod.properties`

**Interfaces:**
- Produces: `EmailService.sendVerificationEmail(String toEmail, String verificationLink): void` — used by `AppUserService` in Task 4. `ResendEmailService` and `StubEmailService` are its two implementations (prod/dev vs. test).

- [ ] **Step 1: Create the `EmailService` interface**

Create `src/main/java/com/blacktogreen/caorina/service/EmailService.java`:

```java
package com.blacktogreen.caorina.service;

public interface EmailService {
  void sendVerificationEmail(String toEmail, String verificationLink);
}
```

- [ ] **Step 2: Write the failing test for `ResendEmailService`**

Create `src/test/java/com/blacktogreen/caorina/service/ResendEmailServiceTest.java`:

```java
package com.blacktogreen.caorina.service;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ResendEmailServiceTest {

  @Test
  void sendVerificationEmail_shouldPostToResendWithAuthHeaderAndBody() {
    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    server
        .expect(requestTo("https://api.resend.com/emails"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer test-api-key"))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("\"from\":\"noreply@tcm.fr\"")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("\"to\":[\"student@tcm.fr\"]")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("https://app.tcm.fr/verify-email?token=abc123")))
        .andRespond(withSuccess("{\"id\":\"email-id\"}", MediaType.APPLICATION_JSON));

    ResendEmailService service = new ResendEmailService(builder, "test-api-key", "noreply@tcm.fr");

    service.sendVerificationEmail("student@tcm.fr", "https://app.tcm.fr/verify-email?token=abc123");

    server.verify();
  }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=ResendEmailServiceTest`
Expected: FAIL to compile — `ResendEmailService` does not exist.

- [ ] **Step 4: Implement `ResendEmailService`**

Create `src/main/java/com/blacktogreen/caorina/service/ResendEmailService.java`:

```java
package com.blacktogreen.caorina.service;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Profile("!test")
public class ResendEmailService implements EmailService {

  private static final Logger log = LoggerFactory.getLogger(ResendEmailService.class);

  private final RestClient restClient;
  private final String fromEmail;

  public ResendEmailService(
      RestClient.Builder builder,
      @Value("${resend.api-key}") String apiKey,
      @Value("${resend.from-email}") String fromEmail) {
    this.fromEmail = fromEmail;
    this.restClient =
        builder
            .baseUrl("https://api.resend.com")
            .defaultHeader("Authorization", "Bearer " + apiKey)
            .build();
  }

  @Override
  public void sendVerificationEmail(String toEmail, String verificationLink) {
    Map<String, Object> body =
        Map.of(
            "from", fromEmail,
            "to", List.of(toEmail),
            "subject", "Vérifiez votre adresse email",
            "html",
                "<p>Cliquez sur ce lien pour vérifier votre adresse email : <a href=\""
                    + verificationLink
                    + "\">"
                    + verificationLink
                    + "</a></p><p>Ce lien expire dans 24 heures.</p>");

    try {
      restClient.post().uri("/emails").body(body).retrieve().toBodilessEntity();
    } catch (Exception e) {
      log.warn("Failed to send verification email to {}", toEmail, e);
    }
  }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=ResendEmailServiceTest`
Expected: PASS

- [ ] **Step 6: Create `StubEmailService`**

Create `src/test/java/com/blacktogreen/caorina/service/StubEmailService.java`:

```java
package com.blacktogreen.caorina.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("test")
public class StubEmailService implements EmailService {

  public record SentEmail(String toEmail, String verificationLink) {}

  private final List<SentEmail> sentEmails = new ArrayList<>();

  @Override
  public void sendVerificationEmail(String toEmail, String verificationLink) {
    sentEmails.add(new SentEmail(toEmail, verificationLink));
  }

  public List<SentEmail> getSentEmails() {
    return sentEmails;
  }

  public void clear() {
    sentEmails.clear();
  }
}
```

Note: this class lives under `src/test/java` (not `src/main/java`) so it is only on the classpath for tests, but it must NOT be annotated in a way that requires component scanning outside the test source root — `@Service` + `@Profile("test")` on a class already under `src/test/java` is standard Spring Boot test-double practice and will be picked up by the same `@SpringBootTest` component scan the integration tests already use.

- [ ] **Step 7: Add Resend config properties**

In `src/main/resources/application-dev.properties`, add:

```properties
resend.api-key=re_dev_placeholder_replace_with_real_key
resend.from-email=noreply@tcm.fr
```

In `src/main/resources/application-prod.properties`, add:

```properties
resend.api-key=${RESEND_API_KEY}
resend.from-email=${RESEND_FROM_EMAIL}
```

- [ ] **Step 8: Compile and run the new test suite**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=ResendEmailServiceTest`
Expected: PASS. (`StubEmailService` has no direct test yet — it's exercised via later tasks' integration tests.)

- [ ] **Step 9: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/service/EmailService.java \
        src/main/java/com/blacktogreen/caorina/service/ResendEmailService.java \
        src/test/java/com/blacktogreen/caorina/service/ResendEmailServiceTest.java \
        src/test/java/com/blacktogreen/caorina/service/StubEmailService.java \
        src/main/resources/application-dev.properties \
        src/main/resources/application-prod.properties
git commit -m "feat: add EmailService with Resend implementation and test stub"
```

---

## Task 2: `EmailNotVerifiedException` + global handler wiring

**Files:**
- Create: `src/main/java/com/blacktogreen/caorina/controller/EmailNotVerifiedException.java`
- Modify: `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java`
- Modify: `src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java` (created in the self-registration plan — check it exists first; if not, create it following the same pattern as its `handleConflict` test)

**Interfaces:**
- Produces: `EmailNotVerifiedException(String message)` (RuntimeException subclass) — thrown by `AuthController.login` in Task 5, caught by `RestGlobalExceptionHandler`, resulting in HTTP 403 with body `{"status":403,"message":"<message>"}`.

- [ ] **Step 1: Confirm `RestGlobalExceptionHandlerTest` exists**

Run: `find src/test -iname "RestGlobalExceptionHandlerTest.java"`

It was created in the self-registration plan (Task 1) with a `handleConflict_shouldReturn409WithMessage` test. Add the new test alongside it in the same file.

- [ ] **Step 2: Write the failing test**

Add to `src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java` (inside the existing class):

```java
  @Test
  void handleEmailNotVerified_shouldReturn403WithMessage() {
    ResponseEntity<RestGlobalExceptionHandler.ErrorResponse> response =
        handler.handleEmailNotVerified(new EmailNotVerifiedException("adresse email non vérifiée"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getBody().getStatus()).isEqualTo(403);
    assertThat(response.getBody().getMessage()).isEqualTo("adresse email non vérifiée");
  }
```

- [ ] **Step 3: Run test to verify it fails**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=RestGlobalExceptionHandlerTest`
Expected: FAIL to compile — `EmailNotVerifiedException` does not exist and `handleEmailNotVerified` is not defined.

- [ ] **Step 4: Create `EmailNotVerifiedException`**

Create `src/main/java/com/blacktogreen/caorina/controller/EmailNotVerifiedException.java`:

```java
package com.blacktogreen.caorina.controller;

public class EmailNotVerifiedException extends RuntimeException {
  public EmailNotVerifiedException(String message) {
    super(message);
  }
}
```

- [ ] **Step 5: Add the handler**

In `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java`, add this method right after `handleConflict(ConflictException ex)`:

```java
  @ExceptionHandler(EmailNotVerifiedException.class)
  public ResponseEntity<ErrorResponse> handleEmailNotVerified(EmailNotVerifiedException ex) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new ErrorResponse(HttpStatus.FORBIDDEN.value(), ex.getMessage()));
  }
```

- [ ] **Step 6: Run test to verify it passes**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=RestGlobalExceptionHandlerTest`
Expected: PASS (2/2)

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/controller/EmailNotVerifiedException.java \
        src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java \
        src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java
git commit -m "feat: add EmailNotVerifiedException and 403 handler"
```

---

## Task 3: Migration + `AppUser` fields + repository lookup

**Files:**
- Create: `src/main/resources/db/migration/V6__add_email_verification.sql`
- Modify: `src/main/java/com/blacktogreen/caorina/model/AppUser.java`
- Modify: `src/main/java/com/blacktogreen/caorina/repository/AppUserRepository.java`
- Test: `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java` (add one test confirming the constructor default)

**Interfaces:**
- Produces: `AppUser.isEmailVerified(): boolean`, `AppUser.setEmailVerified(boolean)`, `AppUser.getVerificationToken(): String`, `AppUser.setVerificationToken(String)`, `AppUser.getVerificationTokenExpiresAt(): LocalDateTime`, `AppUser.setVerificationTokenExpiresAt(LocalDateTime)` (Lombok-generated, `@Getter` already on the class, `@Setter` added per-field), `AppUserRepository.findByVerificationToken(String): Optional<AppUser>` — both used by `AppUserService` in Task 4.

- [ ] **Step 1: Write the failing test**

Add to `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java` (inside the existing class):

```java
  @Test
  void newAppUser_shouldDefaultToEmailNotVerified() {
    AppUserDto dto = appUserService.register(new RegisterCmd("defaultverify@tcm.fr", "password1"));

    AppUser saved = userRepository.findByEmail("defaultverify@tcm.fr").orElseThrow();
    assertThat(saved.isEmailVerified()).isFalse();
    assertThat(saved.getVerificationToken()).isNotNull();
    assertThat(saved.getVerificationTokenExpiresAt()).isNotNull();
  }
```

Note: this test currently exercises `register`, which does not yet set the token (that's Task 4) — for THIS task, only `emailVerified` will be `false`; `verificationToken`/`verificationTokenExpiresAt` will still be `null` until Task 4. Write the test now asserting only `assertThat(saved.isEmailVerified()).isFalse();` — drop the two `isNotNull()` assertions for this task, they'll be added back in Task 4's test additions. Use this narrower version:

```java
  @Test
  void newAppUser_shouldDefaultToEmailNotVerified() {
    AppUserDto dto = appUserService.register(new RegisterCmd("defaultverify@tcm.fr", "password1"));

    AppUser saved = userRepository.findByEmail("defaultverify@tcm.fr").orElseThrow();
    assertThat(saved.isEmailVerified()).isFalse();
  }
```

- [ ] **Step 2: Run test to verify it fails**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AppUserServiceIntegrationTest#newAppUser_shouldDefaultToEmailNotVerified`
Expected: FAIL to compile — `AppUser.isEmailVerified()` does not exist yet (Flyway would also fail since the column doesn't exist, but the compile error surfaces first).

- [ ] **Step 3: Create the migration**

Create `src/main/resources/db/migration/V6__add_email_verification.sql`:

```sql
ALTER TABLE app_user
    ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN verification_token VARCHAR(255),
    ADD COLUMN verification_token_expires_at TIMESTAMP;
```

- [ ] **Step 4: Add the fields to `AppUser`**

In `src/main/java/com/blacktogreen/caorina/model/AppUser.java`, add these three fields (with the existing `@Getter` on the class already generating getters; add `@Setter` per-field like `passwordHash` already has) right after the `createdAt` field:

```java
  @Setter
  @Column(name = "email_verified", nullable = false)
  private boolean emailVerified;

  @Setter
  @Column(name = "verification_token")
  private String verificationToken;

  @Setter
  @Column(name = "verification_token_expires_at")
  private LocalDateTime verificationTokenExpiresAt;
```

Update the constructor to set `emailVerified = false` explicitly (for clarity, even though `false` is the Java default for a `boolean` field — this documents the intent):

```java
  public AppUser(String email, String passwordHash, AppUserRole role) {
    this.email = email;
    this.passwordHash = passwordHash;
    this.role = role;
    this.createdAt = java.time.LocalDateTime.now();
    this.emailVerified = false;
  }
```

(`isEmailVerified()` is the Lombok-generated getter name for a `boolean` field named `emailVerified` — Lombok uses `is`-prefix for primitive `boolean` getters, not `get`-prefix.)

- [ ] **Step 5: Add the repository method**

In `src/main/java/com/blacktogreen/caorina/repository/AppUserRepository.java`, add:

```java
  Optional<AppUser> findByVerificationToken(String verificationToken);
```

- [ ] **Step 6: Run test to verify it passes**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AppUserServiceIntegrationTest`
Expected: PASS (all tests in the class, including the new one)

- [ ] **Step 7: Run the full existing test suite to check nothing broke**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test`
Expected: PASS — this migration changes `app_user`'s schema; confirm no other test assumed `email_verified` had a different default or that the column didn't exist.

- [ ] **Step 8: Commit**

```bash
git add src/main/resources/db/migration/V6__add_email_verification.sql \
        src/main/java/com/blacktogreen/caorina/model/AppUser.java \
        src/main/java/com/blacktogreen/caorina/repository/AppUserRepository.java \
        src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java
git commit -m "feat: add email verification fields to AppUser"
```

---

## Task 4: `AppUserService` — `register`, `verifyEmail`, `resendVerification`

**Files:**
- Create: `src/main/java/com/blacktogreen/caorina/command/ResendVerificationCmd.java`
- Modify: `src/main/java/com/blacktogreen/caorina/service/AppUserService.java`
- Modify: `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java`

**Interfaces:**
- Consumes: `EmailService.sendVerificationEmail(String, String)` (Task 1), `EmailNotVerifiedException` (Task 2, not used here — that's Task 5), `AppUser.setVerificationToken`/`setVerificationTokenExpiresAt`/`setEmailVerified`, `AppUserRepository.findByVerificationToken` (Task 3).
- Produces: `AppUserService.verifyEmail(String token): void`, `AppUserService.resendVerification(String email): void`, `ResendVerificationCmd(String email)` — used by `AuthController` in Task 5. `register`'s behavior changes (now sets a token and triggers an email) but its signature (`register(RegisterCmd): AppUserDto`) is unchanged.

- [ ] **Step 1: Write the failing tests**

Update the `newAppUser_shouldDefaultToEmailNotVerified` test added in Task 3 to its full form (add back the token assertions):

```java
  @Test
  void newAppUser_shouldDefaultToEmailNotVerified() {
    AppUserDto dto = appUserService.register(new RegisterCmd("defaultverify@tcm.fr", "password1"));

    AppUser saved = userRepository.findByEmail("defaultverify@tcm.fr").orElseThrow();
    assertThat(saved.isEmailVerified()).isFalse();
    assertThat(saved.getVerificationToken()).isNotNull();
    assertThat(saved.getVerificationTokenExpiresAt()).isNotNull();
    assertThat(saved.getVerificationTokenExpiresAt()).isAfter(LocalDateTime.now());
  }

  @Test
  void register_shouldSendVerificationEmailWithLinkContainingToken() {
    stubEmailService.clear();

    appUserService.register(new RegisterCmd("emailcheck@tcm.fr", "password1"));

    AppUser saved = userRepository.findByEmail("emailcheck@tcm.fr").orElseThrow();
    assertThat(stubEmailService.getSentEmails()).hasSize(1);
    StubEmailService.SentEmail sent = stubEmailService.getSentEmails().get(0);
    assertThat(sent.toEmail()).isEqualTo("emailcheck@tcm.fr");
    assertThat(sent.verificationLink()).contains(saved.getVerificationToken());
  }

  @Test
  void verifyEmail_shouldMarkVerifiedAndClearToken_whenTokenIsValid() {
    AppUserDto dto = appUserService.register(new RegisterCmd("toverify@tcm.fr", "password1"));
    AppUser saved = userRepository.findByEmail("toverify@tcm.fr").orElseThrow();
    String token = saved.getVerificationToken();

    appUserService.verifyEmail(token);

    AppUser verified = userRepository.findByEmail("toverify@tcm.fr").orElseThrow();
    assertThat(verified.isEmailVerified()).isTrue();
    assertThat(verified.getVerificationToken()).isNull();
    assertThat(verified.getVerificationTokenExpiresAt()).isNull();
  }

  @Test
  void verifyEmail_shouldThrowIllegalArgument_whenTokenIsUnknown() {
    assertThatThrownBy(() -> appUserService.verifyEmail("not-a-real-token"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void verifyEmail_shouldThrowIllegalArgument_whenTokenIsExpired() {
    appUserService.register(new RegisterCmd("expiredtoken@tcm.fr", "password1"));
    AppUser saved = userRepository.findByEmail("expiredtoken@tcm.fr").orElseThrow();
    saved.setVerificationTokenExpiresAt(LocalDateTime.now().minusMinutes(1));
    entityManager.persist(saved);
    entityManager.flush();

    assertThatThrownBy(() -> appUserService.verifyEmail(saved.getVerificationToken()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resendVerification_shouldThrowNotFound_whenEmailIsUnknown() {
    assertThatThrownBy(() -> appUserService.resendVerification("nobody@tcm.fr"))
        .isInstanceOf(NotFoundException.class);
  }

  @Test
  void resendVerification_shouldThrowIllegalArgument_whenAlreadyVerified() {
    appUserService.register(new RegisterCmd("alreadyverified@tcm.fr", "password1"));
    AppUser saved = userRepository.findByEmail("alreadyverified@tcm.fr").orElseThrow();
    appUserService.verifyEmail(saved.getVerificationToken());

    assertThatThrownBy(() -> appUserService.resendVerification("alreadyverified@tcm.fr"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resendVerification_shouldGenerateNewTokenAndSendNewEmail() {
    appUserService.register(new RegisterCmd("resend@tcm.fr", "password1"));
    AppUser saved = userRepository.findByEmail("resend@tcm.fr").orElseThrow();
    String originalToken = saved.getVerificationToken();
    stubEmailService.clear();

    appUserService.resendVerification("resend@tcm.fr");

    AppUser updated = userRepository.findByEmail("resend@tcm.fr").orElseThrow();
    assertThat(updated.getVerificationToken()).isNotNull().isNotEqualTo(originalToken);
    assertThat(stubEmailService.getSentEmails()).hasSize(1);
    assertThat(stubEmailService.getSentEmails().get(0).verificationLink())
        .contains(updated.getVerificationToken());
  }
```

Add these imports to the top of `AppUserServiceIntegrationTest.java` if not already present: `import java.time.LocalDateTime;`, `import com.blacktogreen.caorina.controller.NotFoundException;`. Also autowire the stub in the test class fields:

```java
  @Autowired private StubEmailService stubEmailService;
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AppUserServiceIntegrationTest`
Expected: FAIL to compile — `AppUserService.verifyEmail`/`resendVerification` do not exist, `ResendVerificationCmd` does not exist.

- [ ] **Step 3: Create `ResendVerificationCmd`**

Create `src/main/java/com/blacktogreen/caorina/command/ResendVerificationCmd.java`:

```java
package com.blacktogreen.caorina.command;

public record ResendVerificationCmd(String email) {}
```

- [ ] **Step 4: Implement the service changes**

The current file (from the self-registration plan) looks like this — do not restructure the existing email/password validation logic in `register`, `createUser`, `changePassword`, or `toDto`; only make the precise additions below:

```java
package com.blacktogreen.caorina.service;

import com.blacktogreen.caorina.command.ChangePasswordCmd;
import com.blacktogreen.caorina.command.CreateUserCmd;
import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.controller.ConflictException;
import com.blacktogreen.caorina.controller.NotFoundException;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.repository.AppUserRepository;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AppUserService {

  private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  private final AppUserRepository userRepository;
  private final PasswordEncoder passwordEncoder;

  public AppUserService(AppUserRepository userRepository, PasswordEncoder passwordEncoder) {
    this.userRepository = userRepository;
    this.passwordEncoder = passwordEncoder;
  }

  public AppUserDto createUser(CreateUserCmd cmd) {
    AppUser user =
        new AppUser(
            cmd.email(), passwordEncoder.encode(cmd.password()), AppUserRole.valueOf(cmd.role()));
    AppUser saved = userRepository.save(user);
    return toDto(saved);
  }

  public AppUserDto register(RegisterCmd cmd) {
    String email = cmd.email() == null ? null : cmd.email().trim().toLowerCase(Locale.ROOT);

    if (email == null || email.isBlank() || email.length() > 255) {
      throw new IllegalArgumentException("format d'email invalide");
    }
    if (!EMAIL_PATTERN.matcher(email).matches()) {
      throw new IllegalArgumentException("format d'email invalide");
    }
    validatePasswordLength(cmd.password());

    if (userRepository.findByEmail(email).isPresent()) {
      throw new ConflictException("cet email est déjà utilisé");
    }

    AppUser user = new AppUser(email, passwordEncoder.encode(cmd.password()), AppUserRole.USER);
    AppUser saved = userRepository.save(user);
    return toDto(saved);
  }

  public AppUserDto getByEmail(String email) {
    AppUser user =
        userRepository
            .findByEmail(email)
            .orElseThrow(() -> new NotFoundException("User not found: " + email));
    return toDto(user);
  }

  public void changePassword(String email, ChangePasswordCmd cmd) {
    AppUser user =
        userRepository
            .findByEmail(email)
            .orElseThrow(() -> new NotFoundException("User not found: " + email));

    if (!passwordEncoder.matches(cmd.currentPassword(), user.getPasswordHash())) {
      throw new IllegalArgumentException("mot de passe actuel incorrect");
    }
    validatePasswordLength(cmd.newPassword());

    user.setPasswordHash(passwordEncoder.encode(cmd.newPassword()));
    userRepository.save(user);
  }

  private void validatePasswordLength(String password) {
    if (password == null || password.length() < 8) {
      throw new IllegalArgumentException(
          "le nouveau mot de passe doit contenir au moins 8 caractères");
    }
  }

  private AppUserDto toDto(AppUser user) {
    return new AppUserDto(
        user.getId(), user.getEmail(), user.getRole().name(), user.getCreatedAt());
  }
}
```

Make these precise changes to that file:

1. Add imports: `java.time.LocalDateTime`, `java.util.UUID`, `org.springframework.beans.factory.annotation.Value`.
2. Add two new fields: `private final EmailService emailService;` and `private final String frontendUrl;`.
3. Change the constructor to also accept and assign them:
   ```java
   public AppUserService(
       AppUserRepository userRepository,
       PasswordEncoder passwordEncoder,
       EmailService emailService,
       @Value("${frontend.url}") String frontendUrl) {
     this.userRepository = userRepository;
     this.passwordEncoder = passwordEncoder;
     this.emailService = emailService;
     this.frontendUrl = frontendUrl;
   }
   ```
4. In `register`, right after `AppUser saved = userRepository.save(user);` and before `return toDto(saved);`, insert token generation and the email send. The full method becomes:
   ```java
   public AppUserDto register(RegisterCmd cmd) {
     String email = cmd.email() == null ? null : cmd.email().trim().toLowerCase(Locale.ROOT);

     if (email == null || email.isBlank() || email.length() > 255) {
       throw new IllegalArgumentException("format d'email invalide");
     }
     if (!EMAIL_PATTERN.matcher(email).matches()) {
       throw new IllegalArgumentException("format d'email invalide");
     }
     validatePasswordLength(cmd.password());

     if (userRepository.findByEmail(email).isPresent()) {
       throw new ConflictException("cet email est déjà utilisé");
     }

     AppUser user = new AppUser(email, passwordEncoder.encode(cmd.password()), AppUserRole.USER);
     String token = UUID.randomUUID().toString();
     user.setVerificationToken(token);
     user.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24));
     AppUser saved = userRepository.save(user);

     emailService.sendVerificationEmail(email, verificationLink(token));

     return toDto(saved);
   }
   ```
5. Add two new public methods, `verifyEmail` and `resendVerification` (place them after `register`, before `getByEmail`):
   ```java
   public void verifyEmail(String token) {
     AppUser user =
         userRepository
             .findByVerificationToken(token)
             .filter(
                 u ->
                     u.getVerificationTokenExpiresAt() != null
                         && u.getVerificationTokenExpiresAt().isAfter(LocalDateTime.now()))
             .orElseThrow(
                 () -> new IllegalArgumentException("lien de vérification invalide ou expiré"));

     user.setEmailVerified(true);
     user.setVerificationToken(null);
     user.setVerificationTokenExpiresAt(null);
     userRepository.save(user);
   }

   public void resendVerification(String email) {
     AppUser user =
         userRepository
             .findByEmail(email)
             .orElseThrow(() -> new NotFoundException("User not found: " + email));

     if (user.isEmailVerified()) {
       throw new IllegalArgumentException("cet email est déjà vérifié");
     }

     String token = UUID.randomUUID().toString();
     user.setVerificationToken(token);
     user.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24));
     userRepository.save(user);

     emailService.sendVerificationEmail(email, verificationLink(token));
   }
   ```
6. Add a new private helper, next to `validatePasswordLength`:
   ```java
   private String verificationLink(String token) {
     return frontendUrl + "/verify-email?token=" + token;
   }
   ```
7. Do NOT change `validatePasswordLength`'s message, `createUser`, `changePassword`, or `toDto` — leave them exactly as shown above. (The self-registration plan's final review flagged the "nouveau mot de passe" wording as a Minor, deferred finding — that's out of scope for this task; do not fix it here.)

- [ ] **Step 5: Run tests to verify they pass**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AppUserServiceIntegrationTest`
Expected: PASS (all tests, including the new ones)

- [ ] **Step 6: Run the full existing test suite to check nothing broke**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test`
Expected: PASS

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/command/ResendVerificationCmd.java \
        src/main/java/com/blacktogreen/caorina/service/AppUserService.java \
        src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java
git commit -m "feat: add verifyEmail and resendVerification to AppUserService"
```

---

## Task 5: `AuthController` endpoints + login block + `SecurityConfig`

**Files:**
- Modify: `src/main/java/com/blacktogreen/caorina/controller/AuthController.java`
- Modify: `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java`
- Modify: `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java`

**Interfaces:**
- Consumes: `AppUserService.verifyEmail(String): void`, `AppUserService.resendVerification(String): void` (Task 4), `ResendVerificationCmd` (Task 4), `EmailNotVerifiedException` (Task 2).
- Produces: `GET /auth/verify-email?token=...` → 204; `POST /auth/resend-verification` → 204; `/auth/login` now returns 403 for unverified accounts with correct password.

- [ ] **Step 1: Write the failing tests**

The existing `AuthControllerIntegrationTest.setUp()` creates `testUser` as `new AppUser("test@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER)` — after Task 3's constructor change, this user now defaults to `emailVerified = false`. This will break the existing `login_shouldReturn200WithToken_whenCredentialsAreValid` test and several others that rely on being able to log in as `testUser`. Fix `setUp()` first, then add the new tests.

In `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java`, change `setUp()`:

```java
  @BeforeEach
  void setUp() {
    testUser = new AppUser("test@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER);
    testUser.setEmailVerified(true);
    entityManager.persist(testUser);
    entityManager.flush();
  }
```

Then add these tests to the class:

```java
  @Test
  void login_shouldReturn403_whenEmailIsNotVerified() throws Exception {
    AppUser unverified =
        new AppUser("unverified@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER);
    entityManager.persist(unverified);
    entityManager.flush();

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"unverified@tcm.fr","password":"secret"}
                    """))
        .andExpect(status().isForbidden());
  }

  @Test
  void login_shouldReturn401_notForbidden_whenPasswordIsWrongAndEmailIsNotVerified() throws Exception {
    AppUser unverified =
        new AppUser("unverifiedwrongpw@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER);
    entityManager.persist(unverified);
    entityManager.flush();

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"unverifiedwrongpw@tcm.fr","password":"wrong"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void verifyEmail_shouldReturn204AndAllowLogin_whenTokenIsValid() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"verifyflow@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isCreated());

    AppUser registered = entityManager
        .createQuery("select u from AppUser u where u.email = :email", AppUser.class)
        .setParameter("email", "verifyflow@tcm.fr")
        .getSingleResult();
    String token = registered.getVerificationToken();

    mvc.perform(get("/auth/verify-email").param("token", token)).andExpect(status().isNoContent());

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"verifyflow@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty());
  }

  @Test
  void verifyEmail_shouldReturn400_whenTokenIsUnknown() throws Exception {
    mvc.perform(get("/auth/verify-email").param("token", "not-a-real-token"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void resendVerification_shouldReturn404_whenEmailIsUnknown() throws Exception {
    mvc.perform(
            post("/auth/resend-verification")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"nobody@tcm.fr"}
                    """))
        .andExpect(status().isNotFound());
  }

  @Test
  void resendVerification_shouldReturn400_whenAlreadyVerified() throws Exception {
    mvc.perform(
            post("/auth/resend-verification")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void resendVerification_shouldReturn204_whenEmailIsUnverified() throws Exception {
    AppUser unverified =
        new AppUser("resendflow@tcm.fr", passwordEncoder.encode("secret"), AppUserRole.USER);
    entityManager.persist(unverified);
    entityManager.flush();

    mvc.perform(
            post("/auth/resend-verification")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"resendflow@tcm.fr"}
                    """))
        .andExpect(status().isNoContent());
  }
```

Add `import com.blacktogreen.caorina.command.ResendVerificationCmd;` only if you reference the type directly (the tests above use raw JSON strings, so it isn't required).

- [ ] **Step 2: Run tests to verify they fail**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AuthControllerIntegrationTest`
Expected: FAIL — `/auth/verify-email` and `/auth/resend-verification` don't exist yet (404), and the login-block tests fail because `login` doesn't check `emailVerified` yet.

- [ ] **Step 3: Modify `login` and add the two new endpoints**

In `src/main/java/com/blacktogreen/caorina/controller/AuthController.java`, add these imports:

```java
import com.blacktogreen.caorina.command.ResendVerificationCmd;
```

Replace the `login` method and add the two new endpoints:

```java
  @PostMapping("/login")
  public ResponseEntity<LoginResponse> login(@RequestBody LoginCmd cmd) {
    AppUser user =
        userRepository
            .findByEmail(cmd.email())
            .filter(u -> passwordEncoder.matches(cmd.password(), u.getPasswordHash()))
            .orElse(null);

    if (user == null) {
      return ResponseEntity.status(401).build();
    }
    if (!user.isEmailVerified()) {
      throw new EmailNotVerifiedException("adresse email non vérifiée");
    }

    return ResponseEntity.ok(new LoginResponse(jwtService.generateToken(user), user.getRole().name()));
  }

  @GetMapping("/verify-email")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void verifyEmail(@RequestParam String token) {
    appUserService.verifyEmail(token);
  }

  @PostMapping("/resend-verification")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void resendVerification(@RequestBody ResendVerificationCmd cmd) {
    appUserService.resendVerification(cmd.email());
  }
```

Add these imports if not already present: `import com.blacktogreen.caorina.model.AppUser;`, `import com.blacktogreen.caorina.controller.EmailNotVerifiedException;` (same package, may not need an explicit import — check: `AuthController` and `EmailNotVerifiedException` are both in `com.blacktogreen.caorina.controller`, so no import is needed), `import org.springframework.web.bind.annotation.RequestParam;`.

- [ ] **Step 4: Permit the new endpoints in security config**

In `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java`, change:

```java
                auth.requestMatchers(HttpMethod.POST, "/auth/login", "/auth/register")
                    .permitAll()
```

to:

```java
                auth.requestMatchers(HttpMethod.POST, "/auth/login", "/auth/register", "/auth/resend-verification")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/auth/verify-email")
                    .permitAll()
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test -Dtest=AuthControllerIntegrationTest`
Expected: PASS (all tests, including the new ones)

- [ ] **Step 6: Run the full test suite**

Run: `export JAVA_HOME=/Users/jack/Library/Java/JavaVirtualMachines/openjdk-25/Contents/Home && ./mvnw test`
Expected: BUILD SUCCESS, all tests pass

- [ ] **Step 7: Format and commit**

```bash
make fmt
git add src/main/java/com/blacktogreen/caorina/controller/AuthController.java \
        src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java \
        src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java
git commit -m "feat: block login for unverified emails, add verify/resend endpoints"
```

---

## Final Step: Open the Pull Request

- [ ] Push the branch and open a PR for review before merge:

```bash
git push -u origin feature/email-verification
gh pr create --title "Vérification d'email (Resend)" --body "$(cat <<'EOF'
## Summary
- `EmailService` + `ResendEmailService` (via `RestClient`, aucune nouvelle dépendance Maven)
- Nouveaux champs sur `AppUser` : `emailVerified` (false par défaut, y compris pour les comptes déjà existants via la migration), `verificationToken`, `verificationTokenExpiresAt`
- `GET /auth/verify-email`, `POST /auth/resend-verification` (publics)
- `/auth/login` renvoie 403 pour un compte non vérifié (mot de passe correct) — 401 inchangé si mot de passe incorrect

## Attention avant déploiement
- Tous les comptes existants en base devront repasser par `resend-verification` + clic sur le lien avant de pouvoir se reconnecter (décision confirmée, voir spec)
- Nécessite `RESEND_API_KEY` et `RESEND_FROM_EMAIL` configurés dans `caorina-deploy` avant le déploiement (changement séparé, pas inclus dans cette PR)

## Test plan
- [ ] `./mvnw test` passe en local
- [ ] Vérifier manuellement le flow complet : register -> email (loggé/stub en dev si pas de vraie clé Resend) -> verify-email -> login
EOF
)"
```

---

## Self-Review Notes

- **Spec coverage:** migration + AppUser defaults ✓ (Task 3), EmailService/Resend/Stub ✓ (Task 1), token generation/validation ✓ (Task 4), register/verifyEmail/resendVerification ✓ (Task 4), login block + endpoints + security ✓ (Task 5), error handling (409/400/404/403) ✓ (Tasks 2, 4, 5), tests per spec ✓ (Tasks 1, 3, 4, 5), branch/PR workflow ✓ (Final Step). `caorina-deploy` config explicitly out of scope per Global Constraints, called out in the PR body instead.
- **Type consistency:** `EmailService.sendVerificationEmail(String, String)` signature identical across Task 1 (interface, `ResendEmailService`, `StubEmailService`) and Task 4 (`AppUserService` usage). `AppUserService.verifyEmail(String)` / `resendVerification(String)` signatures match between Task 4's implementation and Task 5's controller calls. `ResendVerificationCmd(String email)` used identically in Tasks 4 and 5.
- Task 3 and Task 4 both touch `newAppUser_shouldDefaultToEmailNotVerified` — Task 3 adds a narrow version, Task 4 widens it. This is intentional (Task 3 doesn't have token generation yet), called out explicitly in Task 3 Step 1 and Task 4 Step 1 so neither implementer is surprised by a test they didn't expect to already exist.
- Task 5 explicitly flags and fixes the `setUp()` breakage its own precondition (Task 3's constructor change) causes on the existing test class — without this, every pre-existing login-dependent test in `AuthControllerIntegrationTest` would fail for a reason unrelated to what that test is checking.
