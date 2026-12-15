package com.merqo.user;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpRequestResponseHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.common.config.MerqoSessionProperties;
import com.merqo.tenancy.Business;
import com.merqo.tenancy.BusinessRepository;
import com.merqo.tenancy.TenantContext;

/**
 * Keeps the signed in user in the HTTP session.
 *
 * <p>Responsibility: read the user id and business id from the session, restore {@link
 * TenantContext}, verify the business is active, and load the current {@link AppUser} inside that
 * tenant's RLS scope.
 */
@Component
public class SessionSecurityContextRepository implements SecurityContextRepository {

    /** The name of the session attribute that holds the user id. */
    public static final String SESSION_USER_ID = CurrentUserService.SESSION_USER_ID;

    /** The name of the session attribute that holds the business id. */
    public static final String SESSION_BUSINESS_ID = "MERQO_BUSINESS_ID";

    /** The name of the session attribute that holds the moment of the sign in. */
    public static final String SESSION_LOGIN_AT = "MERQO_LOGIN_AT";

    /** Request attribute flagged when a valid session belongs to a suspended business. */
    public static final String REQUEST_TENANT_SUSPENDED = "MERQO_TENANT_SUSPENDED";

    private final AppUserRepository userRepository;
    private final BusinessRepository businessRepository;
    private final MerqoSessionProperties sessionProperties;
    private final TransactionTemplate readTransaction;
    private final Clock clock;

    /**
     * Creates the repository.
     *
     * @param userRepository the accounts
     * @param businessRepository the tenant businesses
     * @param sessionProperties the session settings
     * @param transactionManager the transaction manager
     * @param clock the clock
     */
    public SessionSecurityContextRepository(
            AppUserRepository userRepository,
            BusinessRepository businessRepository,
            MerqoSessionProperties sessionProperties,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.userRepository = userRepository;
        this.businessRepository = businessRepository;
        this.sessionProperties = sessionProperties;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.clock = clock;
    }

    @Override
    public SecurityContext loadContext(HttpRequestResponseHolder holder) {
        HttpServletRequest request = holder.getRequest();
        HttpSession session = request.getSession(false);
        if (session == null) {
            return SecurityContextHolder.createEmptyContext();
        }
        Object rawUserId = session.getAttribute(SESSION_USER_ID);
        Object rawBusinessId = session.getAttribute(SESSION_BUSINESS_ID);
        if (rawUserId == null || rawBusinessId == null) {
            if (rawUserId != null) {
                session.invalidate();
            }
            return SecurityContextHolder.createEmptyContext();
        }
        if (isPastAbsoluteTimeout(session)) {
            session.invalidate();
            return SecurityContextHolder.createEmptyContext();
        }
        UUID userId;
        UUID businessId;
        try {
            userId = UUID.fromString(rawUserId.toString());
            businessId = UUID.fromString(rawBusinessId.toString());
        } catch (IllegalArgumentException exception) {
            session.invalidate();
            return SecurityContextHolder.createEmptyContext();
        }

        // businesses is a platform table (no RLS). Check status before opening a tenant TX.
        Business business = businessRepository.findById(businessId).orElse(null);
        if (business == null) {
            session.invalidate();
            return SecurityContextHolder.createEmptyContext();
        }
        if (business.getStatus() == Business.Status.SUSPENDED) {
            request.setAttribute(REQUEST_TENANT_SUSPENDED, Boolean.TRUE);
            return SecurityContextHolder.createEmptyContext();
        }

        // Bind TenantContext BEFORE acquiring the Hibernate transaction connection so
        // TenantAwareDataSource sets app.business_id for Row Level Security.
        TenantContext.set(businessId);
        AppUser user =
                readTransaction.execute(status -> userRepository.findById(userId).orElse(null));
        if (user == null || !user.isActive() || !businessId.equals(user.getBusinessId())) {
            TenantContext.clear();
            session.invalidate();
            return SecurityContextHolder.createEmptyContext();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticationFor(user));
        return context;
    }

    @Override
    public boolean containsContext(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session != null
                && session.getAttribute(SESSION_USER_ID) != null
                && session.getAttribute(SESSION_BUSINESS_ID) != null;
    }

    @Override
    public void saveContext(
            SecurityContext context, HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = context.getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof MerqoUserPrincipal principal)) {
            // An empty context never overwrites a good session.
            return;
        }
        HttpSession session = request.getSession(true);
        session.setAttribute(SESSION_USER_ID, principal.userId().toString());
        UUID tenantId = TenantContext.get();
        if (tenantId != null && session.getAttribute(SESSION_BUSINESS_ID) == null) {
            session.setAttribute(SESSION_BUSINESS_ID, tenantId.toString());
        }
        if (session.getAttribute(SESSION_LOGIN_AT) == null) {
            session.setAttribute(SESSION_LOGIN_AT, Instant.now(clock).toString());
        }
    }

    /**
     * Starts a fresh session for a signed in user.
     *
     * <p>The old session is thrown away and a new one is created, so the session id changes on
     * every sign in. That is the session fixation protection: an id that an attacker managed to
     * plant in the browser is never reused.
     *
     * @param user the account
     * @param request the current request
     */
    public void startSession(AppUser user, HttpServletRequest request) {
        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        HttpSession session = request.getSession(true);
        session.setAttribute(SESSION_USER_ID, user.getId().toString());
        session.setAttribute(SESSION_BUSINESS_ID, user.getBusinessId().toString());
        session.setAttribute(SESSION_LOGIN_AT, Instant.now(clock).toString());
        session.setMaxInactiveInterval((int) sessionProperties.getIdleTimeout().toSeconds());
    }

    /**
     * Whether the session has lived longer than the absolute timeout allows.
     *
     * @param session the session
     * @return {@code true} when the session is too old
     */
    public boolean isPastAbsoluteTimeout(HttpSession session) {
        Object rawLoginAt = session.getAttribute(SESSION_LOGIN_AT);
        if (rawLoginAt == null) {
            return false;
        }
        Instant loginAt;
        try {
            loginAt = Instant.parse(rawLoginAt.toString());
        } catch (RuntimeException exception) {
            return true;
        }
        Duration absoluteTimeout = sessionProperties.getAbsoluteTimeout();
        return loginAt.plus(absoluteTimeout).isBefore(Instant.now(clock));
    }

    /**
     * The authentication of one account.
     *
     * @param user the account
     * @return the authentication
     */
    public static Authentication authenticationFor(AppUser user) {
        MerqoUserPrincipal principal =
                new MerqoUserPrincipal(
                        user.getId(),
                        user.getUsername(),
                        user.getPasswordHash(),
                        true,
                        user.isMustChangePassword());
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }
}
