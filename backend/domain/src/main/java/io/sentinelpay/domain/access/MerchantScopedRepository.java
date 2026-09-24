package io.sentinelpay.domain.access;

import java.util.Optional;
import java.util.UUID;

/** Repository port that makes the tenant scope mandatory for resource lookup. */
public interface MerchantScopedRepository<T> {
  Optional<T> findByMerchantIdAndId(String merchantId, UUID id);
}
