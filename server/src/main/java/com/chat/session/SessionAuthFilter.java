package com.chat.session;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests carrying a valid {@code sid} cookie. A missing, malformed or unknown value
 * leaves the request unauthenticated; it never throws. Not a Spring bean, so it runs only inside the
 * security chain (registered in SecurityConfig), never as a second servlet filter.
 */
public class SessionAuthFilter extends OncePerRequestFilter {

    private final SessionService sessions;
    private final SessionCookies cookies;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public SessionAuthFilter(SessionService sessions, SessionCookies cookies) {
        this.sessions = sessions;
        this.cookies = cookies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Optional<String> token = SessionCookies.read(req);
        if (token.isPresent()) {
            sessions.authenticate(token.get()).ifPresent(a -> {
                var auth = UsernamePasswordAuthenticationToken.authenticated(a.principal(), null, List.of());
                SecurityContext ctx = contextHolder.createEmptyContext();
                ctx.setAuthentication(auth);
                contextHolder.setContext(ctx);
                if (a.refreshed() && a.persistent()) {
                    res.addHeader(HttpHeaders.SET_COOKIE, cookies.issue(token.get(), true, req.isSecure()).toString());
                }
            });
        }
        chain.doFilter(req, res);
    }
}
