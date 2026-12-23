package ai.treinai.api.records;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public final class MeasurementDtos {
    private MeasurementDtos() {
    }

    public record MeasurementRequest(
            @NotNull UUID clientId,
            @NotNull @PastOrPresent LocalDate measurementDate,
            @DecimalMin("0.1") @DecimalMax("1000.0") @Digits(integer = 4, fraction = 3) BigDecimal weightKg,
            @DecimalMin("0.1") @DecimalMax("500.0") @Digits(integer = 3, fraction = 2) BigDecimal waistCm,
            @DecimalMin("0.1") @DecimalMax("500.0") @Digits(integer = 3, fraction = 2) BigDecimal chestCm,
            @DecimalMin("0.1") @DecimalMax("200.0") @Digits(integer = 3, fraction = 2) BigDecimal armCm,
            @DecimalMin("0.1") @DecimalMax("300.0") @Digits(integer = 3, fraction = 2) BigDecimal thighCm,
            @DecimalMin("0.0") @DecimalMax("24.0") @Digits(integer = 2, fraction = 2) BigDecimal sleepHours,
            @Size(max = 4000) String notes) {
    }
}
