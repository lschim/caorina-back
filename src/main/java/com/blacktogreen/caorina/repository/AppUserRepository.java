package com.blacktogreen.caorina.repository;

import com.blacktogreen.caorina.model.AppUser;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
  Optional<AppUser> findByEmail(String email);

  Optional<AppUser> findByVerificationToken(String verificationToken);

  Optional<AppUser> findByPasswordResetToken(String passwordResetToken);
}
