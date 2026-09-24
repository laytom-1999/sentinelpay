package io.sentinelpay.app.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @Test
    void preservesValidIncomingTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(TraceIdFilter.HEADER_NAME, "trace-id_20260730");

        filter.doFilter(request, response, passThrough());

        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME)).isEqualTo("trace-id_20260730");
        assertThat(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE)).isEqualTo("trace-id_20260730");
    }

    @Test
    void replacesInvalidIncomingTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(TraceIdFilter.HEADER_NAME, "invalid trace id");

        filter.doFilter(request, response, passThrough());

        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME)).matches("[A-Za-z0-9-]{36}");
    }

    @Test
    void exposesTheActiveOpenTelemetryTraceInsteadOfAnUnrelatedRequestId() throws Exception {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0123456789abcdef0123456789abcdef");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(TraceIdFilter.HEADER_NAME, "caller-correlation-id");

        new TraceIdFilter(tracer).doFilter(request, response, passThrough());

        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME))
            .isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE))
            .isEqualTo("0123456789abcdef0123456789abcdef");
    }

    private FilterChain passThrough() {
        return (request, response) -> { };
    }
}
