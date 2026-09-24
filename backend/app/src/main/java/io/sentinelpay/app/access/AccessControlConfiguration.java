package io.sentinelpay.app.access;

import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AccessControlConfiguration {
  @Bean
  AuthorizationService authorizationService() {
    return new DefaultAuthorizationService();
  }
}
