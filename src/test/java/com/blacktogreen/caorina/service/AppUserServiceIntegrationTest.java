package com.blacktogreen.caorina.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.command.ResetPasswordCmd;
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

  @Test
  void requestPasswordReset_shouldDoNothing_whenEmailIsUnknown() {
    stubEmailService.clear();

    assertThatCode(() -> appUserService.requestPasswordReset("nobody@tcm.fr"))
        .doesNotThrowAnyException();

    assertThat(stubEmailService.getSentPasswordResets()).isEmpty();
  }

  @Test
  void requestPasswordReset_shouldStoreTokenAndSendEmailWithLink_whenAccountExists() {
    persistVerifiedUser("forgot@tcm.fr", "secret11");
    stubEmailService.clear();

    appUserService.requestPasswordReset("forgot@tcm.fr");

    AppUser updated = userRepository.findByEmail("forgot@tcm.fr").orElseThrow();
    assertThat(updated.getPasswordResetToken()).isNotNull();
    assertThat(stubEmailService.getSentPasswordResets()).hasSize(1);
    StubEmailService.SentPasswordReset sent = stubEmailService.getSentPasswordResets().get(0);
    assertThat(sent.toEmail()).isEqualTo("forgot@tcm.fr");
    assertThat(sent.resetLink()).contains(updated.getPasswordResetToken());
  }

  @Test
  void requestPasswordReset_shouldExpireTokenOneHourAhead() {
    persistVerifiedUser("expiry@tcm.fr", "secret11");

    appUserService.requestPasswordReset("expiry@tcm.fr");

    AppUser updated = userRepository.findByEmail("expiry@tcm.fr").orElseThrow();
    assertThat(updated.getPasswordResetTokenExpiresAt())
        .isAfter(LocalDateTime.now().plusMinutes(55))
        .isBefore(LocalDateTime.now().plusMinutes(65));
  }

  @Test
  void requestPasswordReset_shouldLeaveVerificationTokenUntouched() {
    appUserService.register(new RegisterCmd("bothtokens@tcm.fr", "password1"));
    AppUser registered = userRepository.findByEmail("bothtokens@tcm.fr").orElseThrow();
    String verificationToken = registered.getVerificationToken();

    appUserService.requestPasswordReset("bothtokens@tcm.fr");

    AppUser updated = userRepository.findByEmail("bothtokens@tcm.fr").orElseThrow();
    assertThat(updated.getVerificationToken()).isEqualTo(verificationToken);
    assertThat(updated.getPasswordResetToken()).isNotNull().isNotEqualTo(verificationToken);
  }

  @Test
  void requestPasswordReset_shouldNotSendSecondEmail_whenCalledTwiceInARow() {
    persistVerifiedUser("cooldownreset@tcm.fr", "secret11");
    stubEmailService.clear();

    appUserService.requestPasswordReset("cooldownreset@tcm.fr");
    // The cooldown must stay silent: a 400 here would make an existing account distinguishable
    // from an unknown one, defeating the always-204 contract of the endpoint.
    assertThatCode(() -> appUserService.requestPasswordReset("cooldownreset@tcm.fr"))
        .doesNotThrowAnyException();

    assertThat(stubEmailService.getSentPasswordResets()).hasSize(1);
  }

  @Test
  void requestPasswordReset_shouldSendNewToken_whenCooldownHasElapsed() {
    persistVerifiedUser("secondreset@tcm.fr", "secret11");
    appUserService.requestPasswordReset("secondreset@tcm.fr");
    AppUser afterFirst = userRepository.findByEmail("secondreset@tcm.fr").orElseThrow();
    String firstToken = afterFirst.getPasswordResetToken();
    // Backdate the token's issuance (expiry minus the 1h lifetime) beyond the 2-minute cooldown.
    afterFirst.setPasswordResetTokenExpiresAt(LocalDateTime.now().plusHours(1).minusMinutes(5));
    entityManager.persist(afterFirst);
    entityManager.flush();
    stubEmailService.clear();

    appUserService.requestPasswordReset("secondreset@tcm.fr");

    AppUser updated = userRepository.findByEmail("secondreset@tcm.fr").orElseThrow();
    assertThat(updated.getPasswordResetToken()).isNotNull().isNotEqualTo(firstToken);
    assertThat(stubEmailService.getSentPasswordResets()).hasSize(1);
    assertThat(stubEmailService.getSentPasswordResets().get(0).resetLink())
        .contains(updated.getPasswordResetToken());
  }

  @Test
  void requestPasswordReset_shouldFindUser_whenEmailCaseDiffersFromStoredValue() {
    persistVerifiedUser("casereset@tcm.fr", "secret11");

    appUserService.requestPasswordReset("CaseReset@TCM.FR");

    AppUser updated = userRepository.findByEmail("casereset@tcm.fr").orElseThrow();
    assertThat(updated.getPasswordResetToken()).isNotNull();
  }

  @Test
  void resetPassword_shouldReplaceHashAndClearToken_whenTokenIsValid() {
    persistVerifiedUser("doreset@tcm.fr", "oldsecret");
    appUserService.requestPasswordReset("doreset@tcm.fr");
    String token =
        userRepository.findByEmail("doreset@tcm.fr").orElseThrow().getPasswordResetToken();

    appUserService.resetPassword(new ResetPasswordCmd(token, "brandnew1"));

    AppUser updated = userRepository.findByEmail("doreset@tcm.fr").orElseThrow();
    assertThat(passwordEncoder.matches("brandnew1", updated.getPasswordHash())).isTrue();
    assertThat(passwordEncoder.matches("oldsecret", updated.getPasswordHash())).isFalse();
    assertThat(updated.getPasswordResetToken()).isNull();
    assertThat(updated.getPasswordResetTokenExpiresAt()).isNull();
  }

  @Test
  void resetPassword_shouldThrowIllegalArgument_whenTokenIsUnknown() {
    assertThatThrownBy(
            () -> appUserService.resetPassword(new ResetPasswordCmd("not-a-token", "brandnew1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resetPassword_shouldThrowIllegalArgument_whenTokenIsExpired() {
    persistVerifiedUser("expiredreset@tcm.fr", "oldsecret");
    appUserService.requestPasswordReset("expiredreset@tcm.fr");
    AppUser user = userRepository.findByEmail("expiredreset@tcm.fr").orElseThrow();
    String token = user.getPasswordResetToken();
    user.setPasswordResetTokenExpiresAt(LocalDateTime.now().minusMinutes(1));
    entityManager.persist(user);
    entityManager.flush();

    assertThatThrownBy(() -> appUserService.resetPassword(new ResetPasswordCmd(token, "brandnew1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resetPassword_shouldThrowIllegalArgument_whenTokenIsUsedTwice() {
    persistVerifiedUser("twicereset@tcm.fr", "oldsecret");
    appUserService.requestPasswordReset("twicereset@tcm.fr");
    String token =
        userRepository.findByEmail("twicereset@tcm.fr").orElseThrow().getPasswordResetToken();
    appUserService.resetPassword(new ResetPasswordCmd(token, "brandnew1"));

    assertThatThrownBy(() -> appUserService.resetPassword(new ResetPasswordCmd(token, "another11")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resetPassword_shouldThrowIllegalArgumentAndKeepHash_whenNewPasswordIsTooShort() {
    persistVerifiedUser("shortreset@tcm.fr", "oldsecret");
    appUserService.requestPasswordReset("shortreset@tcm.fr");
    String token =
        userRepository.findByEmail("shortreset@tcm.fr").orElseThrow().getPasswordResetToken();

    assertThatThrownBy(() -> appUserService.resetPassword(new ResetPasswordCmd(token, "short")))
        .isInstanceOf(IllegalArgumentException.class);

    AppUser unchanged = userRepository.findByEmail("shortreset@tcm.fr").orElseThrow();
    assertThat(passwordEncoder.matches("oldsecret", unchanged.getPasswordHash())).isTrue();
    assertThat(unchanged.getPasswordResetToken()).isEqualTo(token);
  }

  @Test
  void resetPassword_shouldLeaveEmailVerifiedUnchanged() {
    appUserService.register(new RegisterCmd("unverifiedreset@tcm.fr", "password1"));
    appUserService.requestPasswordReset("unverifiedreset@tcm.fr");
    String token =
        userRepository.findByEmail("unverifiedreset@tcm.fr").orElseThrow().getPasswordResetToken();

    appUserService.resetPassword(new ResetPasswordCmd(token, "brandnew1"));

    AppUser updated = userRepository.findByEmail("unverifiedreset@tcm.fr").orElseThrow();
    // The hash assertion proves the reset actually ran, so isEmailVerified() staying false is a
    // real observation about the reset and not just the account's untouched initial state.
    assertThat(passwordEncoder.matches("brandnew1", updated.getPasswordHash())).isTrue();
    assertThat(updated.isEmailVerified()).isFalse();
  }

  private void persistVerifiedUser(String email, String rawPassword) {
    AppUser user = new AppUser(email, passwordEncoder.encode(rawPassword), AppUserRole.USER);
    user.setEmailVerified(true);
    entityManager.persist(user);
    entityManager.flush();
  }
}
