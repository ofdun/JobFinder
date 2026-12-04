package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.services.runtime.Telemetry;
import io.opentelemetry.api.trace.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class RequestTracingFilter extends OncePerRequestFilter {
    public RequestTracingFilter() {
        Telemetry.initialize("recruitment");
    }

    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var span =
                Telemetry.tracer()
                        .spanBuilder(
                                request.getMethod()
                                        + " "
                                        + request.getRequestURI().replaceAll("/\\d+", "/{id}"))
                        .setSpanKind(SpanKind.SERVER)
                        .setParent(Telemetry.extract(request.getHeader("traceparent")))
                        .startSpan();
        String previous = MDC.get("traceId");
        try (var scope = span.makeCurrent()) {
            MDC.put("traceId", span.getSpanContext().getTraceId());
            response.setHeader("X-Request-ID", span.getSpanContext().getTraceId());
            chain.doFilter(request, response);
            span.setAttribute("http.response.status_code", response.getStatus());
            if (response.getStatus() >= 500) span.setStatus(StatusCode.ERROR);
        } catch (IOException | ServletException | RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
            if (previous == null) MDC.remove("traceId");
            else MDC.put("traceId", previous);
        }
    }
}
