package br.com.gregfabio.gamersbusiness.domain.model.recommendation;

/** Persisted generation state. PROCESSING is internal and is exposed to clients as pending. */
public enum RecommendationStatus {
    PENDING,
    PROCESSING,
    READY,
    FAILED,
    EMPTY
}
