package io.github.nmaksimka.bugtrack.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Bounded, per-instance request limits. Restarting the instance resets the counters. */
@Component
@Profile("prod")
public class RequestRateLimit extends OncePerRequestFilter {
    private final Map<String, Integer> counts = new HashMap<>();
    private long minute = -1;

    private synchronized boolean allow(String key, int limit) {
        long current = System.currentTimeMillis() / 60_000;
        if (current != minute) {
            counts.clear();
            minute = current;
        }
        if (!counts.containsKey(key) && counts.size() >= 10_000) return false;
        int count = counts.getOrDefault(key, 0);
        if (count >= limit) return false;
        counts.put(key, count + 1);
        return true;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getServletPath();
        boolean auth = "POST".equals(request.getMethod()) && ("/login".equals(path) || "/register".equals(path));
        boolean download = path.startsWith("/attachments/");
        String remote = request.getRemoteAddr();
        if (!allow("ip:" + remote, 180) ||
                (auth && !allow("auth:" + remote, 10)) ||
                (download && !allow("download:" + remote, 30))) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Слишком много запросов. Повторите позже.");
            return;
        }
        chain.doFilter(request, response);
    }
}
