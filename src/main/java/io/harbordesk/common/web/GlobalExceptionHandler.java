package io.harbordesk.common.web;

import io.harbordesk.common.error.BaseException;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(BaseException.class)
  public ResponseEntity<Map<String, String>> handleAuth(BaseException e) {
    return ResponseEntity.status(e.getErrorCode().getHttpStatus()).body(
      Map.of("code", e.getErrorCode().getCode(), "message", e.getMessage())
    );
  }

  /** A unique constraint fired because another request changed the same rows first. */
  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<Map<String, String>> handleConflict() {
    return ResponseEntity.status(409).body(
      Map.of("message", "记录已变化，请刷新后重试")
    );
  }
}
