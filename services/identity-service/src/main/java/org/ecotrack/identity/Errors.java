package org.ecotrack.identity;

import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
class Errors {

  @ExceptionHandler(Exception.class)
  ResponseEntity<?> error(Exception e) {
    if (!(e instanceof IllegalArgumentException)) org.slf4j.LoggerFactory.getLogger(Errors.class).warn(
      "Request rejected {} at {}",
      e.getClass().getSimpleName(),
      e.getStackTrace()[0]
    );
    int status =
      e instanceof ErrorResponse err
        ? err.getStatusCode().value()
        : e instanceof DataIntegrityViolationException
          ? 409
          : e instanceof IllegalArgumentException ||
              e instanceof org.springframework.http.converter.HttpMessageNotReadableException
            ? 400
            : 500;
    return ResponseEntity.status(status).body(
      Map.of(
        "code",
        "IDENTITY_" + status,
        "message",
        "Request could not be completed",
        "correlationId",
        Accounts.correlation()
      )
    );
  }
}
