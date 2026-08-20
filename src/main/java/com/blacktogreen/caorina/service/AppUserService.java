package com.blacktogreen.caorina.service;

import com.blacktogreen.caorina.command.ChangePasswordCmd;
import com.blacktogreen.caorina.command.CreateUserCmd;
import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.command.ResetPasswordCmd;
import com.blacktogreen.caorina.controller.ConflictException;
import com.blacktogreen.caorina.controller.NotFoundException;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.repository.AppUserRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AppUserService {

  private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  private static final Duration PASSWORD_RESET_TOKEN_TTL = Duration.ofHours(1);
  private static final Duration PASSWORD_RESET_COOLDOWN = Duration.ofMinutes(2);

  private final AppUserRepository userRepository;
  private final PasswordEncoder passwordEncoder;
  private final EmailService emailService;
  private final String frontendUrl;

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
    String token = UUID.randomUUID().toString();
    user.setVerificationToken(token);
    user.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24));
    AppUser saved = userRepository.save(user);

    emailService.sendVerificationEmail(email, verificationLink(token));

    return toDto(saved);
  }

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
    String normalizedEmail = email == null ? null : email.trim().toLowerCase(Locale.ROOT);

    AppUser user =
        userRepository
            .findByEmail(normalizedEmail)
            .orElseThrow(() -> new NotFoundException("User not found: " + normalizedEmail));

    if (user.isEmailVerified()) {
      throw new IllegalArgumentException("cet email est déjà vérifié");
    }

    if (user.getVerificationTokenExpiresAt() != null) {
      LocalDateTime currentTokenIssuedAt = user.getVerificationTokenExpiresAt().minusHours(24);
      if (LocalDateTime.now().isBefore(currentTokenIssuedAt.plusMinutes(2))) {
        throw new IllegalArgumentException(
            "veuillez patienter avant de redemander un email de vérification");
      }
    }

    String token = UUID.randomUUID().toString();
    user.setVerificationToken(token);
    user.setVerificationTokenExpiresAt(LocalDateTime.now().plusHours(24));
    userRepository.save(user);

    emailService.sendVerificationEmail(normalizedEmail, verificationLink(token));
  }

  /**
   * Starts a password reset. Returns silently when the email is unknown, and also when a token was
   * issued less than {@link #PASSWORD_RESET_COOLDOWN} ago: the endpoint must answer identically in
   * every case, otherwise the response would reveal whether an account exists.
   */
  public void requestPasswordReset(String email) {
    String normalizedEmail = email == null ? null : email.trim().toLowerCase(Locale.ROOT);

    Optional<AppUser> maybeUser = userRepository.findByEmail(normalizedEmail);
    if (maybeUser.isEmpty()) {
      return;
    }

    AppUser user = maybeUser.get();
    if (isWithinPasswordResetCooldown(user)) {
      return;
    }

    String token = UUID.randomUUID().toString();
    user.setPasswordResetToken(token);
    user.setPasswordResetTokenExpiresAt(LocalDateTime.now().plus(PASSWORD_RESET_TOKEN_TTL));
    userRepository.save(user);

    emailService.sendPasswordResetEmail(normalizedEmail, passwordResetLink(token));
  }

  /**
   * Consumes a reset token and replaces the password. Deliberately leaves {@code emailVerified}
   * untouched: owning the mailbox is not the same claim as having confirmed the address, and an
   * unverified account keeps the resend-verification path available from the login screen.
   */
  public void resetPassword(ResetPasswordCmd cmd) {
    AppUser user =
        userRepository
            .findByPasswordResetToken(cmd.token())
            .filter(
                u ->
                    u.getPasswordResetTokenExpiresAt() != null
                        && u.getPasswordResetTokenExpiresAt().isAfter(LocalDateTime.now()))
            .orElseThrow(
                () -> new IllegalArgumentException("lien de réinitialisation invalide ou expiré"));

    validatePasswordLength(cmd.newPassword());

    user.setPasswordHash(passwordEncoder.encode(cmd.newPassword()));
    user.setPasswordResetToken(null);
    user.setPasswordResetTokenExpiresAt(null);
    userRepository.save(user);
  }

  private boolean isWithinPasswordResetCooldown(AppUser user) {
    LocalDateTime expiresAt = user.getPasswordResetTokenExpiresAt();
    if (expiresAt == null) {
      return false;
    }
    LocalDateTime issuedAt = expiresAt.minus(PASSWORD_RESET_TOKEN_TTL);
    return LocalDateTime.now().isBefore(issuedAt.plus(PASSWORD_RESET_COOLDOWN));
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

  private String verificationLink(String token) {
    return frontendUrl + "/verify-email?token=" + token;
  }

  private String passwordResetLink(String token) {
    return frontendUrl + "/reset-password?token=" + token;
  }

  private AppUserDto toDto(AppUser user) {
    return new AppUserDto(
        user.getId(), user.getEmail(), user.getRole().name(), user.getCreatedAt());
  }
}
