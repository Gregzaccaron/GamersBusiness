package br.com.gregfabio.gamersbusiness.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import br.com.gregfabio.gamersbusiness.domain.model.LibraryEntry;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;

class RecommendationServiceTest {
    private static final Set<Long> CANDIDATES = Set.of(10L, 11L, 12L, 13L, 14L, 15L);

    @Test
    void acceptsDistinctCandidatesAndNormalizesReasons() {
        List<RecommendationItem> valid = RecommendationService.validate(List.of(
                new RecommendationItem(12, "  Porque você   gostou de Hades. "),
                new RecommendationItem(10, "Mesma desenvolvedora.")), CANDIDATES, 5);
        assertEquals(List.of(
                new RecommendationItem(12, "Porque você gostou de Hades."),
                new RecommendationItem(10, "Mesma desenvolvedora.")), valid);
    }

    @Test
    void rejectsIdsOutsideTheCandidateList() {
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(new RecommendationItem(99, "Inventado")), CANDIDATES, 5));
    }

    @Test
    void rejectsDuplicatesEmptyReasonsAndTooManyItems() {
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(new RecommendationItem(10, "A"), new RecommendationItem(10, "B")), CANDIDATES, 5));
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(new RecommendationItem(10, "   ")), CANDIDATES, 5));
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(), CANDIDATES, 5));
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(new RecommendationItem(10, "a"), new RecommendationItem(11, "b"),
                        new RecommendationItem(12, "c")), CANDIDATES, 2));
        assertThrows(RecommendationService.InvalidSuggestionsException.class, () -> RecommendationService.validate(
                List.of(new RecommendationItem(10, "x".repeat(RecommendationService.MAX_REASON_LENGTH + 1))),
                CANDIDATES, 5));
    }

    @Test
    void fingerprintIgnoresOrderAndHoursButTracksAcquisitions() {
        LibraryEntry first = entry(1, 10, 5);
        LibraryEntry second = entry(2, 11, 0);
        String fingerprint = RecommendationService.fingerprint(List.of(first, second));

        assertEquals(fingerprint, RecommendationService.fingerprint(List.of(second, first)));
        assertEquals(fingerprint, RecommendationService.fingerprint(List.of(entry(1, 10, 99), second)));
        assertNotEquals(fingerprint, RecommendationService.fingerprint(List.of(first)));
        // Removing and acquiring the same game again creates a new entry, hence a new version.
        assertNotEquals(fingerprint, RecommendationService.fingerprint(List.of(first, entry(3, 11, 0))));
        assertEquals(64, fingerprint.length());
    }

    private static LibraryEntry entry(long id, long gameId, int hours) {
        return new LibraryEntry(id, 1L, gameId, Instant.parse("2026-01-01T00:00:00Z"), BigDecimal.TEN, hours);
    }
}
