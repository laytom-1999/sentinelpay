package io.sentinelpay.chain.indexer;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL adapter enforcing the (chain_id, tx_hash, log_index) idempotency key. */
public final class JdbcChainEventStore implements ChainEventStore {
  private static final String INSERT_EVENT =
      """
      insert into chain_event (
        id, chain_id, tx_hash, log_index, block_number, block_hash, event_type,
        payload_version, payload, canonical)
      values (?, ?, ?, ?, ?, ?, ?, 1, ?::jsonb, true)
      on conflict (chain_id, tx_hash, log_index) do nothing
      """;
  private static final String SELECT_EVENTS =
      """
      select e.tx_hash, e.log_index, e.block_number, e.block_hash, e.event_type, e.canonical,
             e.payload, b.parent_hash
        from chain_event e
        join chain_block b
          on b.chain_id = e.chain_id
         and b.block_number = e.block_number
         and b.block_hash = e.block_hash
       where e.chain_id = ?
      """;

  private final DataSource dataSource;

  public JdbcChainEventStore(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public boolean recordIfAbsent(IndexedChainEvent event) {
    Objects.requireNonNull(event, "Event must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(INSERT_EVENT)) {
      statement.setObject(1, UUID.randomUUID());
      statement.setLong(2, event.key().chainId().value());
      statement.setString(3, event.key().transactionHash().value());
      statement.setBigDecimal(4, new BigDecimal(event.key().logIndex()));
      statement.setBigDecimal(5, new BigDecimal(event.block().number()));
      statement.setString(6, event.block().hash());
      statement.setString(7, event.eventType());
      statement.setString(8, payloadOf(event));
      return statement.executeUpdate() == 1;
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to persist chain event", exception);
    }
  }

  @Override
  public void markNonCanonical(ChainId chainId, Set<String> blockHashes) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockHashes, "Block hashes must not be null");
    if (blockHashes.isEmpty()) {
      return;
    }
    StringBuilder sql =
        new StringBuilder("update chain_event set canonical = false where chain_id = ? and block_hash in (");
    for (int index = 0; index < blockHashes.size(); index++) {
      sql.append(index == 0 ? "?" : ", ?");
    }
    sql.append(')');
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql.toString())) {
      statement.setLong(1, chainId.value());
      int position = 2;
      for (String blockHash : blockHashes) {
        statement.setString(position++, HexValues.hash(blockHash, "Block hash"));
      }
      statement.executeUpdate();
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to mark chain events non-canonical", exception);
    }
  }

  @Override
  public List<IndexedChainEvent> findByChainId(ChainId chainId) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(SELECT_EVENTS)) {
      statement.setLong(1, chainId.value());
      try (ResultSet resultSet = statement.executeQuery()) {
        List<IndexedChainEvent> events = new ArrayList<>();
        while (resultSet.next()) {
          BlockHeader header =
              new BlockHeader(
                  chainId,
                  resultSet.getBigDecimal("block_number").toBigIntegerExact(),
                  resultSet.getString("block_hash"),
                  resultSet.getString("parent_hash"));
          events.add(
              new IndexedChainEvent(
                  new ChainEventKey(
                      chainId,
                      new TransactionHash(resultSet.getString("tx_hash")),
                      resultSet.getBigDecimal("log_index").toBigIntegerExact()),
                  header,
                  contractAddressOf(resultSet.getString("payload")),
                  resultSet.getString("event_type"),
                  evidenceOf(resultSet.getString("payload")),
                  resultSet.getBoolean("canonical")));
        }
        return List.copyOf(events);
      }
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to read chain events", exception);
    }
  }

  private static String payloadOf(IndexedChainEvent event) {
    return "{\"evidenceReference\":\""
        + event.evidenceReference()
        + "\",\"contractAddress\":\""
        + event.contractAddress().canonical()
        + "\"}";
  }

  private static String evidenceOf(String payload) {
    return extractField(payload, "evidenceReference");
  }

  private static EvmAddress contractAddressOf(String payload) {
    return EvmAddress.parse(extractField(payload, "contractAddress"));
  }

  private static String extractField(String payload, String field) {
    String marker = "\"" + field + "\"";
    int keyIndex = payload.indexOf(marker);
    if (keyIndex < 0) {
      throw new IllegalStateException("Event payload is missing field " + field);
    }
    int colon = payload.indexOf(':', keyIndex + marker.length());
    if (colon < 0) {
      throw new IllegalStateException("Event payload field " + field + " has no value");
    }
    int start = payload.indexOf('"', colon + 1);
    if (start < 0) {
      throw new IllegalStateException("Event payload field " + field + " is not a string value");
    }
    start += 1;
    int end = payload.indexOf('"', start);
    if (end < 0) {
      throw new IllegalStateException("Event payload field " + field + " is unterminated");
    }
    return payload.substring(start, end);
  }
}
