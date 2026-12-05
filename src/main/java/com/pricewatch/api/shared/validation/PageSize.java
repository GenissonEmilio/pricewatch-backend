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
@Min(1)
@Max(50)
@ReportAsSingleViolation
public @interface PageSize {
    String message() default "Tamanho da página deve estar entre 1 e 50.";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
