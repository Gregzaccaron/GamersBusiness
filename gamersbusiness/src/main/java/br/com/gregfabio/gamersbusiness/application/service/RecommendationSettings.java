package br.com.gregfabio.gamersbusiness.application.service;

/**
 * @param enabled            AI_RECOMMENDATIONS_ENABLED
 * @param providerConfigured true when OPENAI_API_KEY is present (the key itself never reaches this layer)
 */
public record RecommendationSettings(boolean enabled, boolean providerConfigured) {
    public boolean active() {
        return enabled && providerConfigured;
    }
}
