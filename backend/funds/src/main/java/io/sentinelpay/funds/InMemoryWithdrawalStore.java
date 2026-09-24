package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Process-local adapter with the same idempotency and balance-lock semantics as PostgreSQL. */
public final class InMemoryWithdrawalStore implements WithdrawalStore {
  private final Map<UUID, Withdrawal> withdrawals = new ConcurrentHashMap<>();
  private final Map<IdempotencySlot, UUID> idempotencySlots = new ConcurrentHashMap<>();
  private final Map<BalanceSlot, ReentrantLock> balanceLocks = new ConcurrentHashMap<>();

  @Override
  public synchronized Optional<Withdrawal> insertIfAbsent(Withdrawal withdrawal) {
    IdempotencySlot slot =
        new IdempotencySlot(
            withdrawal.merchantId().value(), withdrawal.idempotencyKey().value());
    UUID existingId = idempotencySlots.putIfAbsent(slot, withdrawal.id());
    if (existingId != null) {
      return Optional.of(withdrawals.get(existingId));
    }
    withdrawals.put(withdrawal.id(), withdrawal);
    return Optional.empty();
  }

  @Override
  public Optional<Withdrawal> find(UUID withdrawalId) {
    return Optional.ofNullable(withdrawals.get(withdrawalId));
  }

  @Override
  public Optional<Withdrawal> findForUpdate(UUID withdrawalId) {
    return find(withdrawalId);
  }

  @Override
  public Optional<Withdrawal> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey) {
    UUID id = idempotencySlots.get(new IdempotencySlot(merchantId.value(), idempotencyKey.value()));
    return id == null ? Optional.empty() : find(id);
  }

  @Override
  public List<Withdrawal> findByMerchant(MerchantId merchantId) {
    return withdrawals.values().stream()
        .filter(withdrawal -> withdrawal.merchantId().equals(merchantId))
        .sorted(
            Comparator.comparing(Withdrawal::createdAt)
                .thenComparing(Withdrawal::id)
                .reversed())
        .toList();
  }

  @Override
  public List<Withdrawal> findTrackable() {
    return withdrawals.values().stream()
        .filter(
            withdrawal ->
                withdrawal.status() == WithdrawalStatus.SUBMISSION_PENDING
                    || withdrawal.status() == WithdrawalStatus.BROADCAST_UNKNOWN
                    || withdrawal.status() == WithdrawalStatus.CONFIRMING)
        .sorted(Comparator.comparing(Withdrawal::updatedAt))
        .toList();
  }

  @Override
  public List<Withdrawal> findByReceiptBlockHashes(
      ChainId chainId, Set<String> blockHashes) {
    Set<String> normalized =
        blockHashes.stream()
            .map(hash -> hash.toLowerCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    return withdrawals.values().stream()
        .filter(withdrawal -> withdrawal.chainId().equals(chainId))
        .filter(withdrawal -> withdrawal.receiptBlockHash() != null)
        .filter(withdrawal -> normalized.contains(withdrawal.receiptBlockHash()))
        .toList();
  }

  @Override
  public void save(Withdrawal withdrawal) {
    if (withdrawals.replace(withdrawal.id(), withdrawal) == null) {
      throw new IllegalStateException("Cannot update an unknown withdrawal");
    }
  }

  @Override
  public <T> T withBalanceLock(
      MerchantId merchantId, UUID assetId, Supplier<T> work) {
    ReentrantLock lock =
        balanceLocks.computeIfAbsent(
            new BalanceSlot(merchantId.value(), assetId), ignored -> new ReentrantLock());
    lock.lock();
    try {
      return work.get();
    } finally {
      lock.unlock();
    }
  }

  @Override
  public long countByStatus(WithdrawalStatus status) {
    return withdrawals.values().stream().filter(value -> value.status() == status).count();
  }

  private record IdempotencySlot(String merchantId, String key) {}

  private record BalanceSlot(String merchantId, UUID assetId) {}
}
