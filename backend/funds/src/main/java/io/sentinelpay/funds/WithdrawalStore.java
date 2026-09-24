package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Persistence boundary for idempotent withdrawal lifecycle and merchant-asset balance locking. */
public interface WithdrawalStore {
  /** Empty means inserted; present means the merchant-scoped idempotency key already existed. */
  Optional<Withdrawal> insertIfAbsent(Withdrawal withdrawal);

  Optional<Withdrawal> find(UUID withdrawalId);

  Optional<Withdrawal> findForUpdate(UUID withdrawalId);

  Optional<Withdrawal> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey);

  List<Withdrawal> findByMerchant(MerchantId merchantId);

  List<Withdrawal> findTrackable();

  List<Withdrawal> findByReceiptBlockHashes(ChainId chainId, Set<String> blockHashes);

  void save(Withdrawal withdrawal);

  <T> T withBalanceLock(MerchantId merchantId, UUID assetId, Supplier<T> work);

  long countByStatus(WithdrawalStatus status);
}
