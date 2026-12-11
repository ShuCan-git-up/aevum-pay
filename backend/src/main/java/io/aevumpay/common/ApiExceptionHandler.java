package io.aevumpay.common;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> handle(ApiException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(Map.of("error", exception.getCode(), "message", exception.getMessage()));
    }

    @ExceptionHandler(io.aevumpay.agent.RateLimitedException.class)
    public ResponseEntity<Map<String, Object>> handleRateLimited(io.aevumpay.agent.RateLimitedException exception) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("error", exception.getCode());
        body.put("message", exception.getMessage());
        if (exception.getRetryAfterSeconds() > 0) body.put("retryAfterSeconds", exception.getRetryAfterSeconds());
        ResponseEntity.BodyBuilder b = ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS);
        if (exception.getRetryAfterSeconds() > 0) b.header("Retry-After", Long.toString(exception.getRetryAfterSeconds()));
        return b.body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpected(Exception exception) {
        log.error("unhandled error", exception);
        return ResponseEntity.internalServerError()
                .body(Map.of("error", "internal", "message", "internal error"));
    }
}
