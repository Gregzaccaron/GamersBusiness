package br.com.gregfabio.gamersbusiness.domain.model.recommendation;

/** One validated suggestion: an existing catalogue game ID and a Portuguese justification. */
public record RecommendationItem(long gameId, String reason) {
}
