package ai.treinai.api;

import ai.treinai.api.auth.BootstrapAccountRunner;
import ai.treinai.api.auth.UserAccount;
import ai.treinai.api.auth.UserAccountRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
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

import java.util.Locale;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class InviteRegistrationIntegrationTest {
    private static final String PASSWORD = "local-test-password";
    private static final ObjectMapper JSON = new ObjectMapper();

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
    Validator validator;

    @Autowired
    JdbcTemplate jdbc;

    private String adminToken;

    @BeforeEach
    void createAdminAndLogin() throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@example.test";
        users.save(new UserAccount(UUID.randomUUID(), email, passwordEncoder.encode(PASSWORD), true));
        adminToken = login(email, PASSWORD);
    }

    @Test
    void invitedPersonRegistersOnceAndBecomesRegularUser() throws Exception {
        String code = createInvite(adminToken);
        String email = "Friend-" + UUID.randomUUID() + "@Example.test";

        String response = register(code.toLowerCase(Locale.ROOT).replace("-", " "), email, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType", is("Bearer")))
                .andReturn().getResponse().getContentAsString();
        String friendToken = JSON.readTree(response).get("accessToken").asText();

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + friendToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is(email.toLowerCase(Locale.ROOT))))
                .andExpect(jsonPath("$.admin", is(false)));
        login(email, PASSWORD);

        register(code, "another-" + UUID.randomUUID() + "@example.test", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("invalid_invite")));
        mvc.perform(post("/api/v1/invites").header("Authorization", "Bearer " + friendToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectedRegistrationsDoNotConsumeTheInvite() throws Exception {
        String code = createInvite(adminToken);
        String existing = "taken-" + UUID.randomUUID() + "@example.test";
        users.save(new UserAccount(UUID.randomUUID(), existing, passwordEncoder.encode(PASSWORD)));

        register(code, existing, PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("email_already_registered")));
        register(code, "short-" + UUID.randomUUID() + "@example.test", "too-short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("invalid_password_length")));
        register("AAAA-BBBB-CCCC-DDDD-EEEE", "nobody@example.test", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("invalid_invite")));

        register(code, "late-" + UUID.randomUUID() + "@example.test", PASSWORD)
                .andExpect(status().isCreated());
    }

    @Test
    void repeatedEmailConflictsInvalidateTheInvite() throws Exception {
        String code = createInvite(adminToken);
        String existing = "probe-" + UUID.randomUUID() + "@example.test";
        users.save(new UserAccount(UUID.randomUUID(), existing, passwordEncoder.encode(PASSWORD)));

        for (int attempt = 0; attempt < 5; attempt++) {
            register(code, existing, PASSWORD).andExpect(status().isConflict());
        }
        register(code, "new-" + UUID.randomUUID() + "@example.test", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("invalid_invite")));
    }

    @Test
    void expiredInvitesAreRejectedAndInvitesRequireAdmin() throws Exception {
        String code = createInvite(adminToken);
        jdbc.update("UPDATE invite_code SET expires_at = now() - interval '1 minute'");

        register(code, "expired-" + UUID.randomUUID() + "@example.test", PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("invalid_invite")));
        mvc.perform(post("/api/v1/invites"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void bootstrapIsIdempotentAndCreatesAdmin() {
        String email = "owner-" + UUID.randomUUID() + "@example.test";
        var runner = new BootstrapAccountRunner(users, passwordEncoder, validator, email, PASSWORD);

        runner.run(new DefaultApplicationArguments());
        assertDoesNotThrow(() -> runner.run(new DefaultApplicationArguments()));

        assertTrue(users.findByEmail(email).orElseThrow().isAdmin());
    }

    private String createInvite(String token) throws Exception {
        String response = mvc.perform(post("/api/v1/invites").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code", matchesPattern("[2-9A-Z]{4}(-[2-9A-Z]{4}){4}")))
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(response).get("code").asText();
    }

    private org.springframework.test.web.servlet.ResultActions register(
            String code, String email, String password) throws Exception {
        String body = JSON.writeValueAsString(java.util.Map.of(
                "inviteCode", code, "email", email, "password", password));
        return mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String login(String email, String password) throws Exception {
        String response = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(java.util.Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = JSON.readTree(response);
        return node.get("accessToken").asText();
    }
}
