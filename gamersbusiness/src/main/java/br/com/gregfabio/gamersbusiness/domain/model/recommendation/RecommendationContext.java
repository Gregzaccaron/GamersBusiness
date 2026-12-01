package br.com.gregfabio.gamersbusiness.domain.model.recommendation;

import java.util.List;

/**
 * Everything the AI provider may see. It deliberately contains no username, email, password, token
 * or free-text review comments: only catalogue data, hours played and 1-5 ratings.
 */
public record RecommendationContext(List<OwnedGame> library, List<Candidate> candidates, int maxItems) {
    public RecommendationContext {
        library = List.copyOf(library);
        candidates = List.copyOf(candidates);
    }

    public record OwnedGame(
            String title,
            List<String> categories,
            String developer,
            int hoursPlayed,
            Integer rating) {
        public OwnedGame {
            categories = List.copyOf(categories);
        }
    }

    public record Candidate(
            long id,
            String title,
            List<String> categories,
            String developer,
            Integer releaseYear,
            String description) {
        public Candidate {
            categories = List.copyOf(categories);
        }
    }
}
