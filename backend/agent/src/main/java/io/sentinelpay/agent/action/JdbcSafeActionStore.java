package io.sentinelpay.agent.action;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL store using row-level budget updates and compare-and-set lifecycle transitions. */
public final class JdbcSafeActionStore implements SafeActionStore {
  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate transactions;

  public JdbcSafeActionStore(DataSource dataSource, ObjectMapper objectMapper) {
    DataSource required = Objects.requireNonNull(dataSource, "Data source must not be null");
    this.jdbc = new JdbcTemplate(required);
    this.objectMapper =
        Objects.requireNonNull(objectMapper, "Object mapper must not be null")
            .copy()
            .findAndRegisterModules()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    this.transactions = new TransactionTemplate(new DataSourceTransactionManager(required));
  }

  @Override
  public SafeActionReservation reserveBuilding(
      SafeErc20Action candidate, BigInteger cumulativeAmountCap) {
    return transactions.execute(
        ignored -> {
          int inserted =
              jdbc.update(
                  """
                  insert into safe_erc20_action
                      (id, merchant_id, idempotency_key, request_hash, token_address, amount_atomic,
                       policy_version, status, approval_payload_hash, execution_token,
                       execution_lease_until, action_json, version, created_at, updated_at)
                  values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)
                  on conflict (merchant_id, idempotency_key) do nothing
                  """,
                  parameters(candidate));
          if (inserted == 0) {
            SafeErc20Action existing =
                findByIdempotencyKey(
                        candidate.draft().merchantId(), candidate.idempotencyKey())
                    .orElseThrow(
                        () -> new IllegalStateException("Idempotent safe action did not converge"));
            if (!existing.requestHash().equals(candidate.requestHash())) {
              throw new IdempotencyKeyReusedException();
            }
            return new SafeActionReservation(existing, false);
          }
          jdbc.update(
              """
              insert into safe_action_budget
                  (merchant_id, token_address, policy_version, reserved_amount_atomic)
              values (?, ?, ?, 0)
              on conflict do nothing
              """,
              candidate.draft().merchantId().value(),
              candidate.draft().tokenAddress().canonical(),
              candidate.policyVersion());
          int reserved =
              jdbc.update(
                  """
                  update safe_action_budget
                     set reserved_amount_atomic = reserved_amount_atomic + ?
                   where merchant_id = ? and token_address = ? and policy_version = ?
                     and reserved_amount_atomic + ? <= ?
                  """,
                  candidate.draft().amount().asBigInteger(),
                  candidate.draft().merchantId().value(),
                  candidate.draft().tokenAddress().canonical(),
                  candidate.policyVersion(),
                  candidate.draft().amount().asBigInteger(),
                  cumulativeAmountCap);
          if (reserved != 1) {
            throw new SafeActionPolicyViolationException(
                "CUMULATIVE_AMOUNT_CAP_EXCEEDED",
                "Safe action amount exceeds the cumulative policy cap");
          }
          return new SafeActionReservation(candidate, true);
        });
  }

  @Override
  public Optional<SafeErc20Action> find(UUID actionId) {
    return jdbc
        .query("select action_json from safe_erc20_action where id = ?", this::map, actionId)
        .stream()
        .findFirst();
  }

