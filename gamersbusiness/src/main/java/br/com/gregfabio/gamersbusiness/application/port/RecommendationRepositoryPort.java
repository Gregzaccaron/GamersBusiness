package br.com.gregfabio.gamersbusiness.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import br.com.gregfabio.gamersbusiness.domain.model.recommendation.GenerationClaim;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationState;

public interface RecommendationRepositoryPort {
    Optional<RecommendationState> findState(long userId);

    /** Items of the last successfully published generation, in recommendation order. */
    List<RecommendationItem> findItems(long userId);

    /**
     * Creates or bumps a pending generation for the given library fingerprint. Does nothing when the
     * same fingerprint is already requested, so repeated reads or restarts never duplicate paid calls.
     *
     * @return true when a new pending version was recorded
     */
    boolean requestGeneration(long userId, String fingerprint, Instant now);

    /** Re-queues a FAILED or EMPTY state for the same library (explicit retry or new catalogue games). */
    boolean requeue(long userId, Instant now);

    /** Marks the user as having nothing to recommend (empty library or no remaining candidates). */
    void markEmpty(long userId, String fingerprint, Instant now);

    /** Atomically moves up to {@code limit} PENDING rows to PROCESSING. */
    List<GenerationClaim> claimPending(int limit, Instant now);

    /** Startup recovery: work interrupted by a shutdown goes back to PENDING. */
    int resetInterrupted(Instant now);

    /** Resets PROCESSING rows started before {@code startedBefore} (a worker thread that never finished). */
    int resetStale(Instant startedBefore, Instant now);

    /** Publishes items only if {@code claim} is still the latest requested version. */
    boolean publish(GenerationClaim claim, String fingerprint, List<RecommendationItem> items, Instant now);

    /** Records a failure only if {@code claim} is still the latest requested version. Keeps previous items. */
    boolean markFailed(GenerationClaim claim, String userSafeMessage, Instant now);

    /** Marks an empty result only if {@code claim} is still the latest requested version. */
    boolean markEmpty(GenerationClaim claim, String fingerprint, Instant now);

    void deleteByUserId(long userId);
}
