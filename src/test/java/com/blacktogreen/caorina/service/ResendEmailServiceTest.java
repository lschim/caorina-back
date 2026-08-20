package com.blacktogreen.caorina.service;

import static org.assertj.core.api.Assertions.assertThatCode;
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
    // NB: the mock RestClient is built directly here (via the package-private test constructor)
    // rather than passed through the public constructor. The public constructor now always
    // installs its own timeout-configured request factory (see I1 fix), which would otherwise
    // clobber the request factory MockRestServiceServer.bindTo(builder) installs on this same
    // builder instance, since RestClient.Builder#requestFactory simply overwrites the field.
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

    RestClient mockBoundClient =
        builder
            .baseUrl("https://api.resend.com")
            .defaultHeader("Authorization", "Bearer test-api-key")
            .build();
    ResendEmailService service = new ResendEmailService(mockBoundClient, "noreply@tcm.fr");

    service.sendVerificationEmail("student@tcm.fr", "https://app.tcm.fr/verify-email?token=abc123");

    server.verify();
  }

  @Test
  void sendPasswordResetEmail_shouldPostToResendWithResetLinkInBody() {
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
                        "https://app.tcm.fr/reset-password?token=abc123")))
        .andRespond(withSuccess("{\"id\":\"email-id\"}", MediaType.APPLICATION_JSON));

    RestClient mockBoundClient =
        builder
            .baseUrl("https://api.resend.com")
            .defaultHeader("Authorization", "Bearer test-api-key")
            .build();
    ResendEmailService service = new ResendEmailService(mockBoundClient, "noreply@tcm.fr");

    service.sendPasswordResetEmail(
        "student@tcm.fr", "https://app.tcm.fr/reset-password?token=abc123");

    server.verify();
  }

  @Test
  void constructor_shouldConfigureConnectAndReadTimeouts_withoutThrowing() {
    // Exercises the real public constructor (the one Spring uses in production), which builds
    // its RestClient with an explicit connect/read timeout request factory (I1 fix). Using a
    // real RestClient.Builder (not bound to a mock server) confirms the timeout wiring itself
    // doesn't blow up at construction time.
    assertThatCode(
            () -> new ResendEmailService(RestClient.builder(), "test-api-key", "noreply@tcm.fr"))
        .doesNotThrowAnyException();
  }
}
