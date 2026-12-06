package com.i2000.grok;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the Grok (xAI) API.
 * The API key is read from the XAI_API_KEY environment variable
 * (see application.yml) and is never committed to the repository.
 */
@ConfigurationProperties(prefix = "xai")
public record GrokProperties(String apiKey, String baseUrl, String model) {

    public GrokProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.x.ai/v1";
        }
        if (model == null || model.isBlank()) {
            model = "grok-4";
        }
    }
}
