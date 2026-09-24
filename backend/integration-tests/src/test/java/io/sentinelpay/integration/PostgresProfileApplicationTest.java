package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.app.SentinelPayApplication;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.PaymentApplicationService;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Boots the real application with the postgres profile: Flyway migrations and JDBC wiring. */
@SpringBootTest(classes = SentinelPayApplication.class)
@ActiveProfiles("postgres")
@Testcontainers(disabledWithoutDocker = true)
class PostgresProfileApplicationTest {
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  @DynamicPropertySource
  static void postgresProperties(DynamicPropertyRegistry registry) {
    registry.add("sentinelpay.payment.postgres.jdbc-url", POSTGRES::getJdbcUrl);
    registry.add("sentinelpay.payment.postgres.username", POSTGRES::getUsername);
    registry.add("sentinelpay.payment.postgres.password", POSTGRES::getPassword);
  }

  @Autowired private Flyway paymentFlyway;
  @Autowired private PaymentApplicationService payments;

  @Test
  void flywayAppliesEveryVersionedMigrationAtStartup() {
    long applied =
        java.util.Arrays.stream(paymentFlyway.info().applied())
            .filter(migration -> migration.getVersion() != null)
            .count();
    assertTrue(applied >= 3, "Expected at least V1..V3 migrations, found " + applied);
  }

  @Test
  void createsAndReplaysAnIdempotentPaymentThroughTheJdbcRepository() {
    CreatePaymentCommand command = command("postgres-profile-key-00001");

    PaymentIntent created = payments.create(MERCHANT, command).payment();
    assertEquals(PaymentStatus.CREATED, created.status());

    PaymentIntent replayed = payments.create(MERCHANT, command).payment();
    assertEquals(created.id(), replayed.id());

    PaymentIntent found =
        payments.find(MERCHANT, "demo-merchant", created.id().value()).orElseThrow();
    assertEquals(PaymentStatus.CREATED, found.status());
    assertEquals("12500000", found.amount().value());
  }

  private static CreatePaymentCommand command(String idempotencyKey) {
    return new CreatePaymentCommand(
        new MerchantId("demo-merchant"),
        new IdempotencyKey(idempotencyKey),
        new ChainId(31_337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"));
  }
}
