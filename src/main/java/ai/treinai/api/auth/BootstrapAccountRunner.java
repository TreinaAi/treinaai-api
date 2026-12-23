package ai.treinai.api.auth;

import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

@Component
public class BootstrapAccountRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapAccountRunner.class);

    private final UserAccountRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Validator validator;
    private final String email;
    private final String password;

    public BootstrapAccountRunner(
            UserAccountRepository users,
            PasswordEncoder passwordEncoder,
            Validator validator,
            @Value("${app.auth.bootstrap-email:}") String email,
            @Value("${app.auth.bootstrap-password:}") String password) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.validator = validator;
        this.email = email;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            return;
        }
        int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (email.isBlank() || password.isBlank() || passwordBytes < AuthService.MIN_PASSWORD_BYTES
                || passwordBytes > AuthService.MAX_PASSWORD_BYTES || email.length() > 320) {
            throw new IllegalStateException("Bootstrap requires a valid email and a password of 12 to 72 bytes.");
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        if (!validator.validate(new AuthDtos.LoginRequest(normalizedEmail, password)).isEmpty()) {
            throw new IllegalStateException("Bootstrap requires a valid email and password.");
        }
        if (users.findByEmail(normalizedEmail).isPresent()) {
            // Existing accounts are never modified, so restarts with the variables still set are safe.
            log.info("Bootstrap account already exists; bootstrap variables were ignored.");
            return;
        }
        users.save(new UserAccount(UUID.randomUUID(), normalizedEmail, passwordEncoder.encode(password), true));
        log.info("Bootstrap admin account provisioned.");
    }
}
