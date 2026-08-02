package com.blacktogreen.caorina.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("test")
public class StubEmailService implements EmailService {

  public record SentEmail(String toEmail, String verificationLink) {}

  private final List<SentEmail> sentEmails = new ArrayList<>();

  @Override
  public void sendVerificationEmail(String toEmail, String verificationLink) {
    sentEmails.add(new SentEmail(toEmail, verificationLink));
  }

  public List<SentEmail> getSentEmails() {
    return sentEmails;
  }

  public void clear() {
    sentEmails.clear();
  }
}
