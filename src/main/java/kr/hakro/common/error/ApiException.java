package kr.hakro.common.error;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldErrorItem> errors = new ArrayList<>();
    private final Map<String, Object> properties = new LinkedHashMap<>();
    private @Nullable Integer retryAfterSeconds;

    public ApiException(ErrorCode code, String detail) {
        super(detail);
        this.code = code;
    }

    public ApiException withErrors(List<FieldErrorItem> items) {
        errors.addAll(items);
        return this;
    }

    public ApiException withProperty(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public ApiException withRetryAfterSeconds(int seconds) {
        this.retryAfterSeconds = seconds;
        return this;
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldErrorItem> errors() {
        return List.copyOf(errors);
    }

    public Map<String, Object> properties() {
        return Map.copyOf(properties);
    }

    public @Nullable Integer retryAfterSeconds() {
        return retryAfterSeconds;
    }
}