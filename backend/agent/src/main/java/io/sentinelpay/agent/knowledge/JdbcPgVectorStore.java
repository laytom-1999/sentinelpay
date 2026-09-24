package io.sentinelpay.agent.knowledge;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;

/** PostgreSQL/pgvector adapter with explicit global-or-merchant metadata filtering. */
public final class JdbcPgVectorStore implements VectorStore {
  private final JdbcTemplate jdbc;
  private final int dimensions;

  public JdbcPgVectorStore(DataSource dataSource, int dimensions) {
    this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "Data source must not be null"));
    if (dimensions <= 0) {
      throw new IllegalArgumentException("Embedding dimensions must be positive");
    }
    this.dimensions = dimensions;
  }

  @Override
  public void index(List<Chunk> chunks) {
    Objects.requireNonNull(chunks, "Chunks must not be null");
    if (chunks.isEmpty()) {
      return;
    }
    jdbc.batchUpdate(
        """
        insert into agent_knowledge_chunk
            (id, document_id, source, merchant_id, content, embedding, indexed_at)
        values (?, ?, ?, ?, ?, ?::vector, now())
        on conflict (id) do update set
            document_id = excluded.document_id,
            source = excluded.source,
            merchant_id = excluded.merchant_id,
            content = excluded.content,
            embedding = excluded.embedding,
            indexed_at = excluded.indexed_at
        """,
        chunks,
        chunks.size(),
        (PreparedStatement statement, Chunk chunk) -> {
          verifyDimensions(chunk.embedding());
          statement.setString(1, chunk.id());
          statement.setString(2, chunk.documentId());
          statement.setString(3, chunk.source());
          statement.setString(4, chunk.merchantId());
          statement.setString(5, chunk.text());
          statement.setString(6, vectorLiteral(chunk.embedding()));
        });
  }

  @Override
  public void rebuild(List<Chunk> chunks) {
    Objects.requireNonNull(chunks, "Chunks must not be null");
    jdbc.execute(
        (ConnectionCallback<Void>) connection -> {
          boolean previousAutoCommit = connection.getAutoCommit();
          connection.setAutoCommit(false);
          try {
            try (var delete = connection.prepareStatement("delete from agent_knowledge_chunk")) {
              delete.executeUpdate();
            }
            try (var insert =
                connection.prepareStatement(
                    """
                    insert into agent_knowledge_chunk
                        (id, document_id, source, merchant_id, content, embedding, indexed_at)
                    values (?, ?, ?, ?, ?, ?::vector, now())
                    """)) {
              for (Chunk chunk : chunks) {
                verifyDimensions(chunk.embedding());
                insert.setString(1, chunk.id());
                insert.setString(2, chunk.documentId());
                insert.setString(3, chunk.source());
                insert.setString(4, chunk.merchantId());
                insert.setString(5, chunk.text());
                insert.setString(6, vectorLiteral(chunk.embedding()));
                insert.addBatch();
              }
              insert.executeBatch();
            }
            connection.commit();
          } catch (RuntimeException | java.sql.SQLException exception) {
            connection.rollback();
            throw exception;
          } finally {
            connection.setAutoCommit(previousAutoCommit);
          }
          return null;
        });
  }

  @Override
  public List<ChunkMatch> search(double[] query, int limit, String merchantId) {
    verifyDimensions(query);
    if (limit <= 0) {
      throw new IllegalArgumentException("Search limit must be positive");
    }
    String vector = vectorLiteral(query);
    return jdbc.query(
        """
        select id, document_id, source, merchant_id, content, embedding::text as embedding_text,
               1 - (embedding <=> ?::vector) as score
          from agent_knowledge_chunk
         where merchant_id is null or merchant_id = ?
         order by embedding <=> ?::vector
         limit ?
        """,
        (resultSet, rowNumber) ->
            new ChunkMatch(
                new Chunk(
                    resultSet.getString("id"),
                    resultSet.getString("document_id"),
                    resultSet.getString("source"),
                    resultSet.getString("merchant_id"),
                    resultSet.getString("content"),
                    parseVector(resultSet.getString("embedding_text"))),
                resultSet.getDouble("score")),
        vector,
        merchantId,
        vector,
        limit);
  }

  @Override
  public int size() {
    Integer count = jdbc.queryForObject("select count(*) from agent_knowledge_chunk", Integer.class);
    return count == null ? 0 : count;
  }

  private void verifyDimensions(double[] vector) {
    if (vector.length != dimensions) {
      throw new IllegalArgumentException(
          "Embedding dimension mismatch: expected " + dimensions + " but received " + vector.length);
    }
  }

  private static String vectorLiteral(double[] vector) {
    StringBuilder result = new StringBuilder("[");
    for (int index = 0; index < vector.length; index++) {
      if (index > 0) {
        result.append(',');
      }
      result.append(vector[index]);
    }
    return result.append(']').toString();
  }

  private static double[] parseVector(String value) {
    String inner = value.substring(1, value.length() - 1);
    if (inner.isBlank()) {
      return new double[0];
    }
    String[] elements = inner.split(",");
    double[] vector = new double[elements.length];
    for (int index = 0; index < elements.length; index++) {
      vector[index] = Double.parseDouble(elements[index]);
    }
    return vector;
  }
}