  @Override
  public Optional<SafeErc20Action> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey) {
    return jdbc
        .query(
            """
            select action_json from safe_erc20_action
             where merchant_id = ? and idempotency_key = ?
            """,
            this::map,
            merchantId.value(),
            idempotencyKey.value())
        .stream()
        .findFirst();
  }

  @Override
  public SafeErc20Action saveReady(SafeErc20Action ready) {
    int updated =
        updateSnapshot(
            ready,
            "id = ? and status = 'BUILDING' and version = ?",
            ready.id(),
            ready.version() - 1);
    if (updated != 1) {
      throw new InvalidSafeActionStateException(
          "Safe action ready transition lost its compare-and-set race");
    }
    return ready;
  }

  @Override
  public SafeErc20Action approve(
      UUID actionId, String expectedApprovalHash, String approverId, Instant now) {
    SafeErc20Action current = required(actionId);
    if (current.status() == SafeActionStatus.APPROVED
        && Objects.equals(current.approvedBy(), approverId)
        && Objects.equals(current.approvalPayloadHash(), expectedApprovalHash)) {
      return current;
    }
    if (current.status() != SafeActionStatus.PENDING_APPROVAL) {
      throw new InvalidSafeActionStateException("Safe action is not pending approval");
    }
    if (!Objects.equals(current.approvalPayloadHash(), expectedApprovalHash)) {
      throw new IllegalArgumentException("Approval payload hash mismatch");
    }
    if (!now.isBefore(current.expiresAt())) {
      SafeErc20Action expired = current.expired(now);
      updateSnapshot(
          expired,
          "id = ? and status = 'PENDING_APPROVAL' and version = ?",
          actionId,
          current.version());
      throw new InvalidSafeActionStateException("Safe action approval has expired");
    }
    SafeErc20Action approved = current.approve(approverId, now);
    int updated =
        updateSnapshot(
            approved,
            "id = ? and status = 'PENDING_APPROVAL' and version = ?",
            actionId,
            current.version());
    if (updated == 1) {
      return approved;
    }
    SafeErc20Action converged = required(actionId);
    if (converged.status() == SafeActionStatus.APPROVED
        && Objects.equals(converged.approvedBy(), approverId)
        && Objects.equals(converged.approvalPayloadHash(), expectedApprovalHash)) {
      return converged;
    }
    throw new InvalidSafeActionStateException(
        "Safe action approval lost its compare-and-set race");
  }

  @Override
  public Optional<SafeErc20Action> acquireExecution(
      UUID actionId, String executorId, Instant now, Instant leaseUntil) {
    SafeErc20Action current = required(actionId);
    if (current.status() == SafeActionStatus.EXECUTED) {
      return Optional.empty();
    }
    if (current.status() == SafeActionStatus.EXECUTING
        && current.executionLeaseUntil() != null
        && now.isBefore(current.executionLeaseUntil())) {
      return Optional.empty();
    }
    SafeErc20Action executing =
        current.beginExecution(executorId, UUID.randomUUID(), leaseUntil, now);
    int updated =
        updateSnapshot(
            executing,
            "id = ? and version = ? and (status = 'APPROVED' or (status = 'EXECUTING' and execution_lease_until <= ?))",
            actionId,
            current.version(),
            OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
    return updated == 1 ? Optional.of(executing) : Optional.empty();
  }

  @Override
  public SafeErc20Action saveOutcome(SafeErc20Action outcome) {
    SafeErc20Action current = required(outcome.id());
    String condition;
    Object[] conditionParameters;
    if (current.status() == SafeActionStatus.BUILDING
        && outcome.status() == SafeActionStatus.FAILED) {
      condition = "id = ? and status = 'BUILDING' and version = ?";
      conditionParameters = new Object[] {outcome.id(), current.version()};
    } else {
      condition = "id = ? and status = 'EXECUTING' and execution_token = ? and version = ?";
      conditionParameters =
          new Object[] {outcome.id(), outcome.executionToken(), current.version()};
    }
    if (updateSnapshot(outcome, condition, conditionParameters) != 1) {
      throw new InvalidSafeActionStateException(
          "Safe action outcome lost its execution lease");
    }
    return outcome;
  }

  private int updateSnapshot(SafeErc20Action action, String condition, Object... conditionValues) {
    String sql =
        """
        update safe_erc20_action set
            status = ?, approval_payload_hash = ?, execution_token = ?,
            execution_lease_until = ?, action_json = cast(? as jsonb), version = ?, updated_at = ?
        where
        """
            + condition;
    Object[] values = new Object[7 + conditionValues.length];
    values[0] = action.status().name();
    values[1] = action.approvalPayloadHash();
    values[2] = action.executionToken();
    values[3] = offset(action.executionLeaseUntil());
    values[4] = json(action);
    values[5] = action.version();
    values[6] = offset(action.updatedAt());
    System.arraycopy(conditionValues, 0, values, 7, conditionValues.length);
    return jdbc.update(sql, values);
  }

  private Object[] parameters(SafeErc20Action action) {
    return new Object[] {
      action.id(),
      action.draft().merchantId().value(),
      action.idempotencyKey().value(),
      action.requestHash().value(),
      action.draft().tokenAddress().canonical(),
      action.draft().amount().asBigInteger(),
      action.policyVersion(),
      action.status().name(),
      action.approvalPayloadHash(),
      action.executionToken(),
      offset(action.executionLeaseUntil()),
      json(action),
      action.version(),
      offset(action.createdAt()),
      offset(action.updatedAt())
    };
  }

  private SafeErc20Action required(UUID id) {
    return find(id).orElseThrow(() -> new IllegalArgumentException("Unknown safe action"));
  }

  private SafeErc20Action map(ResultSet resultSet, int rowNumber) throws SQLException {
    try {
      return objectMapper.readValue(resultSet.getString("action_json"), SafeErc20Action.class);
    } catch (JsonProcessingException exception) {
      throw new SQLException("Unable to decode safe action JSON", exception);
    }
  }

  private String json(SafeErc20Action action) {
    try {
      return objectMapper.writeValueAsString(action);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Unable to encode safe action JSON", exception);
    }
  }

  private static OffsetDateTime offset(Instant instant) {
    return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
