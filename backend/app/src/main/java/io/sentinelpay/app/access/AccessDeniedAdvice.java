package io.sentinelpay.app.access;

import io.sentinelpay.app.api.ApiError;
import io.sentinelpay.app.observability.TraceIdFilter;
import io.sentinelpay.domain.access.AccessDeniedException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps denied resource access to 404 so tenant boundaries are not observable. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AccessDeniedAdvice {
  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<ApiError> handle(AccessDeniedException exception, HttpServletRequest request) {
    String traceId = String.valueOf(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE));
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ApiError("RESOURCE_NOT_FOUND", exception.getMessage(), traceId, Instant.now()));
  }
}
