package com.pricewatch.api.shared.http;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(DomainConflictException.class)
    ResponseEntity<Object> conflict(DomainConflictException exception, WebRequest request) {
        return response(exception.envelope(), new HttpHeaders(), HttpStatusCode.valueOf(409), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        // Neither log the exception nor echo its text: it can contain SQL, credentials or tokens.
        return response(HttpErrors.forStatus(500), new HttpHeaders(), HttpStatusCode.valueOf(500), request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var fields = new ArrayList<ErrorEnvelope.FieldError>();
        if (status.value() == 400) {
            if (exception instanceof MethodArgumentNotValidException invalid) {
                invalid.getBindingResult().getFieldErrors().forEach(error ->
                        fields.add(field(error.getField())));
                if (invalid.getBindingResult().hasGlobalErrors()) {
                    fields.add(field("body"));
                }
            } else if (exception instanceof HandlerMethodValidationException invalid) {
                invalid.getParameterValidationResults().forEach(result -> {
                    String name = result.getMethodParameter().getParameterName();
                    fields.add(field(name == null ? "parameter" : name));
                });
            } else if (exception instanceof MethodArgumentTypeMismatchException invalid) {
                fields.add(field(invalid.getName()));
            } else if (exception instanceof MissingServletRequestParameterException missing) {
                fields.add(field(missing.getParameterName()));
            }
        }
        var envelope = status.value() == 400 ? HttpErrors.validation(fields.stream().distinct()
                .sorted(Comparator.comparing(ErrorEnvelope.FieldError::field)).toList())
                : HttpErrors.forStatus(status.value());
        return response(envelope, headers, status, request);
    }

    private static ErrorEnvelope.FieldError field(String name) {
        return new ErrorEnvelope.FieldError(name, "Valor inválido ou obrigatório.");
    }

    private static ResponseEntity<Object> response(ErrorEnvelope body, HttpHeaders originalHeaders,
            HttpStatusCode status, WebRequest request) {
        var headers = new HttpHeaders();
        headers.putAll(originalHeaders);
        headers.setContentType(MediaType.APPLICATION_JSON);
        boolean head = request instanceof ServletWebRequest servlet
                && "HEAD".equals(servlet.getRequest().getMethod());
        return new ResponseEntity<>(head ? null : body, headers, status);
    }
}
