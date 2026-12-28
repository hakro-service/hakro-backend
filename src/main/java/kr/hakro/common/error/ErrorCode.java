package kr.hakro.common.error;

import org.springframework.http.HttpStatus;

/** 오류 코드. 패키지마다 이 인터페이스를 구현한 enum을 둔다. name()이 응답의 code 값이다. */
public interface ErrorCode {
    String name();

    HttpStatus status();

    String title();
}