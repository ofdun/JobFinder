package com.ofdun.jobfinder.common.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class InstanceAccessFilter extends OncePerRequestFilter {
    private final String instance;
    private final boolean readOnly;

    public InstanceAccessFilter(
            @Value("${app.instance:standalone}") String instance,
            @Value("${app.read-only:false}") boolean readOnly) {
        this.instance = instance;
        this.readOnly = readOnly;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-JobFinder-Instance", instance);
        if (readOnly
                && request.getRequestURI().startsWith("/api/")
                && !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())) {
            response.setStatus(503);
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Retry-After", "1");
            response.setContentType("application/json");
            response.getWriter()
                    .write(
                            "{\"description\":\"Read-only instance; retry through the"
                                + " gateway\",\"code\":503,\"exceptionName\":null,\"exceptionMessage\":null,\"stackTrace\":[]}");
            return;
        }
        chain.doFilter(request, response);
    }
}
