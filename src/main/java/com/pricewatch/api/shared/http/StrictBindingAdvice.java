package com.pricewatch.api.shared.http;

import com.pricewatch.api.shared.validation.StrictInputs;
import java.beans.PropertyEditorSupport;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/** PropertyEditors take precedence over converters in MVC's WebDataBinder. */
@ControllerAdvice
public class StrictBindingAdvice {
    @InitBinder
    void strictScalars(WebDataBinder binder) {
        binder.registerCustomEditor(UUID.class, editor(StrictInputs::uuid));
        binder.registerCustomEditor(Boolean.class, editor(StrictInputs::bool));
        binder.registerCustomEditor(boolean.class, editor(StrictInputs::bool));
        binder.registerCustomEditor(Integer.class, editor(StrictInputs::integer));
        binder.registerCustomEditor(int.class, editor(StrictInputs::integer));
        binder.registerCustomEditor(Long.class, editor(StrictInputs::longInteger));
        binder.registerCustomEditor(long.class, editor(StrictInputs::longInteger));
    }

    private static PropertyEditorSupport editor(Function<String, ?> parser) {
        return new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                setValue(parser.apply(text));
            }
        };
    }
}
