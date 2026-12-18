package com.example.bpp.platform.internal.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers {@link AuthorizeBeforeBindingInterceptor} on Spring MVC's handler mappings. The
 * {@link PreAuthorizeAuthorizationManager} gets the application's {@link MethodSecurityExpressionHandler}
 * when there is one, as {@code @EnableMethodSecurity} does, and otherwise the default handler.
 */
@Configuration(proxyBeanMethods = false)
class AuthorizeBeforeBindingConfiguration implements WebMvcConfigurer {

    private final AuthorizeBeforeBindingInterceptor interceptor;

    AuthorizeBeforeBindingConfiguration(
            ApplicationContext context, ObjectProvider<MethodSecurityExpressionHandler> expressionHandler) {
        PreAuthorizeAuthorizationManager preAuthorize = new PreAuthorizeAuthorizationManager();
        preAuthorize.setExpressionHandler(expressionHandler.getIfAvailable(() -> {
            DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
            handler.setApplicationContext(context);
            return handler;
        }));
        preAuthorize.setApplicationContext(context);
        this.interceptor = new AuthorizeBeforeBindingInterceptor(
                preAuthorize, SecurityContextHolder.getContextHolderStrategy());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor);
    }
}
