package in.vyaparsetu.backend.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger logger = LoggerFactory.getLogger(ApiExceptionHandler.class);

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

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> dataIntegrity(DataIntegrityViolationException exception) {
        logger.warn("Request rejected by a database constraint", exception);
        return ResponseEntity.badRequest().body(errorBody(
                "Product data conflicts with existing data or violates a product constraint"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<?> unsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(errorBody("The product multipart field must use application/json"));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestPartException.class})
    ResponseEntity<?> invalidMultipartRequest(Exception exception) {
        return ResponseEntity.badRequest()
                .body(errorBody("Include a valid JSON 'product' part in the multipart request"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<?> uploadTooLarge(MaxUploadSizeExceededException exception) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(errorBody("Uploaded image exceeds the maximum allowed size"));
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
        logger.error("Unhandled API error", exception);
        return ResponseEntity.internalServerError()
                .body(errorBody("Internal server error"));
    }

    private static Map<String, Object> errorBody(String message) {
        return Map.of("timestamp", Instant.now(), "message", message);
    }
}
