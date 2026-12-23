package ai.treinai.api;

import ai.treinai.api.auth.UserAccount;
import ai.treinai.api.auth.UserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class RecordsApiIntegrationTest {
    private static final String PASSWORD = "local-test-password";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    UserAccountRepository users;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    JdbcTemplate jdbc;

    private String email;
    private String token;

    @BeforeEach
    void createAccountAndLogin() throws Exception {
        email = "test-" + UUID.randomUUID() + "@example.test";
        users.save(new UserAccount(UUID.randomUUID(), email, passwordEncoder.encode(PASSWORD)));
        String response = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        token = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(response).get("accessToken").asText();
    }

    @Test
    void storesSessionsWithAlternativesAndTimedSetsAndEnforcesOwnership() throws Exception {
        UUID clientId = UUID.randomUUID();
        String payload = session(clientId);

        mvc.perform(post("/api/v1/sessions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exercises[0].plannedExerciseName", is("Bench press")))
                .andExpect(jsonPath("$.exercises[0].executedExerciseName", is("Dumbbell press")))
                .andExpect(jsonPath("$.exercises[0].sets[1].unit", is("SECONDS")))
                .andExpect(jsonPath("$.exercises[0].sets[1].quantity", is(45)));

        mvc.perform(post("/api/v1/sessions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/sessions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(payload.replace("offline-created", "changed")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("idempotency_conflict")));

        mvc.perform(get("/api/v1/sessions/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId", is(clientId.toString())));

        String otherToken = createSecondAccountAndLogin();
        mvc.perform(get("/api/v1/sessions/" + clientId).header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/sessions/" + clientId).header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/sessions").header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(0)));

        mvc.perform(delete("/api/v1/sessions/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/sessions/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void measurementsPreserveDecimalsAndRejectEmptyValuesAndChangedReplay() throws Exception {
        UUID clientId = UUID.randomUUID();
        String measurement = """
                {"clientId":"%s","measurementDate":"2025-01-02","weightKg":71.250,"waistCm":82.40}
                """.formatted(clientId);

        mvc.perform(post("/api/v1/measurements").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(measurement))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.weightKg", is(71.250)))
                .andExpect(jsonPath("$.waistCm", is(82.40)));

        mvc.perform(post("/api/v1/measurements").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(measurement))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/measurements").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(measurement.replace("71.250", "72.250")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("idempotency_conflict")));

        UUID emptyMeasurementId = UUID.randomUUID();
        mvc.perform(post("/api/v1/measurements").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":"%s","measurementDate":"2025-01-02"}
                                """.formatted(emptyMeasurementId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.weightKg").value(org.hamcrest.Matchers.nullValue()));

        String stored = mvc.perform(get("/api/v1/measurements/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weightKg", is(71.250)))
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(stored.contains("\"weightKg\":71.250"));
        org.junit.jupiter.api.Assertions.assertTrue(stored.contains("\"chestCm\":null"));

        mvc.perform(delete("/api/v1/measurements/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/measurements/" + clientId).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsInvalidSessionAndRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/sessions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("unauthenticated")));

        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title", is("TreinAi API")))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme", is("bearer")))
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/sessions'].get.security[0].bearerAuth").isArray());

        mvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());

        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("UP")))
                .andExpect(jsonPath("$.components").doesNotExist());

        mvc.perform(post("/api/v1/sessions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":"%s","trainingDate":"2025-01-01","exercises":[{"sets":[{"quantity":0,"unit":"REPETITIONS"}]}]}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("validation_failed")));
    }

    @Test
    void logoutRevokesTokenAndFailedLoginsAreRateLimited() throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            mvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"%s","password":"incorrect-password"}
                                    """.formatted(email)))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"incorrect-password"}
                                """.formatted(email)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code", is("login_rate_limited")));

        mvc.perform(get("/api/v1/auth/me").header("Authorization", bearer()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", bearer()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", bearer()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentIdenticalReplaysCreateExactlyOneRecord() throws Exception {
        UUID clientId = UUID.randomUUID();
        String payload = session(clientId);
        int requests = 8;
        var executor = Executors.newFixedThreadPool(requests);
        var ready = new CountDownLatch(requests);
        var start = new CountDownLatch(1);
        try {
            var futures = new java.util.ArrayList<Future<Integer>>();
            for (int i = 0; i < requests; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mvc.perform(post("/api/v1/sessions").header("Authorization", bearer())
                                    .contentType(MediaType.APPLICATION_JSON).content(payload))
                            .andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            start.countDown();
            int created = 0;
            int replayed = 0;
            for (Future<Integer> future : futures) {
                int statusCode = future.get();
                if (statusCode == 201) {
                    created++;
                } else if (statusCode == 200) {
                    replayed++;
                }
            }
            org.junit.jupiter.api.Assertions.assertEquals(1, created);
            org.junit.jupiter.api.Assertions.assertEquals(requests - 1, replayed);
            org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject(
                    "SELECT count(*) FROM workout_session WHERE client_id = ?", Integer.class, clientId));
        } finally {
            executor.shutdownNow();
        }
    }

    private String createSecondAccountAndLogin() throws Exception {
        String otherEmail = "other-" + UUID.randomUUID() + "@example.test";
        users.save(new UserAccount(UUID.randomUUID(), otherEmail, passwordEncoder.encode(PASSWORD)));
        String response = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(otherEmail, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("accessToken").asText();
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String session(UUID clientId) {
        return """
                {
                  "clientId":"%s",
                  "trainingDate":"2025-01-02",
                  "weekNumber":3,
                  "workoutId":"A1",
                  "workoutName":"Upper body",
                  "exercises":[{
                    "plannedExerciseId":"press-01",
                    "plannedExerciseName":"Bench press",
                    "executedExerciseId":"press-02",
                    "executedExerciseName":"Dumbbell press",
                    "muscleGroup":"chest",
                    "substituted":true,
                    "substitutionReason":"Equipment unavailable",
                    "rir":2,
                    "restSeconds":90,
                    "sets":[
                      {"quantity":10,"unit":"REPETITIONS","loadKg":25.500},
                      {"quantity":45,"unit":"SECONDS","loadKg":null}
                    ]
                  }],
                  "notes":"offline-created"
                }
                """.formatted(clientId);
    }
}
