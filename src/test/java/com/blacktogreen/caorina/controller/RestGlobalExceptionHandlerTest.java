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

  @Test
  void handleEmailNotVerified_shouldReturn403WithMessage() {
    ResponseEntity<RestGlobalExceptionHandler.ErrorResponse> response =
        handler.handleEmailNotVerified(new EmailNotVerifiedException("adresse email non vérifiée"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getBody().getStatus()).isEqualTo(403);
    assertThat(response.getBody().getMessage()).isEqualTo("adresse email non vérifiée");
  }
}
