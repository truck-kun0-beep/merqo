package com.merqo.tenancy;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.ProblemResponseWriter;
import com.merqo.user.SessionSecurityContextRepository;

/**
 * Fails closed with {@code 403 TENANT_SUSPENDED} whenever an authenticated session belongs to a
 * suspended business. Public entry-point routes remain reachable so users can sign out or switch
 * accounts cleanly.
 */
public class TenantSuspendedFilter extends OncePerRequestFilter {

    private final ProblemResponseWriter problemResponseWriter;

    public TenantSuspendedFilter(ProblemResponseWriter problemResponseWriter) {
        this.problemResponseWriter = problemResponseWriter;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (isPublicBypassPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        // Trigger lazy SecurityContext loading so SessionSecurityContextRepository checks the
        // session's business status and flags suspended tenants before AuthorizationFilter turns
        // an empty context into 401 UNAUTHENTICATED.
        SecurityContextHolder.getContext().getAuthentication();

        if (Boolean.TRUE.equals(
                request.getAttribute(SessionSecurityContextRepository.REQUEST_TENANT_SUSPENDED))) {
            problemResponseWriter.write(
                    request,
                    response,
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.TENANT_SUSPENDED,
                    "This business account is suspended. Please contact your administrator or support.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static boolean isPublicBypassPath(String path) {
        if (path == null) {
            return false;
        }
        return path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/logout")
                || path.equals("/api/v1/auth/status")
                || path.equals("/api/v1/demo/accounts")
                || path.equals("/api/v1/demo/login")
                || path.startsWith("/api/v1/health");
    }
}
