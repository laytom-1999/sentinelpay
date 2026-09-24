package io.sentinelpay.app.funds;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.sentinelpay.app.access.AccessDeniedAdvice;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiExceptionHandler;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.Deposit;
import io.sentinelpay.funds.DepositAddress;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.InMemoryAssetRegistry;
import io.sentinelpay.funds.InMemoryDepositAddressRegistry;
import io.sentinelpay.funds.InMemoryFundsStore;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FundsControllerTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress TOKEN = address("11");
  private static final EvmAddress RECIPIENT = address("33");
  private static final MerchantId MERCHANT = new MerchantId("merchant-a");

  private MockMvc mvc;
  private Asset asset;
  private Deposit deposit;

  @BeforeEach
  void setUp() {
    InMemoryAssetRegistry assets = new InMemoryAssetRegistry();
    InMemoryDepositAddressRegistry addresses = new InMemoryDepositAddressRegistry();
    InMemoryFundsStore funds = new InMemoryFundsStore();
    asset = Asset.enabled(CHAIN_ID, TOKEN, 6, "USDC-A");
    assets.register(asset);
    addresses.register(DepositAddress.active(MERCHANT, "wallet-main", CHAIN_ID, RECIPIENT));
    DepositService service =
        new DepositService(
            assets,
            addresses,
            funds,
            Clock.fixed(Instant.parse("2026-08-11T01:00:00Z"), ZoneOffset.UTC));
    deposit =
        service
            .detect(
                new Erc20TransferEvent(
                    new ChainEventKey(
                        CHAIN_ID,
                        new TransactionHash(hash("01")),
                        BigInteger.valueOf(4)),
                    BigInteger.TEN,
                    hash("10"),
                    TOKEN,
                    address("22"),
                    RECIPIENT,
                    BigInteger.valueOf(123_456)))
            .orElseThrow();
    service.markConfirming(deposit.id());
    service.creditFinalized(CHAIN_ID, BigInteger.TEN, 1);
    deposit = funds.findDeposit(deposit.id()).orElseThrow();

    mvc =
        MockMvcBuilders.standaloneSetup(
                new FundsController(funds, assets, new DefaultAuthorizationService()))
            .setControllerAdvice(new AccessDeniedAdvice(), new ApiExceptionHandler())
            .build();
  }

  @Test
  void exposesMerchantScopedDepositBalanceAndJournalEvidence() throws Exception {
    ActorPrincipal actor = actor("merchant-a");
    mvc.perform(
            get("/api/v1/deposits/{id}", deposit.id())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, actor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("CREDITED"))
        .andExpect(jsonPath("$.amountAtomic").value("123456"));

    mvc.perform(
            get("/api/v1/balances")
                .param("chainId", "31337")
                .param("tokenAddress", TOKEN.canonical())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, actor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.availableAtomic").value("123456"))
        .andExpect(jsonPath("$.frozenAtomic").value("0"));

    mvc.perform(
            get("/api/v1/ledger/journals")
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, actor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].debitTotalAtomic").value("123456"))
        .andExpect(jsonPath("$[0].creditTotalAtomic").value("123456"));
  }

  @Test
  void crossTenantDepositAndJournalAreNotVisible() throws Exception {
    ActorPrincipal otherTenant = actor("merchant-b");
    mvc.perform(
            get("/api/v1/deposits/{id}", deposit.id())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, otherTenant))
        .andExpect(status().isNotFound());

    mvc.perform(
            get("/api/v1/ledger/journals/{id}/entries", deposit.creditJournalId())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, otherTenant))
        .andExpect(status().isNotFound());
  }

  private static ActorPrincipal actor(String merchantId) {
    return new ActorPrincipal(
        "ops-viewer",
        ActorType.HUMAN_OPERATOR,
        Set.of(ActorRole.OPS_VIEWER),
        Set.of(merchantId),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static EvmAddress address(String octet) {
    return EvmAddress.parse("0x" + octet.repeat(20));
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
