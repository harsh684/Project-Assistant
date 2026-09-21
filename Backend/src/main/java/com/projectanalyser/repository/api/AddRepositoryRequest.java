package com.projectanalyser.repository.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddRepositoryRequest(
        @NotBlank(message = "A GitHub repository URL is required.")
        @Size(max = 300, message = "That URL is implausibly long.")
        String url
) {}
