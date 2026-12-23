package ai.treinai.api.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String password) {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 64) String inviteCode,
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String password) {
    }

    public record LoginResponse(String accessToken, String tokenType, Instant expiresAt) {
    }

    public record UserResponse(UUID id, String email, boolean admin) {
    }

    public record InviteResponse(String code, Instant expiresAt) {
    }
}
