package com.travel.booking_service.exceptions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handle(Exception exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        String message = "An unexpected booking service error occurred. Please try again later.";
        Map<String, String> validationErrors = null;

        if (exception instanceof MethodArgumentNotValidException validation) {
            status = HttpStatus.BAD_REQUEST;
            message = "Please correct the highlighted fields and try again.";
            validationErrors = new LinkedHashMap<>();
            for (FieldError fieldError : validation.getBindingResult().getFieldErrors()) {
                validationErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
            }
        } else if (exception instanceof ConstraintViolationException) {
            status = HttpStatus.BAD_REQUEST;
            message = "One or more request parameters are invalid.";
        } else if (exception instanceof HttpMessageNotReadableException) {
            status = HttpStatus.BAD_REQUEST;
            message = "The request body is invalid or incomplete.";
        } else if (exception instanceof MethodArgumentTypeMismatchException) {
            status = HttpStatus.BAD_REQUEST;
            message = "One or more request values have an invalid format.";
        } else if (exception instanceof DataIntegrityViolationException) {
            status = HttpStatus.CONFLICT;
            message = "This booking change conflicts with the current booking state.";
        } else if (exception instanceof AccessDeniedException) {
            status = HttpStatus.FORBIDDEN;
            message = "You do not have permission to perform this action.";
        } else if (exception instanceof AuthenticationException) {
            status = HttpStatus.UNAUTHORIZED;
            message = "Please sign in again to continue.";
        } else if (exception instanceof ResponseStatusException responseStatus) {
            HttpStatus resolved = HttpStatus.resolve(responseStatus.getStatusCode().value());
            status = resolved == null ? HttpStatus.INTERNAL_SERVER_ERROR : resolved;
            message = status.is5xxServerError()
                    ? "An unexpected booking service error occurred. Please try again later."
                    : responseStatus.getReason() == null ? status.getReasonPhrase() : responseStatus.getReason();
        } else if (exception instanceof NoResourceFoundException || exception instanceof NoHandlerFoundException) {
            status = HttpStatus.NOT_FOUND;
            message = "The requested booking resource was not found.";
        } else if (exception instanceof HttpRequestMethodNotSupportedException) {
            status = HttpStatus.METHOD_NOT_ALLOWED;
            message = "This action is not supported for the requested resource.";
        } else if (exception instanceof RestClientException) {
            status = HttpStatus.BAD_GATEWAY;
            message = "A required travel service is temporarily unavailable. Please try again shortly.";
        } else if (exception instanceof IllegalArgumentException || exception instanceof IllegalStateException) {
            status = HttpStatus.BAD_REQUEST;
            message = "The request cannot be completed with the supplied information.";
        }

        if (status.is5xxServerError()) {
            logger.error("Unhandled booking-service exception path={}", request.getRequestURI(), exception);
        } else {
            logger.warn("Booking-service request rejected path={} status={} type={}",
                    request.getRequestURI(), status.value(), exception.getClass().getSimpleName());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        body.put("errorMessage", message);
        body.put("path", request.getRequestURI());
        if (validationErrors != null && !validationErrors.isEmpty()) body.put("validationErrors", validationErrors);
        return ResponseEntity.status(status).body(body);
    }
}
