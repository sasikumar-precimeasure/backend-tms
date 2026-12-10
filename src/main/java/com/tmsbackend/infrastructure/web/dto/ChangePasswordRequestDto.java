package com.tmsbackend.infrastructure.web.dto;

import jakarta.validation.constraints.NotBlank;

public record ChangePasswordRequestDto(
        @NotBlank String currentPassword, @NotBlank String newPassword, @NotBlank String confirmPassword) {
}
