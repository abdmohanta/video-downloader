package com.example.videodownloader;

import jakarta.validation.constraints.NotBlank;

public record DownloadRequest(@NotBlank String url, String jobId) {}
