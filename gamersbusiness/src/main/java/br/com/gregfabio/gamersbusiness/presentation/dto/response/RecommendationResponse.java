package br.com.gregfabio.gamersbusiness.presentation.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import br.com.gregfabio.gamersbusiness.application.service.RecommendationView;

/**
 * {@code status}: disabled | unavailable | empty | pending | ready | failed.
 * {@code stale}: the items come from a previous generation (shown while pending or after a failure).
 */
public record RecommendationResponse(
        String status,
        Instant generatedAt,
        boolean stale,
        String message,
        List<Item> items) {
    public RecommendationResponse {
        items = List.copyOf(items);
    }

    public record Item(GameResponse game, String reason) {
    }

    public static RecommendationResponse from(RecommendationView view) {
        return new RecommendationResponse(
                view.status().name().toLowerCase(Locale.ROOT),
                view.generatedAt(),
                view.stale(),
                view.message(),
                view.items().stream().map(item -> new Item(GameResponse.from(item.game()), item.reason())).toList());
    }
}
