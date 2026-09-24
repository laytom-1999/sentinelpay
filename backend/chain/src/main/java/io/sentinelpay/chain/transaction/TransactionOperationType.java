package io.sentinelpay.chain.transaction;

/** Minimal operation types shared by payment now and withdrawal in Plan 19. */
public enum TransactionOperationType {
  ERC20_APPROVAL,
  PAYMENT_ROUTER_CALL,
  ERC20_TRANSFER,
  SAFE_ERC20_TRANSFER
}
