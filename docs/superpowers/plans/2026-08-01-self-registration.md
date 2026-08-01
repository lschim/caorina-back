# Self-Registration (Step 1: No Email Verification) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let a visitor create their own `USER`-role account via a public `POST /auth/register` endpoint, without being auto-logged-in and without email verification (that comes in a later step/plan).

**Architecture:** Extend the existing `AuthController` / `AppUserService` / `AppUserRepository` stack that already backs `/auth/login`, `/auth/me`, `/auth/password`. Add one new public endpoint, one new command record, one new service method, and one new exception type wired into the existing `RestGlobalExceptionHandler`. No new entities, no schema changes.

**Tech Stack:** Java 25, Spring Boot 4.0.1, Spring Security (Argon2 `PasswordEncoder`, JWT via `JwtService`), Spring Data JPA, Testcontainers (Postgres 16) + MockMvc for integration tests.

## Global Constraints

- Self-registered accounts always get `AppUserRole.USER` — the client can never choose a role via this endpoint (spec: "Commande").
- The endpoint does not return a JWT and does not log the user in (spec: "Périmètre" — deliberate, to prep for the future email-verification gate).
- Email format is validated with a simple regex in the service layer — do not add `spring-boot-starter-validation` or `@Email`/`@NotBlank` annotations; the codebase has no Bean Validation dependency and the existing style (see `changePassword`) is manual checks that throw `IllegalArgumentException` (spec: "Service", step 1).
- Password rule is the same as `changePassword`: minimum 8 characters. Extract it into one private helper shared by both call sites — do not duplicate the check (spec: "Service", step 2).
- Duplicate email must produce `409 Conflict` via a new `ConflictException`, not `IllegalArgumentException`/400 (spec: "Gestion d'erreurs").
- All new tests use Testcontainers + MockMvc, following `AuthControllerIntegrationTest`'s existing pattern — no mocked repository/DB (project convention, see CLAUDE.md "Tests : toujours Testcontainers, jamais de mock DB").
- Work happens on the already-created branch `feature/self-registration`; each task ends with a commit on that branch.

---

## File Structure

- Create: `src/main/java/com/blacktogreen/caorina/command/RegisterCmd.java` — new command record `(String email, String password)`, no `role` field.
- Create: `src/main/java/com/blacktogreen/caorina/controller/ConflictException.java` — new exception type, same shape as `NotFoundException`.
- Modify: `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java` — add a `@ExceptionHandler(ConflictException.class)` returning 409.
- Modify: `src/main/java/com/blacktogreen/caorina/service/AppUserService.java` — add `register(RegisterCmd cmd)`, extract shared password-length validation, add email-format validation.
- Modify: `src/main/java/com/blacktogreen/caorina/controller/AuthController.java` — add `POST /register` handler.
- Modify: `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java` — permit `POST /auth/register`.
- Modify: `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java` — add the 5 tests from the spec.

---

## Task 1: `ConflictException` + global handler wiring

**Files:**
- Create: `src/main/java/com/blacktogreen/caorina/controller/ConflictException.java`
- Modify: `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java`
- Test: `src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java` (new file)

