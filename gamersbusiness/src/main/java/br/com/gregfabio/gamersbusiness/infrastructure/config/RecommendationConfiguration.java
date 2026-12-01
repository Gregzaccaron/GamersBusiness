package br.com.gregfabio.gamersbusiness.infrastructure.config;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import br.com.gregfabio.gamersbusiness.application.service.RecommendationSettings;
import br.com.gregfabio.gamersbusiness.infrastructure.ai.OpenAiSettings;

@Configuration
@EnableScheduling
public class RecommendationConfiguration {
    @Bean
    OpenAiSettings openAiSettings(
            @Value("${app.ai.openai.api-key:}") String apiKey,
            @Value("${app.ai.openai.model:gpt-5.6-terra}") String model,
            @Value("${app.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${app.ai.openai.timeout-seconds:90}") long timeoutSeconds,
            @Value("${app.ai.openai.max-output-tokens:6000}") int maxOutputTokens,
            @Value("${app.ai.openai.reasoning-effort:}") String reasoningEffort) {
        return new OpenAiSettings(apiKey, model, baseUrl, Duration.ofSeconds(timeoutSeconds), maxOutputTokens,
                reasoningEffort);
    }

    @Bean
    RecommendationSettings recommendationSettings(
            @Value("${app.ai.recommendations.enabled:false}") boolean enabled, OpenAiSettings openAi) {
        return new RecommendationSettings(enabled, openAi.configured());
    }
}
