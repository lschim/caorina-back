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
