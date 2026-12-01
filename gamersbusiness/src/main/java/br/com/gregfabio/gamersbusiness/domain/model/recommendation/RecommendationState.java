package br.com.gregfabio.gamersbusiness.domain.model.recommendation;

import java.time.Instant;

public record RecommendationState(
        long userId,
        RecommendationStatus status,
        long requestedVersion,
        String requestedFingerprint,
        String generatedFingerprint,
        Instant generatedAt,
        String error,
        Instant updatedAt) {
}
