package io.sentinelpay.app.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";
    public static final String REQUEST_ATTRIBUTE = "sentinelpay.traceId";

    private static final Pattern ACCEPTED_TRACE_ID = Pattern.compile("[A-Za-z0-9_-]{8,128}");
    private final Tracer tracer;

    @Autowired
    public TraceIdFilter(Tracer tracer) {
        this.tracer = tracer;
    }

    TraceIdFilter() {
        this.tracer = null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String traceId = currentOrFallbackTraceId(request.getHeader(HEADER_NAME));
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        response.setHeader(HEADER_NAME, traceId);
        MDC.put(MDC_KEY, traceId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    private String acceptedOrGeneratedTraceId(String candidate) {
        if (candidate != null && ACCEPTED_TRACE_ID.matcher(candidate).matches()) {
            return candidate;
        }
        return UUID.randomUUID().toString();
    }

    private String currentOrFallbackTraceId(String candidate) {
        if (tracer != null) {
            Span current = tracer.currentSpan();
            if (current != null && current.context() != null) {
                String traceId = current.context().traceId();
                if (traceId != null && !traceId.isBlank()) {
                    return traceId;
                }
            }
        }
        return acceptedOrGeneratedTraceId(candidate);
    }
}
