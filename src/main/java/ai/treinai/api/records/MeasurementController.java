package ai.treinai.api.records;

import ai.treinai.api.auth.ApiPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Validated
@RestController
@RequestMapping("/api/v1/measurements")
public class MeasurementController {
    private final StoredRecordService records;

    public MeasurementController(StoredRecordService records) {
        this.records = records;
    }

    @PostMapping
    public ResponseEntity<MeasurementDtos.MeasurementRequest> create(
            @AuthenticationPrincipal ApiPrincipal principal,
            @Valid @RequestBody MeasurementDtos.MeasurementRequest request) {
        StoredRecordService.CreateResult<MeasurementDtos.MeasurementRequest> result =
                records.createMeasurement(principal.userId(), request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.record());
    }

    @GetMapping
    public PageResponse<MeasurementDtos.MeasurementRequest> list(
            @AuthenticationPrincipal ApiPrincipal principal,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return records.listMeasurements(principal.userId(), page, size);
    }

    @GetMapping("/{clientId}")
    public MeasurementDtos.MeasurementRequest get(
            @AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID clientId) {
        return records.getMeasurement(principal.userId(), clientId);
    }

    @DeleteMapping("/{clientId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID clientId) {
        records.deleteMeasurement(principal.userId(), clientId);
        return ResponseEntity.noContent().build();
    }
}
