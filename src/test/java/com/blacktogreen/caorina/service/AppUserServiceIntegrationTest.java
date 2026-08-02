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
  }
}
