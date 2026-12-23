package ai.treinai.api.auth;

import ai.treinai.api.error.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {
    static final int MIN_PASSWORD_BYTES = 12;
    static final int MAX_PASSWORD_BYTES = 72;
    // Crockford-style alphabet without ambiguous characters (0/O, 1/I/L, U).
    private static final String INVITE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int INVITE_CODE_LENGTH = 20;
    private static final int MAX_INVITE_FAILURES = 5;

    private final UserAccountRepository users;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final Duration tokenLifetime;
    private final Duration inviteLifetime;
    private final String fakePasswordHash;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserAccountRepository users,
            JdbcTemplate jdbc,
            PasswordEncoder passwordEncoder,
            @Value("${app.auth.token-lifetime:PT12H}") Duration tokenLifetime,
            @Value("${app.auth.invite-lifetime:P7D}") Duration inviteLifetime) {
        this.users = users;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.tokenLifetime = tokenLifetime;
        this.inviteLifetime = inviteLifetime;
        this.fakePasswordHash = passwordEncoder.encode("not-a-real-user-password");
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthDtos.LoginResponse login(AuthDtos.LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(400, "invalid_password_length", "Password exceeds the supported length.");
        }
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String loginKey = sha256(email);

        Boolean locked = jdbc.queryForObject(
                "SELECT COALESCE(bool_or(locked_until > now()), false) FROM login_attempt WHERE login_key = ?",
                Boolean.class, loginKey);
        if (Boolean.TRUE.equals(locked)) {
            throw new ApiException(429, "login_rate_limited", "Too many failed login attempts.");
        }

        UserAccount user = users.findByEmail(email).orElse(null);
        String candidateHash = user == null ? fakePasswordHash : user.getPasswordHash();
        if (!passwordEncoder.matches(request.password(), candidateHash) || user == null) {
            recordFailure(loginKey);
            throw new ApiException(401, "invalid_credentials", "Email or password is incorrect.");
        }

        jdbc.update("DELETE FROM login_attempt WHERE login_key = ?", loginKey);
        return issueToken(user.getId());
    }

    // Failed attempts are committed so they count against the invite.
    @Transactional(noRollbackFor = ApiException.class)
    public AuthDtos.LoginResponse register(AuthDtos.RegisterRequest request) {
        int passwordBytes = request.password().getBytes(StandardCharsets.UTF_8).length;
        if (passwordBytes < MIN_PASSWORD_BYTES || passwordBytes > MAX_PASSWORD_BYTES) {
            throw new ApiException(400, "invalid_password_length",
                    "Password must have between 12 and 72 bytes.");
        }
        String codeHash = sha256(normalizeInviteCode(request.inviteCode()));
        Boolean validInvite = jdbc.query(
                "SELECT 1 FROM invite_code WHERE code_hash = ? AND used_at IS NULL AND expires_at > now() " +
                        "AND failed_attempts < ? FOR UPDATE",
                ResultSet::next, codeHash, MAX_INVITE_FAILURES);
        if (!Boolean.TRUE.equals(validInvite)) {
            throw new ApiException(400, "invalid_invite", "Invite code is invalid, expired or already used.");
        }

        String email = request.email().trim().toLowerCase(Locale.ROOT);
        // Checked before hashing so conflicts are cheap; ON CONFLICT still covers concurrent registrations.
        UUID userId = UUID.randomUUID();
        int inserted = users.findByEmail(email).isPresent() ? 0 : jdbc.update(
                "INSERT INTO app_user(id, email, password_hash, is_admin) VALUES (?, ?, ?, false) " +
                        "ON CONFLICT (email) DO NOTHING",
                userId, email, passwordEncoder.encode(request.password()));
        if (inserted == 0) {
            jdbc.update("UPDATE invite_code SET failed_attempts = failed_attempts + 1 WHERE code_hash = ?", codeHash);
            throw new ApiException(409, "email_already_registered", "An account already exists for this email.");
        }
        jdbc.update("UPDATE invite_code SET used_at = now(), used_by = ? WHERE code_hash = ?", userId, codeHash);
        return issueToken(userId);
    }

    @Transactional
    public AuthDtos.InviteResponse createInvite(UUID adminId) {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < INVITE_CODE_LENGTH; i++) {
            if (i > 0 && i % 4 == 0) {
                code.append('-');
            }
            code.append(INVITE_ALPHABET.charAt(secureRandom.nextInt(INVITE_ALPHABET.length())));
        }
        Instant expiresAt = Instant.now().plus(inviteLifetime);
        jdbc.update("INSERT INTO invite_code(code_hash, created_by, expires_at) VALUES (?, ?, ?)",
                sha256(normalizeInviteCode(code.toString())), adminId, Timestamp.from(expiresAt));
        return new AuthDtos.InviteResponse(code.toString(), expiresAt);
    }

    private AuthDtos.LoginResponse issueToken(UUID userId) {
        jdbc.update("DELETE FROM api_session WHERE expires_at <= now()");
        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        Instant expiresAt = Instant.now().plus(tokenLifetime);
        jdbc.update(
                "INSERT INTO api_session(token_hash, user_id, expires_at) VALUES (?, ?, ?)",
                sha256(token), userId, Timestamp.from(expiresAt));
        return new AuthDtos.LoginResponse(token, "Bearer", expiresAt);
    }

    @Transactional
    public void logout(String token) {
        jdbc.update("DELETE FROM api_session WHERE token_hash = ?", sha256(token));
    }

    @Transactional(readOnly = true)
    public ApiPrincipal authenticate(String token) {
        if (token == null || token.length() < 40 || token.length() > 100) {
            return null;
        }
        return jdbc.query(
                "SELECT u.id, u.email, u.is_admin FROM api_session s JOIN app_user u ON u.id = s.user_id " +
                        "WHERE s.token_hash = ? AND s.expires_at > now()",
                resultSet -> resultSet.next()
                        ? new ApiPrincipal(resultSet.getObject("id", UUID.class), resultSet.getString("email"),
                                resultSet.getBoolean("is_admin"))
                        : null,
                sha256(token));
    }

    private void recordFailure(String loginKey) {
        jdbc.update("""
                INSERT INTO login_attempt(login_key, failures, window_started_at, locked_until)
                VALUES (?, 1, now(), NULL)
                ON CONFLICT (login_key) DO UPDATE SET
                    failures = CASE
                        WHEN login_attempt.window_started_at < now() - interval '15 minutes' THEN 1
                        ELSE login_attempt.failures + 1
                    END,
                    locked_until = CASE
                        WHEN login_attempt.window_started_at < now() - interval '15 minutes' THEN NULL
                        WHEN login_attempt.failures + 1 >= 5 THEN now() + interval '15 minutes'
                        ELSE NULL
                    END,
                    window_started_at = CASE
                        WHEN login_attempt.window_started_at < now() - interval '15 minutes' THEN now()
                        ELSE login_attempt.window_started_at
                    END
                """, loginKey);
    }

    private static String normalizeInviteCode(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
