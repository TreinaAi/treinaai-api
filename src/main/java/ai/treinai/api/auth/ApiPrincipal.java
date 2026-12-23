package ai.treinai.api.auth;

import java.util.UUID;

public record ApiPrincipal(UUID userId, String email, boolean admin) {
}
