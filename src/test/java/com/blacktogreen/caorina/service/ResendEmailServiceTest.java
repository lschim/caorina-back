package com.blacktogreen.caorina.service;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ResendEmailServiceTest {

  @Test
  void sendVerificationEmail_shouldPostToResendWithAuthHeaderAndBody() {
    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    server
        .expect(requestTo("https://api.resend.com/emails"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer test-api-key"))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(
            content().string(org.hamcrest.Matchers.containsString("\"from\":\"noreply@tcm.fr\"")))
        .andExpect(
            content().string(org.hamcrest.Matchers.containsString("\"to\":[\"student@tcm.fr\"]")))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "https://app.tcm.fr/verify-email?token=abc123")))
        .andRespond(withSuccess("{\"id\":\"email-id\"}", MediaType.APPLICATION_JSON));

    ResendEmailService service = new ResendEmailService(builder, "test-api-key", "noreply@tcm.fr");

    service.sendVerificationEmail("student@tcm.fr", "https://app.tcm.fr/verify-email?token=abc123");

    server.verify();
  }
}
