package kr.hakro.common.error;

import org.springframework.http.HttpStatus;

public enum CommonErrorCode implements ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않아요"), //400 입력이 잘못됨
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요해요"), //401 로그인이 안 됨
    ACCOUNT_DELETED(HttpStatus.UNAUTHORIZED, "탈퇴한 계정이에요"), // 401 탈퇴한 계정으로 접근
    CONSENT_REQUIRED(HttpStatus.FORBIDDEN, "개인정보 처리 동의가 필요해요"), // 403 개인정보 동의를 아직 안 함
    NOT_FOUND(HttpStatus.NOT_FOUND, "찾을 수 없어요"), // 404 대상이 없음
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류"), // 500 서버 내부 문제
    SERVICE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "서버가 바빠요"); // 503 서버가 바쁨 (재시도 안내)

    private final HttpStatus status;
    private final String title;

    CommonErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String title() {
        return title;
    }
}
