package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** PostgreSQL-backed fixed asset allow-list with metadata conflict detection. */
public final class JdbcAssetRegistry implements AssetRegistry {
  private static final String INSERT =
      """
      insert into asset_registry (id, chain_id, token_address, decimals, symbol, enabled)
      values (?, ?, ?, ?, ?, ?)
      on conflict (chain_id, token_address) do nothing
      """;
  private static final String SELECT_BY_KEY =
      "select * from asset_registry where chain_id = ? and token_address = ?";
  private static final String SELECT_BY_ID = "select * from asset_registry where id = ?";
  private static final String SELECT_ENABLED =
      "select * from asset_registry where chain_id = ? and enabled order by token_address";

  private final JdbcTransactionManager transactions;

  public JdbcAssetRegistry(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public void register(Asset asset) {
    transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                  statement.setObject(1, asset.id());
                  statement.setLong(2, asset.chainId().value());
                  statement.setString(3, asset.tokenAddress().canonical());
                  statement.setInt(4, asset.decimals());
                  statement.setString(5, asset.symbol());
                  statement.setBoolean(6, asset.enabled());
                  statement.executeUpdate();
                }
                return null;
              });
          Asset persisted = find(asset.chainId(), asset.tokenAddress()).orElseThrow();
          if (!persisted.equals(asset)) {
            throw new IllegalArgumentException("Asset metadata conflicts with the registered allow-list");
          }
        });
  }

  @Override
  public Optional<Asset> find(ChainId chainId, EvmAddress tokenAddress) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_KEY)) {
            statement.setLong(1, chainId.value());
            statement.setString(2, tokenAddress.canonical());
            try (ResultSet rows = statement.executeQuery()) {
              return rows.next() ? Optional.of(read(rows)) : Optional.empty();
            }
          }
        });
  }

  @Override
  public Optional<Asset> findById(UUID assetId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_BY_ID)) {
            statement.setObject(1, assetId);
            try (ResultSet rows = statement.executeQuery()) {
              return rows.next() ? Optional.of(read(rows)) : Optional.empty();
            }
          }
        });
  }

  @Override
  public List<Asset> findEnabledByChain(ChainId chainId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_ENABLED)) {
            statement.setLong(1, chainId.value());
            try (ResultSet rows = statement.executeQuery()) {
              List<Asset> assets = new ArrayList<>();
              while (rows.next()) {
                assets.add(read(rows));
              }
              return List.copyOf(assets);
            }
          }
        });
  }

  private static Asset read(ResultSet rows) throws java.sql.SQLException {
    return new Asset(
        rows.getObject("id", UUID.class),
        new ChainId(rows.getLong("chain_id")),
        EvmAddress.parse(rows.getString("token_address")),
        rows.getInt("decimals"),
        rows.getString("symbol"),
        rows.getBoolean("enabled"));
  }
}
