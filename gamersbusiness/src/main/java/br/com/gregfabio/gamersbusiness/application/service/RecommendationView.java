package br.com.gregfabio.gamersbusiness.application.service;

import java.time.Instant;
import java.util.List;

import br.com.gregfabio.gamersbusiness.domain.model.Game;

/**
 * What a user sees. {@code stale} marks items from a previous generation (shown while a new one is
 * pending or after a failure), so the interface never presents them as freshly generated.
 */
public record RecommendationView(
        Status status,
        Instant generatedAt,
        boolean stale,
        String message,
        List<Item> items) {
    public RecommendationView {
        items = List.copyOf(items);
    }

    public enum Status {
        DISABLED,
        UNAVAILABLE,
        EMPTY,
        PENDING,
        READY,
        FAILED
    }

    public record Item(Game game, String reason) {
    }

    static RecommendationView of(Status status, String message) {
        return new RecommendationView(status, null, false, message, List.of());
    }
}
