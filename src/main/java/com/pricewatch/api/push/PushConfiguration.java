package com.pricewatch.api.push;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "pricewatch.push.enabled", havingValue = "true")
@EnableScheduling
class PushConfiguration {
    @Bean(destroyMethod = "close")
    HttpClient pushHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    @Bean
    PushDispatcher pushDispatcher(PushOutbox outbox, @Qualifier("pushHttpClient") HttpClient pushHttpClient,
            JsonMapper json, Clock clock,
            @Value("${pricewatch.push.expo-access-token:${PRICEWATCH_PUSH_EXPO_ACCESS_TOKEN:}}") String accessToken) {
        if (!accessToken.isEmpty() && !accessToken.matches("[A-Za-z0-9._~-]+")) {
            throw new IllegalArgumentException("Credencial Expo inválida.");
        }
        return new PushDispatcher(outbox, new ExpoPushGateway(pushHttpClient, json, accessToken), clock);
    }
}
