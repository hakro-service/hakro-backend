package kr.hakro.common.error;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException e) {
        ProblemDetail body = problem(e.code(), e.getMessage(), e.errors());
        e.properties().forEach(body::setProperty);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(e.code().status());
        if (e.retryAfterSeconds() != null) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
        }
        return builder.body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException e) {
        List<FieldErrorItem> items = e.getBindingResult().getFieldErrors().stream()
                .map(f -> new FieldErrorItem(f.getField(), String.valueOf(f.getDefaultMessage())))
                .toList();
        return respond(CommonErrorCode.INVALID_REQUEST, "입력값을 확인해 주세요", items);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> handleUnreadable(HttpMessageNotReadableException e) {
        return respond(CommonErrorCode.INVALID_REQUEST, "요청 본문을 읽을 수 없어요", List.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception e) {
        log.error("unexpected error", e);
        return respond(CommonErrorCode.INTERNAL_ERROR, "서버 오류가 발생했어요", List.of());
    }

    private static ResponseEntity<ProblemDetail> respond(ErrorCode code, String detail, List<FieldErrorItem> items) {
        return ResponseEntity.status(code.status()).body(problem(code, detail, items));
    }

    private static ProblemDetail problem(ErrorCode code, String detail, List<FieldErrorItem> items) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(code.status(), detail);
        body.setTitle(code.title());
        body.setProperty("code", code.name());
        body.setProperty("errors", items);
        return body;
    }
}