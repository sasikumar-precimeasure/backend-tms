package com.tmsbackend.infrastructure.web.dto;

import jakarta.validation.constraints.NotBlank;

public record AdminSetPasswordRequestDto(@NotBlank String newPassword, @NotBlank String confirmPassword) {
}
