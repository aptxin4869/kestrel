package dev.kestrel.identity;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiErrorAdvice {
    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException exception, HttpServletRequest request) {
        return error(exception.status(), exception.code(), exception.getMessage(), List.of(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, Object>> validation(MethodArgumentNotValidException exception, HttpServletRequest request) {
        List<Map<String, String>> details = exception.getBindingResult().getFieldErrors().stream()
                .map(field -> Map.of("field", field.getField(), "message", Objects.toString(field.getDefaultMessage(), "Invalid value")))
                .toList();
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid request", details, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, Object>> duplicate(DataIntegrityViolationException exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "CONFLICT", "Resource already exists or violates a constraint", List.of(), request);
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message,
            List<?> details, HttpServletRequest request) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (status == HttpStatus.TOO_MANY_REQUESTS) response.header("Retry-After", "60");
        return response.body(Map.of(
                "error", Map.of("code", code, "message", message, "details", details),
                "requestId", Objects.toString(request.getAttribute("requestId"), "")));
    }
}
