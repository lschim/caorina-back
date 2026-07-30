package com.blacktogreen.caorina.service;

import com.blacktogreen.caorina.command.ChangePasswordCmd;
import com.blacktogreen.caorina.command.CreateUserCmd;
import com.blacktogreen.caorina.controller.NotFoundException;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.model.AppUserRole;
import com.blacktogreen.caorina.repository.AppUserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AppUserService {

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
    return new AppUserDto(
        saved.getId(), saved.getEmail(), saved.getRole().name(), saved.getCreatedAt());
  }

  public AppUserDto getByEmail(String email) {
    AppUser user =
        userRepository
            .findByEmail(email)
            .orElseThrow(() -> new NotFoundException("User not found: " + email));
    return new AppUserDto(
        user.getId(), user.getEmail(), user.getRole().name(), user.getCreatedAt());
  }

  public void changePassword(String email, ChangePasswordCmd cmd) {
    AppUser user =
        userRepository
            .findByEmail(email)
            .orElseThrow(() -> new NotFoundException("User not found: " + email));

    if (!passwordEncoder.matches(cmd.currentPassword(), user.getPasswordHash())) {
      throw new IllegalArgumentException("mot de passe actuel incorrect");
    }
    if (cmd.newPassword() == null || cmd.newPassword().length() < 8) {
      throw new IllegalArgumentException(
          "le nouveau mot de passe doit contenir au moins 8 caractères");
    }

    user.setPasswordHash(passwordEncoder.encode(cmd.newPassword()));
    userRepository.save(user);
  }
}
