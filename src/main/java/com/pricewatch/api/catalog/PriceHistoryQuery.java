package com.pricewatch.api.catalog;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/** Filtros do histórico, ligados com @Valid @ModelAttribute: janela de 30, 60 ou 90 dias e oferta opcional. */
public record PriceHistoryQuery(@HistoryWindow Integer days, UUID offerId) {
    private static final int DEFAULT_DAYS = 30;

    public PriceHistoryQuery {
        days = days == null ? DEFAULT_DAYS : days;
    }

    /** A janela é [agora - days × 24h, agora], em horas exatas e não em dias de calendário. */
    Duration window() {
        return Duration.ofHours(24L * days);
    }

    @Documented
    @Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = HistoryWindow.Validator.class)
    @interface HistoryWindow {
        String message() default "days deve ser 30, 60 ou 90.";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};

        final class Validator implements ConstraintValidator<HistoryWindow, Integer> {
            private static final Set<Integer> ALLOWED = Set.of(30, 60, 90);

            @Override
            public boolean isValid(Integer days, ConstraintValidatorContext context) {
                return days == null || ALLOWED.contains(days);
            }
        }
    }
}
