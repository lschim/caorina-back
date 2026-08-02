package com.blacktogreen.caorina.service;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Profile("!test")
public class ResendEmailService implements EmailService {

  private static final Logger log = LoggerFactory.getLogger(ResendEmailService.class);

  private final RestClient restClient;
  private final String fromEmail;

  public ResendEmailService(
      RestClient.Builder builder,
      @Value("${resend.api-key}") String apiKey,
      @Value("${resend.from-email}") String fromEmail) {
    this.fromEmail = fromEmail;
    this.restClient =
        builder
            .baseUrl("https://api.resend.com")
            .defaultHeader("Authorization", "Bearer " + apiKey)
            .build();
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
}
