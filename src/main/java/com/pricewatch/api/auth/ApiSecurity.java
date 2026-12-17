package com.pricewatch.api.auth;

import com.pricewatch.api.shared.http.HttpErrors;
import com.pricewatch.api.shared.validation.StrictInputs;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.filter.CorsFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSecurity
class ApiSecurity {
    @Bean
    JwtDecoder jwtDecoder(AccessTokens accessTokens) {
        return accessTokens.decoder();
    }

    @Bean
    SecurityFilterChain priceWatchSecurityFilterChain(HttpSecurity http, JwtDecoder decoder, JsonMapper json) {
        var admin = PathPatternRequestMatcher.pathPattern("/admin/**");
        var account = new OrRequestMatcher(PathPatternRequestMatcher.pathPattern("/users/me"),
                PathPatternRequestMatcher.pathPattern("/alerts/**"),
                PathPatternRequestMatcher.pathPattern("/notifications/**"),
                PathPatternRequestMatcher.pathPattern("/devices/**"));
        var privateRoutes = new OrRequestMatcher(admin, account);
        var bearer = new BearerTokenAuthenticationConverter();

        return http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(admin).hasRole("ADMIN")
                        .requestMatchers(account).authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) ->
                                unauthorized(json, request, response))
                        .accessDeniedHandler((request, response, failure) ->
                                writeError(json, request, response, HttpStatus.FORBIDDEN)))
                .oauth2ResourceServer(jwt -> jwt
                        .authenticationEntryPoint((request, response, failure) ->
                                unauthorized(json, request, response))
                        .authenticationConverter(request -> privateRoutes.matches(request) ? bearer.convert(request) : null)
                        .jwt(options -> options.decoder(decoder)
                                .jwtAuthenticationConverter(ApiSecurity::authenticate)))
                .addFilterAfter(new AuthRateLimitFilter(json, System::nanoTime), CorsFilter.class)
                .build();
    }

    private static JwtAuthenticationToken authenticate(Jwt jwt) {
        var role = new SimpleGrantedAuthority("ROLE_" + jwt.getClaimAsString("role").toUpperCase(Locale.ROOT));
        var identity = new JwtAuthenticationToken(jwt, StrictInputs.uuid(jwt.getSubject()), List.of(role));
        identity.setDetails(StrictInputs.uuid(jwt.getClaimAsString("sid")));
        return identity;
    }

    private static void unauthorized(JsonMapper json, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeError(json, request, response, HttpStatus.UNAUTHORIZED);
    }

    private static void writeError(JsonMapper json, HttpServletRequest request, HttpServletResponse response,
                                   HttpStatus status) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (!"HEAD".equals(request.getMethod())) {
            json.writeValue(response.getOutputStream(), HttpErrors.forStatus(status.value()));
        }
    }
}
