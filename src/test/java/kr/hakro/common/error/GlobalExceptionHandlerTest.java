package kr.hakro.common.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

class GlobalExceptionHandlerTest {

    enum TestCode implements ErrorCode {
        OTP_INVALID(HttpStatus.valueOf(422), "인증번호가 맞지 않아요");

        private final HttpStatus status;
        private final String title;

        TestCode(HttpStatus status, String title) {
            this.status = status;
            this.title = title;
        }

        @Override public HttpStatus status() { return status; }
        @Override public String title() { return title; }
    }

    record Body(@NotBlank String email) {}

    @RestController
    static class ThrowingController {
        @GetMapping("/business")
        void business() {
            throw new ApiException(TestCode.OTP_INVALID, "코드가 틀렸어요").withProperty("remainingAttempts", 3);
        }

        @GetMapping("/busy")
        void busy() {
            throw new ApiException(CommonErrorCode.SERVICE_BUSY, "잠시 후 다시 시도해 주세요").withRetryAfterSeconds(2);
        }

        @GetMapping("/fields")
        void fields() {
            throw new ApiException(CommonErrorCode.INVALID_REQUEST, "입력값을 확인해 주세요")
                    .withErrors(List.of(new FieldErrorItem("targetCredit", "1 이상이어야 해요")));
        }

        @PostMapping("/validate")
        void validate(@Valid @RequestBody Body body) {}

        @GetMapping("/boom")
        void boom() {
            throw new IllegalStateException("secret internals");
        }
    }

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void busyErrorSetsRetryAfterHeader() throws Exception {
        mvc.perform(get("/busy"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.code").value("SERVICE_BUSY"));
    }

    @Test
    void fieldErrorsAreListed() throws Exception {
        mvc.perform(get("/fields"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("targetCredit"))
                .andExpect(jsonPath("$.errors[0].reason").value("1 이상이어야 해요"));
    }

    @Test
    void businessErrorHasCodeAndExtraProperty() throws Exception {
        mvc.perform(get("/business"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("OTP_INVALID"))
                .andExpect(jsonPath("$.title").value("인증번호가 맞지 않아요"))
                .andExpect(jsonPath("$.detail").value("코드가 틀렸어요"))
                .andExpect(jsonPath("$.remainingAttempts").value(3))
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void beanValidationFailureIs400WithFieldErrors() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @Test
    void malformedJsonIs400() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unexpectedErrorIs500WithoutInternals() throws Exception {
        mvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("서버 오류가 발생했어요"));
    }
}