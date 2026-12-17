package com.pricewatch.api.config;

import com.pricewatch.api.shared.http.RequestLogFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class WebConfiguration implements WebMvcConfigurer {
    private final RuntimeSettings settings;

    public WebConfiguration(Environment environment) {
        settings = RuntimeSettings.from(environment);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(settings.corsOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept", "Idempotency-Key")
                .exposedHeaders(RequestLogFilter.REQUEST_ID_HEADER, HttpHeaders.RETRY_AFTER)
                .allowCredentials(false)
                .maxAge(600);
    }
}
