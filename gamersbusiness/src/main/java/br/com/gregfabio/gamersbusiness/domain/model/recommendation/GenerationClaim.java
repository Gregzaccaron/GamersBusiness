package br.com.gregfabio.gamersbusiness.domain.model.recommendation;

/** A pending task taken by the worker for one exact requested version. */
public record GenerationClaim(long userId, long version) {
}
