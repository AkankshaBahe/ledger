package com.akanksha.ledger.web;

import com.akanksha.ledger.service.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A fixed-window limit per client, counted in Redis when it is available.
 *
 * The point is not the algorithm, it is that a ledger endpoint is expensive and
 * a client that retries in a loop should be told to slow down rather than being
 * allowed to fill the settlement queue.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final int limit;

    public RateLimitFilter(RateLimiter limiter, @Value("${ledger.rate-limit.requests-per-minute:600}") int limit) {
        this.limiter = limiter;
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getRequestURI().startsWith("/api/transfers")) {
            chain.doFilter(request, response);
            return;
        }
        String client = request.getHeader("X-Client-Id");
        if (client == null || client.isBlank()) {
            client = request.getRemoteAddr();
        }
        long used = limiter.increment(client);
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(Math.max(0, limit - used)));
        if (used > limit) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType("application/problem+json");
            response.getWriter().write("""
                    {"status":429,"code":"rate_limited","detail":"Too many transfer requests; try again in a minute."}""");
            return;
        }
        chain.doFilter(request, response);
    }
}
