package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import io.sentinelpay.payment.PaymentApplicationService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class PaymentSchemaPostgresIntegrationTest {
  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  @Test
  void persistsMerchantScopedIdempotencyAndPaymentReads() throws Exception {
    try (Connection connection = DriverManager.getConnection(
        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
      applyPaymentMigration(connection);
    }

    PaymentApplicationService service = new PaymentApplicationService(
        new JdbcPaymentIntentRepository(dataSource()),
        new DefaultAuthorizationService(),
        Clock.fixed(Instant.parse("2026-07-30T00:00:00Z"), ZoneOffset.UTC));

    var created = service.create(merchant(), command("postgres-idempotency-key-0001", "12500000"));
    var replay = service.create(merchant(), command("postgres-idempotency-key-0001", "12500000"));

    assertEquals(created.payment().id(), replay.payment().id());
    assertEquals(
        created.payment().id(),
        service.find(merchant(), "demo-merchant", created.payment().id().value()).orElseThrow().id());
    assertThrows(
        IdempotencyKeyReusedException.class,
        () -> service.create(merchant(), command("postgres-idempotency-key-0001", "12500001")));
  }

  private static PGSimpleDataSource dataSource() {
    PGSimpleDataSource dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    return dataSource;
  }

  private static ActorPrincipal merchant() {
    return new ActorPrincipal(
        "merchant-api",
        ActorType.SERVICE_ACCOUNT,
        Set.of(ActorRole.MERCHANT_API),
        Set.of("demo-merchant"),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static CreatePaymentCommand command(String idempotencyKey, String amountAtomic) {
    return new CreatePaymentCommand(
        new MerchantId("demo-merchant"),
        new IdempotencyKey(idempotencyKey),
        new ChainId(31337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount(amountAtomic),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"));
  }

  private static void applyPaymentMigration(Connection connection) throws Exception {
    try (InputStream stream = PaymentSchemaPostgresIntegrationTest.class.getClassLoader()
        .getResourceAsStream("db/migration/V1__payment_data_contract.sql")) {
      if (stream == null) {
        throw new IllegalStateException("Payment data-contract migration was not on the classpath");
      }
      try (Statement statement = connection.createStatement()) {
        statement.execute(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
  }

}
