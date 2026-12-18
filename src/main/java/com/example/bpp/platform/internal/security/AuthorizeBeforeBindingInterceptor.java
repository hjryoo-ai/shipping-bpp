package com.example.bpp.platform.internal.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.util.SimpleMethodInvocation;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Evaluates the handler method's {@code @PreAuthorize} before Spring MVC reads the body, converts path and
 * query values and runs {@code @Valid} ({@code docs/01-architecture.md} section 7). A caller without the
 * scope gets {@code 403 forbidden} whatever the shape of the request, and never sees validation details.
 *
 * <p>The annotation stays the one source of the rule; it is evaluated with the same
 * {@link PreAuthorizeAuthorizationManager} that method security uses. Method security still runs when
 * the method is called. The arguments are not bound yet, so the invocation carries {@code null}s; the
 * expressions must not refer to method arguments ({@code ControllerAuthorizationTests}).
 *
 * <p>A denial is thrown as {@link AuthorizationDeniedException}; Spring MVC hands exceptions from
 * {@code preHandle} to the {@code @RestControllerAdvice}, which answers {@code 403 forbidden}. Handlers
 * without {@code @PreAuthorize} pass: the manager abstains.
 */
class AuthorizeBeforeBindingInterceptor implements HandlerInterceptor {

    private final PreAuthorizeAuthorizationManager preAuthorize;
    private final SecurityContextHolderStrategy securityContext;

    AuthorizeBeforeBindingInterceptor(
            PreAuthorizeAuthorizationManager preAuthorize, SecurityContextHolderStrategy securityContext) {
        this.preAuthorize = preAuthorize;
        this.securityContext = securityContext;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod handlerMethod) {
            Method method = handlerMethod.getMethod();
            var invocation = new SimpleMethodInvocation(
                    handlerMethod.getBean(), method, new Object[method.getParameterCount()]);
            preAuthorize.verify(authentication(), invocation);
        }
        return true;
    }

    /** Like method security: read lazily, and no authentication at all is an authentication failure. */
    private Supplier<Authentication> authentication() {
        return () -> {
            Authentication authentication = securityContext.getContext().getAuthentication();
            if (authentication == null) {
                throw new AuthenticationCredentialsNotFoundException(
                        "An Authentication object was not found in the SecurityContext");
            }
            return authentication;
        };
    }
}
