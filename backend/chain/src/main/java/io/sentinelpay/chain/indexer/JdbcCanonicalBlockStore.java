package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/** PostgreSQL adapter retaining canonical headers and orphaned reorg evidence. */
public final class JdbcCanonicalBlockStore implements CanonicalBlockStore {
  private static final String UPSERT_CANONICAL =
      """
      insert into chain_block (chain_id, block_number, block_hash, parent_hash, canonical, observed_at)
      values (?, ?, ?, ?, true, now())
      on conflict (chain_id, block_number, block_hash) do update
         set canonical = true, observed_at = now()
      """;
  private static final String FIND_CANONICAL_BY_NUMBER =
      """
      select block_number, block_hash, parent_hash
        from chain_block
       where chain_id = ? and block_number = ? and canonical
      """;
  private static final String FIND_CANONICAL_BY_HASH =
      """
      select block_number, block_hash, parent_hash
        from chain_block
       where chain_id = ? and block_hash = ? and canonical
      """;
  private static final String MARK_NON_CANONICAL_AFTER =
      """
      update chain_block
         set canonical = false
       where chain_id = ? and canonical and block_number > ?
      returning block_number, block_hash, parent_hash
      """;

  private final DataSource dataSource;

  public JdbcCanonicalBlockStore(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public Optional<BlockHeader> findCanonicalByNumber(ChainId chainId, BigInteger blockNumber) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(FIND_CANONICAL_BY_NUMBER)) {
      statement.setLong(1, chainId.value());
      statement.setBigDecimal(2, new BigDecimal(blockNumber));
      return readHeader(statement, chainId);
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to look up canonical block", exception);
    }
  }

  @Override
  public Optional<BlockHeader> findCanonicalByHash(ChainId chainId, String blockHash) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(FIND_CANONICAL_BY_HASH)) {
      statement.setLong(1, chainId.value());
      statement.setString(2, HexValues.hash(blockHash, "Block hash"));
      return readHeader(statement, chainId);
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to look up canonical block", exception);
    }
  }

  @Override
  public void upsertCanonical(BlockHeader header) {
    Objects.requireNonNull(header, "Block header must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(UPSERT_CANONICAL)) {
      statement.setLong(1, header.chainId().value());
      statement.setBigDecimal(2, new BigDecimal(header.number()));
      statement.setString(3, header.hash());
      statement.setString(4, header.parentHash());
      statement.executeUpdate();
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to upsert canonical block", exception);
    }
  }

  @Override
  public List<BlockHeader> markNonCanonicalAfter(ChainId chainId, BigInteger blockNumber) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(MARK_NON_CANONICAL_AFTER)) {
      statement.setLong(1, chainId.value());
      statement.setBigDecimal(2, new BigDecimal(blockNumber));
      try (ResultSet resultSet = statement.executeQuery()) {
        List<BlockHeader> orphaned = new ArrayList<>();
        while (resultSet.next()) {
          orphaned.add(
              new BlockHeader(
                  chainId,
                  resultSet.getBigDecimal("block_number").toBigIntegerExact(),
                  resultSet.getString("block_hash"),
                  resultSet.getString("parent_hash")));
        }
        return List.copyOf(orphaned);
      }
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to mark blocks non-canonical", exception);
    }
  }

  private static Optional<BlockHeader> readHeader(PreparedStatement statement, ChainId chainId)
      throws SQLException {
    try (ResultSet resultSet = statement.executeQuery()) {
      if (!resultSet.next()) {
        return Optional.empty();
      }
      return Optional.of(
          new BlockHeader(
              chainId,
              resultSet.getBigDecimal("block_number").toBigIntegerExact(),
              resultSet.getString("block_hash"),
              resultSet.getString("parent_hash")));
    }
  }
}
