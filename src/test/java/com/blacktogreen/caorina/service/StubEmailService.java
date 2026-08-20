package com.blacktogreen.caorina.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("test")
public class StubEmailService implements EmailService {

  public record SentEmail(String toEmail, String verificationLink) {}

  public record SentPasswordReset(String toEmail, String resetLink) {}

  private final List<SentEmail> sentEmails = new ArrayList<>();
  private final List<SentPasswordReset> sentPasswordResets = new ArrayList<>();

  @Override
  public void sendVerificationEmail(String toEmail, String verificationLink) {
    sentEmails.add(new SentEmail(toEmail, verificationLink));
  }

  @Override
  public void sendPasswordResetEmail(String toEmail, String resetLink) {
    sentPasswordResets.add(new SentPasswordReset(toEmail, resetLink));
  }

  public List<SentEmail> getSentEmails() {
    return sentEmails;
  }

  public List<SentPasswordReset> getSentPasswordResets() {
    return sentPasswordResets;
  }

  public void clear() {
    sentEmails.clear();
    sentPasswordResets.clear();
  }
}
