package com.example.bpp.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.support.IntegrationTest;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.VariableReference;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every request-mapping method of the application carries its own {@code @PreAuthorize}, and the
 * expression does not refer to method arguments, because it is also evaluated before the arguments are
 * bound ({@code docs/01-architecture.md} section 7). A new endpoint without the annotation fails here.
 */
@IntegrationTest
class ControllerAuthorizationTests {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void everyRequestMappingMethodHasPreAuthorize() {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : applicationHandlers()) {
            Method method = entry.getValue().getMethod();
            checked++;
            if (AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class) == null) {
                missing.add(entry.getKey() + " " + method.getDeclaringClass().getSimpleName() + "." + method.getName());
            }
        }

        assertThat(checked).as("request-mapping methods found").isGreaterThanOrEqualTo(35);
        assertThat(missing).as("methods without @PreAuthorize").isEmpty();
    }

    @Test
    void noPreAuthorizeExpressionRefersToAMethodArgument() {
        SpelExpressionParser parser = new SpelExpressionParser();
        List<String> withVariables = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : applicationHandlers()) {
            Method method = entry.getValue().getMethod();
            PreAuthorize preAuthorize = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
            if (preAuthorize == null) {
                continue;
            }
            SpelExpression expression = (SpelExpression) parser.parseExpression(preAuthorize.value());
            if (hasVariableReference(expression.getAST())) {
                withVariables.add(method.getDeclaringClass().getSimpleName() + "." + method.getName() + ": "
                        + preAuthorize.value());
            }
        }

        assertThat(withVariables).isEmpty();
    }

    private List<Map.Entry<RequestMappingInfo, HandlerMethod>> applicationHandlers() {
        return mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().getName().startsWith("com.example.bpp."))
                .toList();
    }

    private static boolean hasVariableReference(SpelNode node) {
        if (node instanceof VariableReference) {
            return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (hasVariableReference(node.getChild(i))) {
                return true;
            }
        }
        return false;
    }
}
