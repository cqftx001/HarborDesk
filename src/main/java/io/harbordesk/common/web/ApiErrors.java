package io.harbordesk.common.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Small helpers for the HTTP errors the desk APIs return. */
public final class ApiErrors {

  private ApiErrors() {}

  public static ResponseStatusException badRequest(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  public static ResponseStatusException notFound() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "记录不存在");
  }

  public static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }

  /** True when the text is present, not blank and at most {@code max} characters. */
  public static boolean hasText(String text, int max) {
    return text != null && !text.isBlank() && text.length() <= max;
  }
}
