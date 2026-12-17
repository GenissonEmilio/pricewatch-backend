package com.pricewatch.api.auth;

import com.pricewatch.api.shared.http.HttpErrors;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

final class AuthRateLimitFilter extends OncePerRequestFilter {
    private static final long WINDOW_NANOS = Duration.ofMinutes(1).toNanos();

    private final JsonMapper json;
    private final LongSupplier nanoTime;
    private final Map<Operation, Window> windows = new EnumMap<>(Operation.class);

    AuthRateLimitFilter(JsonMapper json, LongSupplier nanoTime) {
        this.json = json;
        this.nanoTime = nanoTime;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("POST".equals(request.getMethod())) {
            for (var operation : Operation.values()) {
                if (operation.path.matches(request)) {
                    long delay = retryAfter(operation, request.getRemoteAddr());
                    if (delay > 0) {
                        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(delay));
                        json.writeValue(response.getOutputStream(), HttpErrors.forStatus(response.getStatus()));
                        return;
                    }
                    break;
                }
            }
        }
        chain.doFilter(request, response);
    }

    // Only admitted calls add state. The per-operation aggregate cap bounds the number of peers in a window.
    synchronized long retryAfter(Operation operation, String peer) {
        long now = nanoTime.getAsLong();
        var window = windows.get(operation);
        if (window == null || now - window.startedAt >= WINDOW_NANOS) {
            window = new Window(now);
            windows.put(operation, window);
        }
        int peerCount = window.byPeer.getOrDefault(peer, 0);
        if (window.count >= operation.perInstance || peerCount >= operation.perPeer) {
            long remaining = WINDOW_NANOS - (now - window.startedAt);
            return TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1;
        }
        window.count++;
        window.byPeer.put(peer, peerCount + 1);
        return 0;
    }

    enum Operation {
        REGISTER("/auth/register", 5, 60),
        LOGIN("/auth/login", 10, 120),
        REFRESH("/auth/refresh", 30, 600),
        LOGOUT("/auth/logout", 30, 600);

        private final PathPatternRequestMatcher path;
        private final int perPeer;
        private final int perInstance;

        Operation(String path, int perPeer, int perInstance) {
            this.path = PathPatternRequestMatcher.pathPattern(HttpMethod.POST, path);
            this.perPeer = perPeer;
            this.perInstance = perInstance;
        }
    }

    private static final class Window {
        private final long startedAt;
        private final Map<String, Integer> byPeer = new HashMap<>();
        private int count;

        private Window(long startedAt) {
            this.startedAt = startedAt;
        }
    }
}
