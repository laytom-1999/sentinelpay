package io.sentinelpay.app.api;

import io.sentinelpay.app.observability.TraceIdFilter;
import io.sentinelpay.agent.approval.InvalidApprovalTransitionException;
import io.sentinelpay.agent.action.SafeActionPolicyViolationException;
import io.sentinelpay.agent.action.InvalidSafeActionStateException;
import io.sentinelpay.agent.action.SafeActionNotFoundException;
import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.domain.payment.InvalidPaymentStateTransitionException;
import io.sentinelpay.funds.InsufficientAvailableBalanceException;
import io.sentinelpay.funds.InvalidWithdrawalStateException;
import io.sentinelpay.funds.SafeActionApprovalRequiredException;
import io.sentinelpay.funds.WithdrawalPolicyViolationException;
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import io.sentinelpay.reconciliation.InvalidReconciliationTransitionException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException exception, HttpServletRequest request) {
        return ResponseEntity.status(exception.status())
                .body(error(exception.code(), exception.getMessage(), request));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ApiError> handleInvalidRequest(Exception exception, HttpServletRequest request) {
        return ResponseEntity.badRequest().body(error("INVALID_REQUEST", "Request validation failed.", request));
    }

    @ExceptionHandler({IllegalArgumentException.class, MissingRequestHeaderException.class})
    public ResponseEntity<ApiError> handleInvalidArgument(Exception exception, HttpServletRequest request) {
        return ResponseEntity.badRequest().body(error("INVALID_REQUEST", "Request validation failed.", request));
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ResponseEntity<ApiError> handleIdempotencyConflict(
            IdempotencyKeyReusedException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("IDEMPOTENCY_KEY_REUSED", exception.getMessage(), request));
    }

    @ExceptionHandler(InvalidPaymentStateTransitionException.class)
    public ResponseEntity<ApiError> handleInvalidPaymentStateTransition(
            InvalidPaymentStateTransitionException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INVALID_PAYMENT_STATE_TRANSITION", exception.getMessage(), request));
    }

    @ExceptionHandler(InvalidWithdrawalStateException.class)
    public ResponseEntity<ApiError> handleInvalidWithdrawalState(
            InvalidWithdrawalStateException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INVALID_WITHDRAWAL_STATE", exception.getMessage(), request));
    }

    @ExceptionHandler(InsufficientAvailableBalanceException.class)
    public ResponseEntity<ApiError> handleInsufficientAvailableBalance(
            InsufficientAvailableBalanceException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INSUFFICIENT_AVAILABLE_BALANCE", exception.getMessage(), request));
    }

    @ExceptionHandler(WithdrawalPolicyViolationException.class)
    public ResponseEntity<ApiError> handleWithdrawalPolicyViolation(
            WithdrawalPolicyViolationException exception, HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(error(exception.code(), exception.getMessage(), request));
    }

    @ExceptionHandler(SafeActionPolicyViolationException.class)
    public ResponseEntity<ApiError> handleSafeActionPolicyViolation(
            SafeActionPolicyViolationException exception, HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(error(exception.code(), exception.getMessage(), request));
    }

    @ExceptionHandler(SafeActionApprovalRequiredException.class)
    public ResponseEntity<ApiError> handleSafeActionApprovalRequired(
            SafeActionApprovalRequiredException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("SAFE_ACTION_APPROVAL_REQUIRED", exception.getMessage(), request));
    }

    @ExceptionHandler(InvalidSafeActionStateException.class)
    public ResponseEntity<ApiError> handleInvalidSafeActionState(
            InvalidSafeActionStateException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INVALID_SAFE_ACTION_STATE", exception.getMessage(), request));
    }

    @ExceptionHandler(SafeActionNotFoundException.class)
    public ResponseEntity<ApiError> handleSafeActionNotFound(
            SafeActionNotFoundException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(error("RESOURCE_NOT_FOUND", exception.getMessage(), request));
    }

    @ExceptionHandler(InvalidReconciliationTransitionException.class)
    public ResponseEntity<ApiError> handleInvalidReconciliationTransition(
            InvalidReconciliationTransitionException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INVALID_RECONCILIATION_TRANSITION", exception.getMessage(), request));
    }

    @ExceptionHandler(InvalidApprovalTransitionException.class)
    public ResponseEntity<ApiError> handleInvalidApprovalTransition(
            InvalidApprovalTransitionException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(error("INVALID_APPROVAL_TRANSITION", exception.getMessage(), request));
    }

    @ExceptionHandler(AgentToolException.class)
    public ResponseEntity<ApiError> handleAgentToolException(
            AgentToolException exception, HttpServletRequest request) {
        HttpStatus status =
                "NOT_FOUND".equals(exception.code()) ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(error(exception.code(), exception.getMessage(), request));
    }

    @ExceptionHandler(ChainGatewayException.class)
    public ResponseEntity<ApiError> handleChainGatewayException(
            ChainGatewayException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(error(exception.code(), exception.getMessage(), request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpectedException(Exception exception, HttpServletRequest request) {
        LOGGER.error("Unhandled request failure. traceId={}", traceId(request), exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(error("INTERNAL_ERROR", "An unexpected error occurred.", request));
    }

    private ApiError error(String code, String message, HttpServletRequest request) {
        return new ApiError(code, message, traceId(request), Instant.now());
    }

    private String traceId(HttpServletRequest request) {
        Object traceId = request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE);
        return traceId == null ? "unknown" : traceId.toString();
    }
}
