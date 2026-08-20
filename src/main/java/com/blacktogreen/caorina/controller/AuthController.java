package com.blacktogreen.caorina.controller;

import com.blacktogreen.caorina.command.ChangePasswordCmd;
import com.blacktogreen.caorina.command.ForgotPasswordCmd;
import com.blacktogreen.caorina.command.LoginCmd;
import com.blacktogreen.caorina.command.RegisterCmd;
import com.blacktogreen.caorina.command.ResendVerificationCmd;
import com.blacktogreen.caorina.command.ResetPasswordCmd;
import com.blacktogreen.caorina.dto.AppUserDto;
import com.blacktogreen.caorina.dto.LoginResponse;
import com.blacktogreen.caorina.model.AppUser;
import com.blacktogreen.caorina.repository.AppUserRepository;
import com.blacktogreen.caorina.service.AppUserService;
import com.blacktogreen.caorina.service.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

  private final AppUserRepository userRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtService jwtService;
  private final AppUserService appUserService;

  public AuthController(
      AppUserRepository userRepository,
      PasswordEncoder passwordEncoder,
      JwtService jwtService,
      AppUserService appUserService) {
    this.userRepository = userRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtService = jwtService;
    this.appUserService = appUserService;
  }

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

    return ResponseEntity.ok(
        new LoginResponse(jwtService.generateToken(user), user.getRole().name()));
  }

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  public AppUserDto register(@RequestBody RegisterCmd cmd) {
    return appUserService.register(cmd);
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

  @PostMapping("/forgot-password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void forgotPassword(@RequestBody ForgotPasswordCmd cmd) {
    appUserService.requestPasswordReset(cmd.email());
  }

  @PostMapping("/reset-password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void resetPassword(@RequestBody ResetPasswordCmd cmd) {
    appUserService.resetPassword(cmd);
  }

  @GetMapping("/me")
  public AppUserDto me(Authentication authentication) {
    return appUserService.getByEmail(authentication.getName());
  }

  @PatchMapping("/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void changePassword(Authentication authentication, @RequestBody ChangePasswordCmd cmd) {
    appUserService.changePassword(authentication.getName(), cmd);
  }
}
