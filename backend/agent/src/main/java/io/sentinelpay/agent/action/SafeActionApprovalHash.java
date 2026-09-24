package io.sentinelpay.agent.action;

import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.domain.model.RequestHash;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Canonical hash binding the approval to every security-relevant field and the exact payload. */
public final class SafeActionApprovalHash {
  private SafeActionApprovalHash() {}

  public static String compute(
      UUID actionId,
      UUID operationId,
      SafeErc20TransferDraft draft,
      PreparedTransaction transaction,
      Instant expiresAt,
      String policyVersion) {
    Objects.requireNonNull(actionId, "Action ID must not be null");
    Objects.requireNonNull(operationId, "Operation ID must not be null");
    Objects.requireNonNull(draft, "Draft must not be null");
    Objects.requireNonNull(transaction, "Prepared transaction must not be null");
    Objects.requireNonNull(expiresAt, "Expiry must not be null");
    Objects.requireNonNull(policyVersion, "Policy version must not be null");
    String canonical =
        String.join(
            "|",
            "ERC20_TRANSFER",
            actionId.toString(),
            operationId.toString(),
            draft.merchantId().value(),
            Long.toString(transaction.chainId().value()),
            transaction.signerAddress().canonical(),
            transaction.targetAddress().canonical(),
            draft.recipient().canonical(),
            draft.amount().value(),
            transaction.calldata(),
            transaction.nonce().toString(),
            transaction.gasLimit().toString(),
            transaction.maxPriorityFeePerGas().toString(),
            transaction.maxFeePerGas().toString(),
            expiresAt.toString(),
            policyVersion,
            transaction.unsignedPayloadHash());
    return RequestHash.sha256OfCanonicalUtf8(canonical).value();
  }
}
