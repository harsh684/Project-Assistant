package com.projectanalyser.ingestion.parser;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param baseUrl where the toolbox sidecar is listening
 * @param timeout per-file parse ceiling; a pathological file must not stall a job
 */
@ConfigurationProperties(prefix = "toolbox")
public record ToolboxProperties(String baseUrl, Duration timeout) {}
