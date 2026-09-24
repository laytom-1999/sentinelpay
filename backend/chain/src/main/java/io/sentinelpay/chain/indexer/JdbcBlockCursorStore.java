package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/** PostgreSQL adapter keeping the restart-safe scan position and continuity evidence. */
public final class JdbcBlockCursorStore implements BlockCursorStore {
  private static final String UPSERT_CURSOR =
      """
      insert into block_cursor (
        chain_id, next_block, last_processed_block_number, last_block_hash, last_parent_hash, updated_at)
      values (?, ?, ?, ?, ?, now())
      on conflict (chain_id) do update
         set next_block = excluded.next_block,
             last_processed_block_number = excluded.last_processed_block_number,
             last_block_hash = excluded.last_block_hash,
             last_parent_hash = excluded.last_parent_hash,
             updated_at = now()
      """;
  private static final String LOAD_CURSOR =
      """
      select next_block, last_processed_block_number, last_block_hash, last_parent_hash
        from block_cursor
       where chain_id = ?
      """;

  private final DataSource dataSource;

  public JdbcBlockCursorStore(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public Optional<BlockCursor> load(ChainId chainId) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(LOAD_CURSOR)) {
      statement.setLong(1, chainId.value());
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        BigInteger nextBlock = resultSet.getBigDecimal("next_block").toBigIntegerExact();
        BigDecimal lastNumber = resultSet.getBigDecimal("last_processed_block_number");
        if (lastNumber == null) {
          return Optional.of(new BlockCursor(chainId, nextBlock, null));
        }
        BlockHeader lastBlock =
            new BlockHeader(
                chainId,
                lastNumber.toBigIntegerExact(),
                resultSet.getString("last_block_hash"),
                resultSet.getString("last_parent_hash"));
        return Optional.of(new BlockCursor(chainId, nextBlock, lastBlock));
      }
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to load block cursor", exception);
    }
  }

  @Override
  public void save(BlockCursor cursor) {
    Objects.requireNonNull(cursor, "Cursor must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(UPSERT_CURSOR)) {
      statement.setLong(1, cursor.chainId().value());
      statement.setBigDecimal(2, new BigDecimal(cursor.nextBlock()));
      BlockHeader lastBlock = cursor.lastProcessedBlock();
      if (lastBlock == null) {
        statement.setNull(3, java.sql.Types.NUMERIC);
        statement.setNull(4, java.sql.Types.VARCHAR);
        statement.setNull(5, java.sql.Types.VARCHAR);
      } else {
        statement.setBigDecimal(3, new BigDecimal(lastBlock.number()));
        statement.setString(4, lastBlock.hash());
        statement.setString(5, lastBlock.parentHash());
      }
      statement.executeUpdate();
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to save block cursor", exception);
    }
  }
}
