package com.pricewatch.api.shared.validation;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ElementKind;
import java.lang.reflect.Modifier;
import org.springframework.beans.BeanUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/** Prevent dynamic map keys from becoming Spring property paths during validation adaptation. */
public final class RootFieldValidatorFactoryBean extends LocalValidatorFactoryBean {
    @Override
    protected String determineField(ConstraintViolation<Object> violation) {
        for (var node : violation.getPropertyPath()) {
            if (node.getKind() == ElementKind.PROPERTY) {
                String name = node.getName();
                Class<?> type = violation.getRootBeanClass();
                var member = ReflectionUtils.findField(type, name);
                if (member != null && !Modifier.isStatic(member.getModifiers())) return name;
                if (BeanUtils.getPropertyDescriptor(type, name) != null) return name;
                return "";
            }
        }
        return "";
    }
}
