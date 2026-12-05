package com.pricewatch.api.shared.validation;

import static java.lang.annotation.ElementType.*;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

@Documented
@Target({FIELD, METHOD, PARAMETER, ANNOTATION_TYPE, TYPE_USE, RECORD_COMPONENT})
@Retention(RUNTIME)
@Constraint(validatedBy = {})
@Min(0)
@Max(2147483647)
@ReportAsSingleViolation
public @interface AmountCents {
    String message() default "Valor deve estar entre 0 e 2147483647 centavos.";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
