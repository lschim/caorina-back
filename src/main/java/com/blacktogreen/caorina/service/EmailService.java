package com.blacktogreen.caorina.service;

public interface EmailService {
  void sendVerificationEmail(String toEmail, String verificationLink);
}
