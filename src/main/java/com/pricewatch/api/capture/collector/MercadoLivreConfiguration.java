package com.pricewatch.api.capture.collector;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "pricewatch.mercado-livre.enabled", havingValue = "true")
class MercadoLivreConfiguration {
    @Bean(destroyMethod = "close")
    HttpClient mercadoLivreHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Bean
    PriceSourceAdapter mercadoLivreAdapter(
            @Qualifier("mercadoLivreHttpClient") HttpClient client, Clock clock,
            @Value("${pricewatch.mercado-livre.seller-id:}") String sellerId,
            @Value("${pricewatch.mercado-livre.listing-ids:}") String listings,
            @Value("${pricewatch.mercado-livre.access-token-file:}") String tokenFile) {
        var listingIds = Arrays.stream(listings.split(",", -1)).map(String::strip).toList();
        return new MercadoLivreAdapter(sellerId, listingIds, Path.of(tokenFile), clock,
                MercadoLivreAdapter.httpTransport(client));
    }
}
