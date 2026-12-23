package ai.treinai.api.records;

import ai.treinai.api.error.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class StoredRecordService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper canonicalMapper;

    public StoredRecordService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.canonicalMapper = objectMapper.copy()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    @Transactional
    public CreateResult<SessionDtos.SessionRequest> createSession(
            UUID userId, SessionDtos.SessionRequest session) {
        String payload = serialize(session);
        String hash = sha256(payload);
        UUID id = UUID.randomUUID();
        List<UUID> inserted = jdbc.query("""
                INSERT INTO workout_session(id, user_id, client_id, training_date, content_hash, payload)
                VALUES (?, ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT (user_id, client_id) DO NOTHING
                RETURNING id
                """, (rs, row) -> rs.getObject(1, UUID.class),
                id, userId, session.clientId(), session.trainingDate(), hash, payload);
        if (!inserted.isEmpty()) {
            return new CreateResult<>(true, session);
        }
        return resolveDuplicate("workout_session", userId, session.clientId(), hash, session);
    }

    @Transactional(readOnly = true)
    public PageResponse<SessionDtos.SessionRequest> listSessions(UUID userId, int page, int size) {
        return page(
                "workout_session", "training_date", userId, page, size,
                this::readSession);
    }

    @Transactional(readOnly = true)
    public SessionDtos.SessionRequest getSession(UUID userId, UUID clientId) {
        return get("workout_session", userId, clientId, this::readSession);
    }

    @Transactional
    public void deleteSession(UUID userId, UUID clientId) {
        delete("workout_session", userId, clientId);
    }

    @Transactional
    public CreateResult<MeasurementDtos.MeasurementRequest> createMeasurement(
            UUID userId, MeasurementDtos.MeasurementRequest measurement) {
        String payload = serialize(measurement);
        String hash = sha256(payload);
        UUID id = UUID.randomUUID();
        List<UUID> inserted = jdbc.query("""
                INSERT INTO body_measurement(id, user_id, client_id, measurement_date, content_hash, payload)
                VALUES (?, ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT (user_id, client_id) DO NOTHING
                RETURNING id
                """, (rs, row) -> rs.getObject(1, UUID.class),
                id, userId, measurement.clientId(), measurement.measurementDate(), hash, payload);
        if (!inserted.isEmpty()) {
            return new CreateResult<>(true, measurement);
        }
        return resolveDuplicate("body_measurement", userId, measurement.clientId(), hash, measurement);
    }

    @Transactional(readOnly = true)
    public PageResponse<MeasurementDtos.MeasurementRequest> listMeasurements(UUID userId, int page, int size) {
        return page(
                "body_measurement", "measurement_date", userId, page, size,
                this::readMeasurement);
    }

    @Transactional(readOnly = true)
    public MeasurementDtos.MeasurementRequest getMeasurement(UUID userId, UUID clientId) {
        return get("body_measurement", userId, clientId, this::readMeasurement);
    }

    @Transactional
    public void deleteMeasurement(UUID userId, UUID clientId) {
        delete("body_measurement", userId, clientId);
    }

    private <T> CreateResult<T> resolveDuplicate(
            String table, UUID userId, UUID clientId, String incomingHash, T incoming) {
        String existingHash = jdbc.queryForObject(
                "SELECT content_hash FROM " + table + " WHERE user_id = ? AND client_id = ?",
                String.class, userId, clientId);
        if (!incomingHash.equals(existingHash.trim())) {
            throw new ApiException(409, "idempotency_conflict",
                    "This clientId already exists with different content.");
        }
        return new CreateResult<>(false, incoming);
    }

    private <T> PageResponse<T> page(
            String table, String dateColumn, UUID userId, int page, int size, PayloadReader<T> reader) {
        long offset = (long) page * size;
        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE user_id = ?", Long.class, userId);
        List<T> records = jdbc.query(
                "SELECT payload::text FROM " + table +
                        " WHERE user_id = ? ORDER BY " + dateColumn + " DESC, client_id ASC LIMIT ? OFFSET ?",
                (rs, row) -> reader.read(rs.getString(1)), userId, size, offset);
        return PageResponse.of(records, page, size, total == null ? 0 : total);
    }

    private <T> T get(String table, UUID userId, UUID clientId, PayloadReader<T> reader) {
        List<T> records = jdbc.query(
                "SELECT payload::text FROM " + table + " WHERE user_id = ? AND client_id = ?",
                (rs, row) -> reader.read(rs.getString(1)), userId, clientId);
        if (records.isEmpty()) {
            throw notFound();
        }
        return records.getFirst();
    }

    private void delete(String table, UUID userId, UUID clientId) {
        int deleted = jdbc.update("DELETE FROM " + table + " WHERE user_id = ? AND client_id = ?", userId, clientId);
        if (deleted == 0) {
            throw notFound();
        }
    }

    private SessionDtos.SessionRequest readSession(String payload) {
        return deserialize(payload, SessionDtos.SessionRequest.class);
    }

    private MeasurementDtos.MeasurementRequest readMeasurement(String payload) {
        return deserialize(payload, MeasurementDtos.MeasurementRequest.class);
    }

    private <T> T deserialize(String payload, Class<T> type) {
        try {
            return canonicalMapper.readValue(payload, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("A stored record could not be decoded.", exception);
        }
    }

    private String serialize(Object value) {
        try {
            return canonicalMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("A record could not be encoded.", exception);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available.", exception);
        }
    }

    private static ApiException notFound() {
        return new ApiException(404, "record_not_found", "Record was not found.");
    }

    public record CreateResult<T>(boolean created, T record) {
    }

    @FunctionalInterface
    private interface PayloadReader<T> {
        T read(String payload);
    }
}
