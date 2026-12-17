package com.example.bpp.platform.internal.config;

import com.example.bpp.platform.BppProperties;
import com.example.bpp.shared.Period;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.JacksonModule;

/** Clock, {@code bpp.*} properties, JSON value shapes and request-parameter conversion. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BppProperties.class)
class PlatformConfiguration implements WebMvcConfigurer {

    /** The only source of "now". Tests replace it with a fixed clock. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Spring Boot registers every {@link JacksonModule} bean on the auto-configured JsonMapper. */
    @Bean
    JacksonModule bppJacksonModule() {
        return new BppJacksonModule();
    }

    /** {@code yyyy-MM} in query parameters and path variables. */
    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, Period.class, Period::parse);
    }
}
