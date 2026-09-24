package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** PostgreSQL deposit-address allow-list; one chain address can belong to only one merchant. */
public final class JdbcDepositAddressRegistry implements DepositAddressRegistry {
  private static final String INSERT =
      """
      insert into deposit_address_registry (
        id, merchant_id, wallet_reference, chain_id, address, active)
      values (?, ?, ?, ?, ?, ?)
      on conflict (chain_id, address) do nothing
      """;
  private static final String SELECT =
      "select * from deposit_address_registry where chain_id = ? and address = ?";

  private final JdbcTransactionManager transactions;

  public JdbcDepositAddressRegistry(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public void register(DepositAddress address) {
    transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                  statement.setObject(1, address.id());
                  statement.setString(2, address.merchantId().value());
                  statement.setString(3, address.walletReference());
                  statement.setLong(4, address.chainId().value());
                  statement.setString(5, address.address().canonical());
                  statement.setBoolean(6, address.active());
                  statement.executeUpdate();
                }
                return null;
              });
          DepositAddress persisted =
              findIncludingInactive(address.chainId(), address.address()).orElseThrow();
          if (!persisted.equals(address)) {
            throw new IllegalArgumentException(
                "Deposit address already belongs to different metadata");
          }
        });
  }

  @Override
  public Optional<DepositAddress> find(ChainId chainId, EvmAddress address) {
    return findIncludingInactive(chainId, address).filter(DepositAddress::active);
  }

  private Optional<DepositAddress> findIncludingInactive(ChainId chainId, EvmAddress address) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT)) {
            statement.setLong(1, chainId.value());
            statement.setString(2, address.canonical());
            try (ResultSet rows = statement.executeQuery()) {
              if (!rows.next()) {
                return Optional.empty();
              }
              return Optional.of(
                  new DepositAddress(
                      rows.getObject("id", UUID.class),
                      new MerchantId(rows.getString("merchant_id")),
                      rows.getString("wallet_reference"),
                      new ChainId(rows.getLong("chain_id")),
                      EvmAddress.parse(rows.getString("address")),
                      rows.getBoolean("active")));
            }
          }
        });
  }
}
