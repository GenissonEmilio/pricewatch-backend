package com.pricewatch.api.shared.http;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.IdentityHashMap;
import org.springframework.beans.BeanUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(DomainConflictException.class)
    ResponseEntity<Object> conflict(DomainConflictException exception, WebRequest request) {
        return response(exception.envelope(), new HttpHeaders(), HttpStatusCode.valueOf(409), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        // Neither log the exception nor echo its text: it can contain SQL, credentials or tokens.
        var failure = failureStatus(exception);
        return response(HttpErrors.forStatus(failure.status().value()), failure.headers(), failure.status(), request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var fields = new ArrayList<ErrorEnvelope.FieldError>();
        if (status.value() == 400) {
            if (exception instanceof MethodArgumentNotValidException invalid) {
                invalid.getBindingResult().getFieldErrors().forEach(error ->
                        fields.add(field(declaredRoot(error.getField(), invalid.getBindingResult().getTarget()))));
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

    private record FailureStatus(HttpStatusCode status, HttpHeaders headers) {}

    private static FailureStatus failureStatus(Throwable exception) {
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable current = exception; current != null && visited.add(current); current = current.getCause()) {
            if (current instanceof ResponseStatusException http) {
                return new FailureStatus(http.getStatusCode(), http.getHeaders());
            }
            var annotation = AnnotatedElementUtils.findMergedAnnotation(current.getClass(), ResponseStatus.class);
            if (annotation != null) return new FailureStatus(annotation.code(), new HttpHeaders());
        }
        return new FailureStatus(HttpStatusCode.valueOf(500), new HttpHeaders());
    }

    private static String declaredRoot(String path, Object target) {
        if (target == null) return "body";
        int end = path.length();
        for (char separator : new char[]{'.', '['}) {
            int index = path.indexOf(separator);
            if (index >= 0) end = Math.min(end, index);
        }
        String root = path.substring(0, end);
        var member = ReflectionUtils.findField(target.getClass(), root);
        if (member != null && !Modifier.isStatic(member.getModifiers())) return root;
        if (BeanUtils.getPropertyDescriptor(target.getClass(), root) != null) return root;
        // Never attempt to strip brackets with a regex: a map key itself can contain ] or dots.
        return "body";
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
