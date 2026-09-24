package io.sentinelpay.agent.action;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.Objects;

/** Strict boundary for model-produced JSON. Unknown/bypass fields fail closed. */
public final class SafeActionDraftParser {
  private static final int MAX_MODEL_OUTPUT_LENGTH = 4_096;
  private final ObjectMapper objectMapper;

  public SafeActionDraftParser(ObjectMapper objectMapper) {
    this.objectMapper =
        Objects.requireNonNull(objectMapper, "Object mapper must not be null")
            .copy()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
  }

  public SafeErc20TransferDraft parse(String modelOutput) {
    if (modelOutput == null
        || modelOutput.isBlank()
        || modelOutput.length() > MAX_MODEL_OUTPUT_LENGTH) {
      throw new InvalidSafeActionDraftException("Model draft is blank or exceeds its size limit");
    }
    try {
      ModelDraft draft = objectMapper.readValue(modelOutput, ModelDraft.class);
      if (!"ERC20_TRANSFER".equals(draft.actionType())) {
        throw new InvalidSafeActionDraftException("Only ERC20_TRANSFER is supported");
      }
      return new SafeErc20TransferDraft(
          new MerchantId(draft.merchantId()),
          new ChainId(draft.chainId()),
          EvmAddress.parse(draft.signerAddress()),
          EvmAddress.parse(draft.tokenAddress()),
          EvmAddress.parse(draft.recipient()),
          new AtomicAmount(draft.amountAtomic()));
    } catch (InvalidSafeActionDraftException exception) {
      throw exception;
    } catch (RuntimeException | java.io.IOException exception) {
      throw new InvalidSafeActionDraftException("Model draft does not match the strict schema", exception);
    }
  }

  private record ModelDraft(
      String actionType,
      String merchantId,
      long chainId,
      String signerAddress,
      String tokenAddress,
      String recipient,
      String amountAtomic) {}
}
