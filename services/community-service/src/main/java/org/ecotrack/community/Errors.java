package org.ecotrack.community;

import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class Errors {

  @ExceptionHandler({
    ResponseStatusException.class,
    IllegalArgumentException.class,
    org.springframework.web.bind.MissingRequestHeaderException.class,
    tools.jackson.core.JacksonException.class,
    org.springframework.dao.DuplicateKeyException.class,
    MaxUploadSizeExceededException.class,
    org.springframework.web.bind.MethodArgumentNotValidException.class,
    org.springframework.http.converter.HttpMessageNotReadableException.class,
  })
  ResponseEntity<?> error(Exception e) {
    int code =
      e instanceof ResponseStatusException r
        ? r.getStatusCode().value()
        : e instanceof MaxUploadSizeExceededException
          ? 413
          : e instanceof org.springframework.dao.DuplicateKeyException
            ? 409
            : 400;
    return ResponseEntity.status(code).body(
      Map.of(
        "code",
        "COMMUNITY_" + code,
        "message",
        HttpStatus.valueOf(code).getReasonPhrase(),
        "correlationId",
        org.slf4j.MDC.get("correlationId")
      )
    );
  }
}
