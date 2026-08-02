package com.blacktogreen.caorina.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.controller.ConflictException;
import com.blacktogreen.caorina.controller.NotFoundException;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.repository.AppUserRepository;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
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
  @Autowired private StubEmailService stubEmailService;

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

    assertThatThrownBy(() -> appUserService.register(new RegisterCmd("taken@tcm.fr", "password1")))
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

  @Test
  void register_shouldThrowIllegalArgument_whenEmailIsNull() {
    assertThatThrownBy(() -> appUserService.register(new RegisterCmd(null, "password1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void register_shouldThrowIllegalArgument_whenEmailIsBlank() {
    assertThatThrownBy(() -> appUserService.register(new RegisterCmd("   ", "password1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void register_shouldNormalizeEmailToLowerCase_andRejectDuplicateWithDifferentCase() {
    AppUserDto dto = appUserService.register(new RegisterCmd("Mixed@TCM.fr", "password1"));

    assertThat(dto.email()).isEqualTo("mixed@tcm.fr");

    AppUser saved = userRepository.findByEmail("mixed@tcm.fr").orElseThrow();
    assertThat(saved.getEmail()).isEqualTo("mixed@tcm.fr");

    assertThatThrownBy(() -> appUserService.register(new RegisterCmd("mixed@tcm.fr", "password1")))
        .isInstanceOf(ConflictException.class);
  }

  @Test
  void register_shouldThrowIllegalArgument_whenEmailExceedsMaxLength() {
    String tooLongEmail = "a".repeat(250) + "@tcm.fr";

    assertThatThrownBy(() -> appUserService.register(new RegisterCmd(tooLongEmail, "password1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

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
    // Push the current token's issuance far enough in the past that the resend cooldown
    // (2 minutes since the current token was issued) has elapsed, so this test can focus on
    // proving resend generates a genuinely new token, independent of the cooldown behavior
    // covered by resendVerification_shouldThrowIllegalArgument_whenCalledTwiceInARow.
    saved.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24).minusMinutes(5));
    entityManager.persist(saved);
    entityManager.flush();
    stubEmailService.clear();

    appUserService.resendVerification("resend@tcm.fr");

    AppUser updated = userRepository.findByEmail("resend@tcm.fr").orElseThrow();
    assertThat(updated.getVerificationToken()).isNotNull().isNotEqualTo(originalToken);
    assertThat(stubEmailService.getSentEmails()).hasSize(1);
    assertThat(stubEmailService.getSentEmails().get(0).verificationLink())
        .contains(updated.getVerificationToken());
  }

  @Test
  void resendVerification_shouldThrowIllegalArgument_whenCalledTwiceInARow() {
    appUserService.register(new RegisterCmd("cooldown@tcm.fr", "password1"));
    AppUser saved = userRepository.findByEmail("cooldown@tcm.fr").orElseThrow();
    // Put the registration token far enough in the past so the first resend call below is
    // itself outside the cooldown and succeeds, isolating the assertion to the SECOND call.
    saved.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24).minusMinutes(5));
    entityManager.persist(saved);
    entityManager.flush();

    appUserService.resendVerification("cooldown@tcm.fr");

    assertThatThrownBy(() -> appUserService.resendVerification("cooldown@tcm.fr"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resendVerification_shouldFindUser_whenEmailCaseDiffersFromStoredValue() {
    appUserService.register(new RegisterCmd("CaseTest@TCM.fr", "password1"));
    AppUser saved = userRepository.findByEmail("casetest@tcm.fr").orElseThrow();
    // Push the registration token's issuance outside the resend cooldown window so this
    // assertion isolates email-case normalization, not the unrelated cooldown behavior.
    saved.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24).minusMinutes(5));
    entityManager.persist(saved);
    entityManager.flush();

    assertThatCode(() -> appUserService.resendVerification("casetest@TCM.FR"))
        .doesNotThrowAnyException();
  }
}
