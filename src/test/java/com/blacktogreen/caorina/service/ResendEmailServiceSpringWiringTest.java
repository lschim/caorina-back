package com.blacktogreen.caorina.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.blacktogreen.caorina.config.RestClientConfig;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockPropertySource;

class ResendEmailServiceSpringWiringTest {

  @Test
  void springCanInstantiateResendEmailServiceByConstructorInjection() {
    // Reproduces prod: unlike ResendEmailServiceTest (which calls `new ResendEmailService(...)`
    // directly), this actually asks a real Spring container to build the bean via constructor
    // injection — the same resolution path used when the app boots outside the "test" profile —
    // wired against the real RestClientConfig, not a test-local stand-in.
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context
          .getEnvironment()
          .getPropertySources()
          .addFirst(
              new MockPropertySource()
                  .withProperty("resend.api-key", "test-key")
                  .withProperty("resend.from-email", "noreply@tcm.fr"));
      context.register(RestClientConfig.class, ResendEmailService.class);
      context.refresh();

      assertThat(context.getBean(ResendEmailService.class)).isNotNull();
    }
  }
}
