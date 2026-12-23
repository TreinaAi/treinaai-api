package ai.treinai.api.records;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SessionDtos {
    private SessionDtos() {
    }

    public record SessionRequest(
            @NotNull UUID clientId,
            @NotNull @PastOrPresent LocalDate trainingDate,
            @Min(1) @Max(10000) Integer weekNumber,
            @Size(max = 100) String workoutId,
            @Size(max = 160) String workoutName,
            @NotNull @Size(max = 100) List<@Valid Exercise> exercises,
            @Size(max = 4000) String notes) {
    }

    public record Exercise(
            @Size(max = 100) String plannedExerciseId,
            @Size(max = 160) String plannedExerciseName,
            @Size(max = 100) String executedExerciseId,
            @Size(max = 160) String executedExerciseName,
            @Size(max = 100) String muscleGroup,
            Boolean substituted,
            @Size(max = 500) String substitutionReason,
            @Min(0) @Max(10) Integer rir,
            @Min(0) @Max(7200) Integer restSeconds,
            @Size(max = 2000) String notes,
            @NotNull @Size(max = 100) List<@Valid PerformedSet> sets) {
    }

    public record PerformedSet(
            @NotNull @Min(1) @Max(86400) Integer quantity,
            @NotNull SetUnit unit,
            @Digits(integer = 7, fraction = 3) @DecimalMin("0.0") BigDecimal loadKg) {
    }

    public enum SetUnit {
        REPETITIONS,
        SECONDS
    }
}
