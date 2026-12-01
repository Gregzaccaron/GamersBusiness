package br.com.gregfabio.gamersbusiness.infrastructure.ai;

import java.time.Duration;

/** Backend-only OpenAI configuration. {@link #toString()} masks the key so it never reaches logs. */
public record OpenAiSettings(
        String apiKey,
        String model,
        String baseUrl,
        Duration timeout,
        int maxOutputTokens,
        String reasoningEffort) {
    public OpenAiSettings {
        apiKey = apiKey == null ? "" : apiKey.strip();
        model = model == null || model.isBlank() ? "gpt-5.6-terra" : model.strip();
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.openai.com/v1" : baseUrl.strip();
        reasoningEffort = reasoningEffort == null ? "" : reasoningEffort.strip();
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalStateException("OPENAI_TIMEOUT_SECONDS must be greater than zero");
        }
        if (maxOutputTokens < 256) {
            throw new IllegalStateException("OPENAI_MAX_OUTPUT_TOKENS must be at least 256");
        }
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    @Override
    public String toString() {
        return "OpenAiSettings[apiKey=" + (configured() ? "***" : "<empty>") + ", model=" + model
                + ", baseUrl=" + baseUrl + ", timeout=" + timeout + ", maxOutputTokens=" + maxOutputTokens
                + ", reasoningEffort=" + reasoningEffort + "]";
    }
}
