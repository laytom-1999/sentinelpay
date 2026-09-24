package io.sentinelpay.app.funds;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.LedgerAccountType;
import io.sentinelpay.funds.LedgerDirection;
import io.sentinelpay.funds.LedgerEntry;
import io.sentinelpay.funds.LedgerJournal;
import io.sentinelpay.funds.LedgerJournalType;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "sentinelpay.funds.assets[0].chain-id=31337",
      "sentinelpay.funds.assets[0].token-address=0x8181818181818181818181818181818181818181",
      "sentinelpay.funds.assets[0].decimals=6",
      "sentinelpay.funds.assets[0].symbol=API-USDC"
    })
@AutoConfigureMockMvc
class WithdrawalControllerTest {
  private static final MerchantId MERCHANT = new MerchantId("withdrawal-api-merchant");
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress TOKEN = address("81");
  private static final EvmAddress DESTINATION = address("82");
  private static final ActorPrincipal MERCHANT_ACTOR =
      actor("merchant-api", MERCHANT.value(), ActorRole.MERCHANT_API);
  private static final ActorPrincipal OPERATOR =
      actor("ops-operator", MERCHANT.value(), ActorRole.OPS_OPERATOR);
  private static final ActorPrincipal OTHER_MERCHANT =
      actor("other-merchant", "withdrawal-api-other", ActorRole.MERCHANT_API);

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private FundsStore funds;
  @Autowired private AssetRegistry assets;

  @BeforeEach
  void seedBalance() {
    Asset asset = assets.find(CHAIN_ID, TOKEN).orElseThrow();
    Instant now = Instant.now();
    UUID journalId = UUID.randomUUID();
    funds.appendJournal(
        new LedgerJournal(
            journalId,
            MERCHANT,
            asset.id(),
            LedgerJournalType.DEPOSIT_CREDIT,
            "withdrawal-api-seed:" + journalId,
            null,
            now,
            List.of(
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.ASSET_CLEARING,
                    null,
                    LedgerDirection.DEBIT,
                    AtomicAmount.of(BigInteger.valueOf(1_000)),
                    now),
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.MERCHANT_AVAILABLE,
                    MERCHANT,
                    LedgerDirection.CREDIT,
                    AtomicAmount.of(BigInteger.valueOf(1_000)),
                    now))));
  }

  @Test
  void createsReplaysAndExposesFrozenWithdrawalEvidence() throws Exception {
    String response =
        mvc.perform(create("withdrawal-controller-key-0001", "250"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("FUNDS_FROZEN"))
            .andExpect(jsonPath("$.amountAtomic").value("250"))
            .andExpect(jsonPath("$.freezeJournalId").isNotEmpty())
            .andExpect(jsonPath("$.timeline[0].status").value("REQUESTED"))
            .andExpect(jsonPath("$.timeline[1].status").value("FUNDS_FROZEN"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String withdrawalId = objectMapper.readTree(response).path("withdrawalId").asText();

    mvc.perform(create("withdrawal-controller-key-0001", "250"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.withdrawalId").value(withdrawalId));

    mvc.perform(
            get("/api/v1/withdrawals/{id}", withdrawalId)
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT_ACTOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tokenDecimals").value(6));

    mvc.perform(
            get("/api/v1/withdrawals/{id}/operations", withdrawalId)
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT_ACTOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void returnsStableConflictAndDoesNotRevealCrossTenantWithdrawal() throws Exception {
    String response =
        mvc.perform(create("withdrawal-controller-key-0002", "300"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String withdrawalId = objectMapper.readTree(response).path("withdrawalId").asText();

    mvc.perform(create("withdrawal-controller-key-0002", "301"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

    mvc.perform(
            get("/api/v1/withdrawals/{id}", withdrawalId)
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OTHER_MERCHANT))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void disabledDefaultProfileCannotSubmitAndFrozenFundsRemain() throws Exception {
    String response =
        mvc.perform(create("withdrawal-controller-key-0003", "350"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String withdrawalId = objectMapper.readTree(response).path("withdrawalId").asText();

    mvc.perform(
            post("/api/v1/withdrawals/{id}/submit", withdrawalId)
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPERATOR))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("CHAIN_SUBMISSION_DISABLED"));

    mvc.perform(
            get("/api/v1/withdrawals/{id}", withdrawalId)
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT_ACTOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FUNDS_FROZEN"));
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder create(
      String idempotencyKey, String amount) {
    return post("/api/v1/withdrawals")
        .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT_ACTOR)
        .header("Idempotency-Key", idempotencyKey)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            """
            {
              "chainId": 31337,
              "tokenAddress": "%s",
              "destination": "%s",
              "amountAtomic": "%s"
            }
            """
                .formatted(TOKEN.canonical(), DESTINATION.canonical(), amount));
  }

  private static ActorPrincipal actor(String id, String merchant, ActorRole role) {
    return new ActorPrincipal(
        id,
        role == ActorRole.MERCHANT_API ? ActorType.SERVICE_ACCOUNT : ActorType.HUMAN_OPERATOR,
        Set.of(role),
        Set.of(merchant),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static EvmAddress address(String octet) {
    return EvmAddress.parse("0x" + octet.repeat(20));
  }
}
