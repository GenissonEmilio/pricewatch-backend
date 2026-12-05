package com.pricewatch.api.config;

import com.pricewatch.api.shared.validation.StrictInputs;
import com.pricewatch.api.shared.validation.RootFieldValidatorFactoryBean;
import java.util.UUID;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
public class StrictHttpConfiguration implements WebMvcConfigurer {
    @Override
    public void addFormatters(FormatterRegistry registry) {
        // Optional<T> delegates to ConversionService rather than the scalar PropertyEditor.
        registry.addConverter(String.class, UUID.class, StrictInputs::uuid);
        registry.addConverter(String.class, Boolean.class, StrictInputs::bool);
        registry.addConverter(String.class, Integer.class, StrictInputs::integer);
        registry.addConverter(String.class, Long.class, StrictInputs::longInteger);
        // The generic ArrayToObjectConverter would otherwise discard all but the first value.
        registry.addConverter(String[].class, UUID.class, values -> StrictInputs.uuid(StrictInputs.singleValue(values)));
        registry.addConverter(String[].class, Boolean.class, values -> StrictInputs.bool(StrictInputs.singleValue(values)));
        registry.addConverter(String[].class, Integer.class, values -> StrictInputs.integer(StrictInputs.singleValue(values)));
        registry.addConverter(String[].class, Long.class, values -> StrictInputs.longInteger(StrictInputs.singleValue(values)));
    }

    @Bean
    RootFieldValidatorFactoryBean defaultValidator() {
        return new RootFieldValidatorFactoryBean();
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    JsonMapperBuilderCustomizer strictJsonInputs() {
        return builder -> {
            builder.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
            builder.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
            builder.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
            builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
            builder.withCoercionConfig(LogicalType.Integer, config -> {
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.String, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
            });
            builder.withCoercionConfig(LogicalType.Boolean, config -> {
                config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.String, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
            });
            builder.withCoercionConfig(LogicalType.Textual, config -> {
                config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
                config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
            });
            var module = new SimpleModule("strict-http-inputs");
            module.addDeserializer(UUID.class, new CanonicalUuidDeserializer());
            builder.addModule(module);
        };
    }

    private static final class CanonicalUuidDeserializer extends ValueDeserializer<UUID> {
        @Override
        public UUID deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    return StrictInputs.uuid(parser.getString());
                } catch (IllegalArgumentException ignored) {
                    // Build a Jackson input exception without copying the rejected value.
                }
            }
            throw MismatchedInputException.from(parser, UUID.class, "UUID inválido.");
        }
    }
}
