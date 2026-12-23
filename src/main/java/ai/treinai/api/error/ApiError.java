package ai.treinai.api.error;

import java.time.Instant;
import java.util.List;

public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        List<FieldViolation> details) {
    public record FieldViolation(String field, String message) {
    }
}
