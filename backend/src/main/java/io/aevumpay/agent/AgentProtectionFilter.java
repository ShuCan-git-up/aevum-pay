package io.aevumpay.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-IP limit on every /api/v1/public/agent/** endpoint, before the controller (so before any LLM call,
 * signature check or chain access). Exceeding it returns HTTP 429 with a JSON message.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AgentProtectionFilter extends OncePerRequestFilter {

    static final String PREFIX = "/api/v1/public/agent/";

    private final AgentRateLimiter limiter;
    private final ObjectMapper json;

    public AgentProtectionFilter(AgentRateLimiter limiter, ObjectMapper json) {
        this.limiter = limiter;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = clientIp(request);
        boolean run = "POST".equalsIgnoreCase(request.getMethod()) && request.getRequestURI().equals(PREFIX + "run");
        AgentRateLimiter.Refusal r = run ? limiter.checkRunIp(ip) : limiter.checkReadIp(ip);
        if (r != null) {
            write429(response, r, json);
            return;
        }
        chain.doFilter(request, response);
    }

    static void write429(HttpServletResponse response, AgentRateLimiter.Refusal r, ObjectMapper json) throws IOException {
        response.setStatus(429);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        if (r.retryAfterSeconds() > 0) response.setHeader("Retry-After", Long.toString(r.retryAfterSeconds()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", r.code());
        body.put("message", r.message());
        if (r.retryAfterSeconds() > 0) body.put("retryAfterSeconds", r.retryAfterSeconds());
        json.writeValue(response.getOutputStream(), body);
    }

    /**
     * Client IP. Caddy (the only ingress; the app port is not published) appends the real peer as the LAST
     * X-Forwarded-For entry, so a client-supplied fake first entry cannot pick its own bucket.
     */
    static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            String last = parts[parts.length - 1].trim();
            if (!last.isEmpty()) return normalize(last);
        }
        return normalize(request.getRemoteAddr());
    }

    /** Group IPv6 clients by /64 so one user cannot rotate through many addresses. */
    static String normalize(String ip) {
        if (ip == null) return "unknown";
        ip = ip.trim().toLowerCase(Locale.ROOT);
        if (ip.startsWith("[")) ip = ip.substring(1, ip.indexOf(']') > 0 ? ip.indexOf(']') : ip.length());
        if (ip.contains(":") && !ip.contains(".")) {
            try {
                byte[] b = InetAddress.getByName(ip).getAddress();
                if (b.length == 16) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < 8; i++) sb.append(String.format("%02x", b[i]));
                    return sb + "::/64";
                }
            } catch (Exception ignored) {
                // fall through
            }
        }
        return ip;
    }
}
