package io.sentinelpay.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.domain.model.ChainId;
import org.junit.jupiter.api.Test;

class InstrumentedChainGatewayTest {
  @Test
  void recordsBothAnRpcFailureAndAnObservedOperation() {
    ChainId chainId = new ChainId(31_337);
    ChainGateway delegate = mock(ChainGateway.class);
    when(delegate.latestBlockNumber(chainId)).thenThrow(new IllegalStateException("RPC offline"));

    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    ObservationRegistry observationRegistry = ObservationRegistry.create();
    observationRegistry
        .observationConfig()
        .observationHandler(new DefaultMeterObservationHandler(meters));
    InstrumentedChainGateway gateway =
        new InstrumentedChainGateway(
            delegate, meters, new OperationalObservation(observationRegistry));

    assertThrows(IllegalStateException.class, () -> gateway.latestBlockNumber(chainId));

    assertEquals(
        1.0,
        meters
            .get(InstrumentedChainGateway.RPC_FAILURE_METRIC)
            .tag("method", "latestBlockNumber")
            .counter()
            .count());
    assertEquals(
        1L,
        meters
            .get("sentinelpay.rpc")
            .tag("operation", "latestBlockNumber")
            .timer()
            .count());
  }
}
