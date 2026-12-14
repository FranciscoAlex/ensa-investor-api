package ao.co.ensa.investor.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Activity log: one AUDIT line per change made through the API (POST/PUT/PATCH/DELETE), per request to the
 * admin area (/api/v1/admin/**), and per request refused with 401/403/429.
 * Logins are logged by AuthService with more detail, so they are skipped here.
 * Registered inside the security chain (SecurityConfig), after the JWT filter, so the user is known.
 */
public class AuditLogFilter extends OncePerRequestFilter {

    private final AuditLog auditLog;

    public AuditLogFilter(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.currentTimeMillis();
        try {
            chain.doFilter(request, response);
        } finally {
            try {
                log(request, response.getStatus(), System.currentTimeMillis() - start);
            } catch (RuntimeException ignored) {
                // the audit line must never break a request
            }
        }
    }

    private void log(HttpServletRequest request, int status, long ms) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if (path == null || path.startsWith("/api/v1/auth/login")) return;

        boolean change = !("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method));
        boolean admin = path.startsWith("/api/v1/admin/");
        boolean refused = status == 401 || status == 403 || status == 429;
        if (!change && !admin && !refused) return;

        auditLog.event(refused ? "DENIED" : "ACTIVITY", currentUser(), AuditLog.clientIp(request),
            "method=" + method + " path=" + path + " status=" + status + " ms=" + ms);
    }

    private static String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || a instanceof AnonymousAuthenticationToken || !a.isAuthenticated()) return "anonymous";
        return a.getName();
    }
}
