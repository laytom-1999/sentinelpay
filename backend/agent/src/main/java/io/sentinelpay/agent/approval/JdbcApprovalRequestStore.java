package io.sentinelpay.agent.approval;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Durable approval store; the partial unique index prevents concurrent duplicate pending rows. */
public final class JdbcApprovalRequestStore implements ApprovalRequestStore {
  private final JdbcTemplate jdbc;

  public JdbcApprovalRequestStore(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "Data source must not be null"));
  }

  @Override
  public ApprovalRequest savePendingIfAbsent(ApprovalRequest request) {
    if (request.status() != ApprovalStatus.PENDING_APPROVAL) {
      throw new IllegalArgumentException("Only pending approval requests can use create-if-absent");
    }
    jdbc.update(
        """
        insert into approval_request
            (id, merchant_id, target_type, target_id, action_type, status, requested_by,
             created_at, expires_at, reason, decided_at, decided_by, decision_note)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict (target_type, target_id, action_type)
          where status = 'PENDING_APPROVAL'
        do nothing
        """,
        request.id(),
        request.merchantId(),
        request.targetType().name(),
        request.targetId(),
        request.actionType().name(),
        request.status().name(),
        request.requestedBy(),
        java.time.OffsetDateTime.ofInstant(request.requestedAt(), java.time.ZoneOffset.UTC),
        java.time.OffsetDateTime.ofInstant(request.expiresAt(), java.time.ZoneOffset.UTC),
        request.reason(),
        null,
        null,
        null);
    return findPendingByTarget(request.targetType(), request.targetId(), request.actionType())
        .orElseThrow(() -> new IllegalStateException("Pending approval insert did not converge"));
  }

  @Override
  public void save(ApprovalRequest request) {
    jdbc.update(
        """
        insert into approval_request
            (id, merchant_id, target_type, target_id, action_type, status, requested_by,
             created_at, expires_at, reason, decided_at, decided_by, decision_note)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict (id) do update set
            status = excluded.status,
            decided_at = excluded.decided_at,
            decided_by = excluded.decided_by,
            decision_note = excluded.decision_note,
            expires_at = excluded.expires_at
        """,
        request.id(),
        request.merchantId(),
        request.targetType().name(),
        request.targetId(),
        request.actionType().name(),
        request.status().name(),
        request.requestedBy(),
        java.time.OffsetDateTime.ofInstant(request.requestedAt(), java.time.ZoneOffset.UTC),
        java.time.OffsetDateTime.ofInstant(request.expiresAt(), java.time.ZoneOffset.UTC),
        request.reason(),
        request.decidedAt() == null
            ? null
            : java.time.OffsetDateTime.ofInstant(request.decidedAt(), java.time.ZoneOffset.UTC),
        request.decidedBy(),
        request.decisionNote());
  }

  @Override
  public boolean saveIfPending(ApprovalRequest request) {
    if (!request.status().isTerminal()) {
      throw new IllegalArgumentException("Conditional approval transition must be terminal");
    }
    return jdbc.update(
            """
            update approval_request
               set status = ?, decided_at = ?, decided_by = ?, decision_note = ?
             where id = ? and status = 'PENDING_APPROVAL'
            """,
            request.status().name(),
            java.time.OffsetDateTime.ofInstant(request.decidedAt(), java.time.ZoneOffset.UTC),
            request.decidedBy(),
            request.decisionNote(),
            request.id())
        == 1;
  }

  @Override
  public Optional<ApprovalRequest> findById(UUID id) {
    return jdbc.query("select * from approval_request where id = ?", this::map, id).stream()
        .findFirst();
  }

  @Override
  public Optional<ApprovalRequest> findPendingByTarget(
      ApprovalTargetType targetType, UUID targetId, ApprovalActionType actionType) {
    return jdbc.query(
            """
            select * from approval_request
             where target_type = ? and target_id = ? and action_type = ?
               and status = 'PENDING_APPROVAL'
            """,
            this::map,
            targetType.name(),
            targetId,
            actionType.name())
        .stream()
        .findFirst();
  }

  @Override
  public List<ApprovalRequest> findByMerchantId(String merchantId) {
    return jdbc.query(
        "select * from approval_request where merchant_id = ? order by created_at desc",
        this::map,
        merchantId);
  }

  @Override
  public List<ApprovalRequest> findPendingExpiredBy(Instant cutoff, int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Expiry batch limit must be positive");
    }
    return jdbc.query(
        """
        select * from approval_request
         where status = 'PENDING_APPROVAL' and expires_at <= ?
         order by expires_at, id
         limit ?
        """,
        this::map,
        java.time.OffsetDateTime.ofInstant(cutoff, java.time.ZoneOffset.UTC),
        limit);
  }

  private ApprovalRequest map(ResultSet resultSet, int rowNumber) throws SQLException {
    java.time.OffsetDateTime decidedAt = resultSet.getObject("decided_at", java.time.OffsetDateTime.class);
    return new ApprovalRequest(
        resultSet.getObject("id", UUID.class),
        resultSet.getString("merchant_id"),
        ApprovalTargetType.valueOf(resultSet.getString("target_type")),
        resultSet.getObject("target_id", UUID.class),
        ApprovalActionType.valueOf(resultSet.getString("action_type")),
        resultSet.getString("reason"),
        resultSet.getString("requested_by"),
        ApprovalStatus.valueOf(resultSet.getString("status")),
        resultSet.getObject("created_at", java.time.OffsetDateTime.class).toInstant(),
        resultSet.getObject("expires_at", java.time.OffsetDateTime.class).toInstant(),
        decidedAt == null ? null : decidedAt.toInstant(),
        resultSet.getString("decided_by"),
        resultSet.getString("decision_note"));
  }
}