**Interfaces:**
- Produces: `ConflictException(String message)` (RuntimeException subclass) — thrown by `AppUserService.register` in Task 3, caught by `RestGlobalExceptionHandler`, resulting in HTTP 409 with body `{"status":409,"message":"<message>"}`.

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java`:

```java
package com.blacktogreen.caorina.controller;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class RestGlobalExceptionHandlerTest {

  private final RestGlobalExceptionHandler handler = new RestGlobalExceptionHandler();

  @Test
  void handleConflict_shouldReturn409WithMessage() {
    ResponseEntity<RestGlobalExceptionHandler.ErrorResponse> response =
        handler.handleConflict(new ConflictException("email déjà utilisé"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody().getStatus()).isEqualTo(409);
    assertThat(response.getBody().getMessage()).isEqualTo("email déjà utilisé");
  }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./mvnw test -Dtest=RestGlobalExceptionHandlerTest`
Expected: FAIL to compile — `ConflictException` does not exist and `handleConflict` is not defined.

- [ ] **Step 3: Create `ConflictException`**

Create `src/main/java/com/blacktogreen/caorina/controller/ConflictException.java`:

```java
package com.blacktogreen.caorina.controller;

public class ConflictException extends RuntimeException {
  public ConflictException(String message) {
    super(message);
  }
}
```

- [ ] **Step 4: Add the handler**

In `src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java`, add this method right after `handleNotFound(NotFoundException ex)`:

```java
  @ExceptionHandler(ConflictException.class)
  public ResponseEntity<ErrorResponse> handleConflict(ConflictException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(HttpStatus.CONFLICT.value(), ex.getMessage()));
  }
```

- [ ] **Step 5: Run test to verify it passes**

Run: `./mvnw test -Dtest=RestGlobalExceptionHandlerTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/controller/ConflictException.java \
        src/main/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandler.java \
        src/test/java/com/blacktogreen/caorina/controller/RestGlobalExceptionHandlerTest.java
git commit -m "feat: add ConflictException and 409 handler"
```

---

## Task 2: `RegisterCmd`

**Files:**
- Create: `src/main/java/com/blacktogreen/caorina/command/RegisterCmd.java`

No test needed — this is a plain data record with no behavior; it will be exercised by Task 3's service tests.

- [ ] **Step 1: Create the record**

Create `src/main/java/com/blacktogreen/caorina/command/RegisterCmd.java`:

```java
package com.blacktogreen.caorina.command;

public record RegisterCmd(String email, String password) {}
```

- [ ] **Step 2: Compile check**

Run: `./mvnw compile`
Expected: BUILD SUCCESS

- [ ] **Step 3: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/command/RegisterCmd.java
git commit -m "feat: add RegisterCmd"
```

---

## Task 3: `AppUserService.register` with validation

**Files:**
- Modify: `src/main/java/com/blacktogreen/caorina/service/AppUserService.java`
- Test: `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java` (new file — check first whether this file already exists; if it does, add these tests to it instead of creating a new one)

**Interfaces:**
- Consumes: `RegisterCmd(String email, String password)` (Task 2), `ConflictException(String message)` (Task 1), `AppUserRepository.findByEmail(String): Optional<AppUser>` (existing), `PasswordEncoder.encode(String): String` (existing), `AppUser(String email, String passwordHash, AppUserRole role)` constructor (existing).
- Produces: `AppUserService.register(RegisterCmd cmd): AppUserDto` — used by `AuthController` in Task 4. Also produces a private helper (call it `validatePasswordLength(String password)`) used internally by both `register` and the existing `changePassword`.

- [ ] **Step 1: Check for an existing service test file**

Run: `find src/test -iname "AppUserServiceIntegrationTest.java" -o -iname "AppUserServiceTest.java"`

If a file is found, use it for the steps below instead of creating a new one — match its existing `@SpringBootTest`/Testcontainers setup style (same pattern as `AuthControllerIntegrationTest`: `@ServiceConnection @Container static PostgreSQLContainer<?> postgres`, `@ActiveProfiles("test")`, `@Transactional`).

- [ ] **Step 2: Write the failing tests**

Create (or add to) `src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java`:

```java
package com.blacktogreen.caorina.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.controller.ConflictException;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.repository.AppUserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@Transactional
class AppUserServiceIntegrationTest {

  @ServiceConnection @Container
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private AppUserService appUserService;
  @Autowired private AppUserRepository userRepository;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private EntityManager entityManager;

  @Test
  void register_shouldCreateUserWithUserRole_whenInputIsValid() {
    AppUserDto dto = appUserService.register(new RegisterCmd("new@tcm.fr", "password1"));

    assertThat(dto.email()).isEqualTo("new@tcm.fr");
    assertThat(dto.role()).isEqualTo("USER");

    AppUser saved = userRepository.findByEmail("new@tcm.fr").orElseThrow();
    assertThat(saved.getRole()).isEqualTo(AppUserRole.USER);
    assertThat(passwordEncoder.matches("password1", saved.getPasswordHash())).isTrue();
  }

  @Test
  void register_shouldThrowConflict_whenEmailAlreadyExists() {
    AppUser existing =
        new AppUser("taken@tcm.fr", passwordEncoder.encode("secret1"), AppUserRole.USER);
    entityManager.persist(existing);
    entityManager.flush();

    assertThatThrownBy(
            () -> appUserService.register(new RegisterCmd("taken@tcm.fr", "password1")))
        .isInstanceOf(ConflictException.class);
  }

  @Test
  void register_shouldThrowIllegalArgument_whenEmailFormatIsInvalid() {
    assertThatThrownBy(() -> appUserService.register(new RegisterCmd("not-an-email", "password1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void register_shouldThrowIllegalArgument_whenPasswordIsTooShort() {
    assertThatThrownBy(() -> appUserService.register(new RegisterCmd("new2@tcm.fr", "short")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `./mvnw test -Dtest=AppUserServiceIntegrationTest`
Expected: FAIL to compile — `AppUserService.register` does not exist.

- [ ] **Step 4: Implement `register`, extract shared password validation**

Replace the full content of `src/main/java/com/blacktogreen/caorina/service/AppUserService.java` with:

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
    if (!EMAIL_PATTERN.matcher(cmd.email()).matches()) {
      throw new IllegalArgumentException("format d'email invalide");
    }
    validatePasswordLength(cmd.password());

    if (userRepository.findByEmail(cmd.email()).isPresent()) {
      throw new ConflictException("cet email est déjà utilisé");
    }

    AppUser user = new AppUser(cmd.email(), passwordEncoder.encode(cmd.password()), AppUserRole.USER);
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
    return new AppUserDto(user.getId(), user.getEmail(), user.getRole().name(), user.getCreatedAt());
  }
}
```

Note: this refactor also introduces `toDto` to deduplicate the three identical DTO-construction blocks already in the file — a straightforward cleanup while touching this code, not a new requirement.

- [ ] **Step 5: Run tests to verify they pass**

Run: `./mvnw test -Dtest=AppUserServiceIntegrationTest`
Expected: PASS (4 tests)

- [ ] **Step 6: Run the full existing test suite to check nothing broke**

Run: `./mvnw test -Dtest=AuthControllerIntegrationTest,AdminUserControllerIntegrationTest`
Expected: PASS — the `changePassword` behavior is unchanged (same validation, same message), only refactored to call the shared helper.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/blacktogreen/caorina/service/AppUserService.java \
        src/test/java/com/blacktogreen/caorina/service/AppUserServiceIntegrationTest.java
git commit -m "feat: add AppUserService.register with email/password validation"
```

---

## Task 4: `POST /auth/register` endpoint + security config

**Files:**
- Modify: `src/main/java/com/blacktogreen/caorina/controller/AuthController.java`
- Modify: `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java`
- Modify: `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java`

**Interfaces:**
- Consumes: `AppUserService.register(RegisterCmd cmd): AppUserDto` (Task 3), `RegisterCmd` (Task 2).
- Produces: `POST /auth/register` — public HTTP endpoint returning `201 Created` with an `AppUserDto` JSON body.

- [ ] **Step 1: Write the failing tests**

Add these 5 tests to `src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java` (inside the existing class, e.g. after the `changePassword_*` tests, before the closing `}`):

```java
  @Test
  void register_shouldReturn201AndCreateUserWithUserRole_whenInputIsValid() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"newuser@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.email").value("newuser@tcm.fr"))
        .andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.id").isNotEmpty());
  }

  @Test
  void register_shouldNotLogUserIn_soLoginIsStillRequiredAfterwards() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"another@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.token").doesNotExist());

    mvc.perform(
            post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"another@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty());
  }

  @Test
  void register_shouldReturn409_whenEmailAlreadyExists() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"test@tcm.fr","password":"password1"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void register_shouldReturn400_whenEmailFormatIsInvalid() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"not-an-email","password":"password1"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void register_shouldReturn400_whenPasswordIsTooShort() throws Exception {
    mvc.perform(
            post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email":"shortpass@tcm.fr","password":"short"}
                    """))
        .andExpect(status().isBadRequest());
  }
```

(`test@tcm.fr` is already created by the class's `@BeforeEach setUp()`, which is why it's reused for the 409 case.)

- [ ] **Step 2: Run tests to verify they fail**

Run: `./mvnw test -Dtest=AuthControllerIntegrationTest`
Expected: FAIL — `POST /auth/register` returns 404/401 (no such mapping, and even if mapped, not yet permitted).

- [ ] **Step 3: Add the controller method**

In `src/main/java/com/blacktogreen/caorina/controller/AuthController.java`:

Add the import:
```java
import com.blacktogreen.caorina.command.RegisterCmd;
```

Add alongside the existing `@PostMapping("/login")` method:

```java
  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  public AppUserDto register(@RequestBody RegisterCmd cmd) {
    return appUserService.register(cmd);
  }
```

- [ ] **Step 4: Permit the endpoint in security config**

In `src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java`, change:

```java
                auth.requestMatchers(HttpMethod.POST, "/auth/login")
                    .permitAll()
```

to:

```java
                auth.requestMatchers(HttpMethod.POST, "/auth/login", "/auth/register")
                    .permitAll()
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `./mvnw test -Dtest=AuthControllerIntegrationTest`
Expected: PASS (all tests, including the 5 new ones)

- [ ] **Step 6: Run the full test suite**

Run: `./mvnw test`
Expected: BUILD SUCCESS, all tests pass

- [ ] **Step 7: Format and commit**

```bash
make fmt
git add src/main/java/com/blacktogreen/caorina/controller/AuthController.java \
        src/main/java/com/blacktogreen/caorina/config/SecurityConfig.java \
        src/test/java/com/blacktogreen/caorina/controller/AuthControllerIntegrationTest.java
git commit -m "feat: add public POST /auth/register endpoint"
```

---

## Final Step: Open the Pull Request

- [ ] Push the branch and open a PR for review before merge (per project convention — prod has no CI/CD safety net):

```bash
git push -u origin feature/self-registration
gh pr create --title "Auto-création de compte (sans vérification email)" --body "$(cat <<'EOF'
## Summary
- Nouvel endpoint public `POST /auth/register` pour l'auto-inscription (rôle toujours `USER`, pas de connexion automatique)
- Email dupliqué -> 409, format email invalide / mot de passe < 8 caractères -> 400
- Étape 1 sur 2 : la vérification d'email (Resend) fera l'objet d'un PR séparé

## Test plan
- [ ] `./mvnw test` passe en local
- [ ] Vérifier manuellement `POST /auth/register` puis `POST /auth/login` avec le compte créé
EOF
)"
```

---

## Self-Review Notes

- **Spec coverage:** endpoint/permitAll ✓ (Task 4), no-role/`RegisterCmd` ✓ (Task 2), no auto-login ✓ (Task 4 test), duplicate email → 409 ✓ (Tasks 1+3+4), email format → 400 ✓ (Task 3+4), password ≥8 shared with `changePassword` ✓ (Task 3), tests per spec ✓ (Tasks 3+4), branch/PR workflow ✓ (Final Step).
- **Type consistency:** `RegisterCmd(String email, String password)` used identically in Tasks 2, 3, 4. `AppUserService.register(RegisterCmd): AppUserDto` signature matches between Task 3's implementation and Task 4's controller call.
- The email-verification step (Resend integration) is explicitly out of scope — will be its own plan once this one is merged.
