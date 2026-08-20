package com.blacktogreen.caorina.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Profile("!test")
public class ResendEmailService implements EmailService {

  private static final Logger log = LoggerFactory.getLogger(ResendEmailService.class);

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

  private final RestClient restClient;
  private final String fromEmail;

  @Autowired
  public ResendEmailService(
      RestClient.Builder builder,
      @Value("${resend.api-key}") String apiKey,
      @Value("${resend.from-email}") String fromEmail) {
    this.fromEmail = fromEmail;
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
    requestFactory.setReadTimeout(READ_TIMEOUT);
    this.restClient =
        builder
            .baseUrl("https://api.resend.com")
            .defaultHeader("Authorization", "Bearer " + apiKey)
            .requestFactory(requestFactory)
            .build();
  }

  /**
   * Test-only constructor allowing a fully pre-configured {@link RestClient} (e.g. one bound to a
   * {@code MockRestServiceServer}) to be injected directly, bypassing the timeout-configuring logic
   * in the public constructor. Package-private: used only from tests in this package.
   */
  ResendEmailService(RestClient restClient, String fromEmail) {
    this.restClient = restClient;
    this.fromEmail = fromEmail;
  }

  @Override
  public void sendVerificationEmail(String toEmail, String verificationLink) {
    Map<String, Object> body =
        Map.of(
            "from",
            fromEmail,
            "to",
            List.of(toEmail),
            "subject",
            "Vérifiez votre adresse email",
            "html",
            "<p>Cliquez sur ce lien pour vérifier votre adresse email : <a href=\""
                + verificationLink
                + "\">"
                + verificationLink
                + "</a></p><p>Ce lien expire dans 24 heures.</p>");

    try {
      restClient.post().uri("/emails").body(body).retrieve().toBodilessEntity();
    } catch (Exception e) {
      log.warn("Failed to send verification email to {}", toEmail, e);
    }
  }

  @Override
  public void sendPasswordResetEmail(String toEmail, String resetLink) {
    Map<String, Object> body =
        Map.of(
            "from",
            fromEmail,
            "to",
            List.of(toEmail),
            "subject",
            "Réinitialisation de votre mot de passe",
            "html",
            "<p>Cliquez sur ce lien pour choisir un nouveau mot de passe : <a href=\""
                + resetLink
                + "\">"
                + resetLink
                + "</a></p><p>Ce lien expire dans 1 heure."
                + " Si vous n'êtes pas à l'origine de cette demande, ignorez cet email.</p>");

    try {
      restClient.post().uri("/emails").body(body).retrieve().toBodilessEntity();
    } catch (Exception e) {
      log.warn("Failed to send password reset email to {}", toEmail, e);
    }
  }
}
