package br.com.gregfabio.gamersbusiness.application.port;

import java.util.List;

import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationContext;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;

/** External AI provider. Implementations must not touch the database and must use a finite timeout. */
public interface RecommendationGenerator {
    /**
     * Returns the raw suggestions of the provider. The caller validates them again.
     *
     * @throws GenerationException with a user-safe Portuguese message when the provider fails
     */
    List<RecommendationItem> generate(RecommendationContext context);

    final class GenerationException extends RuntimeException {
        public GenerationException(String userSafeMessage) {
            super(userSafeMessage);
        }

        public GenerationException(String userSafeMessage, Throwable cause) {
            super(userSafeMessage, cause);
        }
    }
}
