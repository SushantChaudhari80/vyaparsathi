package in.vyaparsetu.backend.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> badRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(errorBody(exception.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> validation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .findFirst()
                .orElse("Validation failed");
        return ResponseEntity.badRequest().body(errorBody(message));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException exception) {
        String message = exception.getReason() == null
                ? "Request rejected"
                : exception.getReason();
        return ResponseEntity.status(exception.getStatusCode()).body(errorBody(message));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> error(Exception exception) {
        return ResponseEntity.internalServerError()
                .body(errorBody("Internal server error"));
    }

    private static Map<String, Object> errorBody(String message) {
        return Map.of("timestamp", Instant.now(), "message", message);
    }
}
