package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.validation.PriceCents;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;

/**
 * Filtros de GET /products, ligados com @Valid @ModelAttribute. Todos opcionais. O termo é aparado antes
 * da validação; os limites de preço são inclusivos e comparados com o menor preço elegível da variante.
 */
@ProductSearch.ValidPriceRange
public record ProductSearch(@Size(min = 1, max = 120) String q, UUID categoryId,
                            @PriceCents Integer minPriceCents, @PriceCents Integer maxPriceCents) {
    public ProductSearch {
        q = q == null ? null : q.strip();
    }

    /** Padrão LIKE com %, _ e \ do termo tratados como texto, nunca como curinga. */
    String likePattern() {
        if (q == null) {
            return null;
        }
        return "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    @Documented
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = PriceRangeValidator.class)
    @interface ValidPriceRange {
        String message() default "minPriceCents deve ser menor ou igual a maxPriceCents.";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};
    }

    static final class PriceRangeValidator implements ConstraintValidator<ValidPriceRange, ProductSearch> {
        @Override
        public boolean isValid(ProductSearch search, ConstraintValidatorContext context) {
            if (search == null || search.minPriceCents() == null || search.maxPriceCents() == null
                    || search.minPriceCents() <= search.maxPriceCents()) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                    .addPropertyNode("minPriceCents").addConstraintViolation();
            return false;
        }
    }
}
