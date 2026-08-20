package com.blacktogreen.caorina.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

@Getter
@NoArgsConstructor
@Entity
@Table(name = "app_user")
public class AppUser implements UserDetails {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(nullable = false, unique = true)
  private String email;

  @Setter
  @Column(nullable = false)
  private String passwordHash;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private AppUserRole role;

  @Column(nullable = false)
  private LocalDateTime createdAt;

  @Setter
  @Column(name = "email_verified", nullable = false)
  private boolean emailVerified;

  @Setter
  @Column(name = "verification_token")
  private String verificationToken;

  @Setter
  @Column(name = "verification_token_expires_at")
  private LocalDateTime verificationTokenExpiresAt;

  @Setter
  @Column(name = "password_reset_token")
  private String passwordResetToken;

  @Setter
  @Column(name = "password_reset_token_expires_at")
  private LocalDateTime passwordResetTokenExpiresAt;

  public AppUser(String email, String passwordHash, AppUserRole role) {
    this.email = email;
    this.passwordHash = passwordHash;
    this.role = role;
    this.createdAt = java.time.LocalDateTime.now();
    this.emailVerified = false;
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
  }

  @Override
  public String getPassword() {
    return passwordHash;
  }

  @Override
  public String getUsername() {
    return email;
  }
}
