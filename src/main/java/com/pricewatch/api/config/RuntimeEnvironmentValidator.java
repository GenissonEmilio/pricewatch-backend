package com.pricewatch.api.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

public final class RuntimeEnvironmentValidator implements EnvironmentPostProcessor, Ordered {
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        RuntimeSettings.from(environment);
    }

    @Override
    public int getOrder() {
        // Run after config files and environment aliases have been loaded.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
