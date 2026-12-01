package br.com.gregfabio.gamersbusiness.application.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.gregfabio.gamersbusiness.application.port.CatalogRepositoryPort;
import br.com.gregfabio.gamersbusiness.application.port.LibraryRepositoryPort;
import br.com.gregfabio.gamersbusiness.application.port.RecommendationRepositoryPort;
import br.com.gregfabio.gamersbusiness.application.port.ReviewRepositoryPort;
import br.com.gregfabio.gamersbusiness.domain.error.DomainException;
import br.com.gregfabio.gamersbusiness.domain.model.Category;
import br.com.gregfabio.gamersbusiness.domain.model.Developer;
import br.com.gregfabio.gamersbusiness.domain.model.Game;
import br.com.gregfabio.gamersbusiness.domain.model.LibraryEntry;
import br.com.gregfabio.gamersbusiness.domain.model.Review;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.GenerationClaim;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationContext;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationState;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationStatus;

/**
 * Local side of AI recommendations: scheduling, context building, validation, publication and reads.
 * Nothing in this class calls the AI provider; see {@link RecommendationProcessor}.
 */
@Service
public class RecommendationService {
    public static final int MAX_ITEMS = 5;
    public static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_DESCRIPTION_LENGTH = 240;

    private final RecommendationRepositoryPort recommendations;
    private final LibraryRepositoryPort library;
    private final CatalogRepositoryPort catalog;
    private final ReviewRepositoryPort reviews;
    private final RecommendationSettings settings;
    private final Clock clock;

    public RecommendationService(
            RecommendationRepositoryPort recommendations,
            LibraryRepositoryPort library,
            CatalogRepositoryPort catalog,
            ReviewRepositoryPort reviews,
            RecommendationSettings settings,
            Clock clock) {
        this.recommendations = recommendations;
        this.library = library;
        this.catalog = catalog;
        this.reviews = reviews;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Joins the acquisition/removal transaction and only records the desired generation. The provider is
     * called later by the worker, after commit; a rolled-back acquisition therefore never causes a call.
     */
    @Transactional
    public void libraryChanged(long userId) {
        if (!settings.active()) {
            return;
        }
        List<LibraryEntry> entries = library.findAllByUserId(userId);
        String fingerprint = fingerprint(entries);
        if (entries.isEmpty()) {
            recommendations.markEmpty(userId, fingerprint, clock.instant());
        } else {
            recommendations.requestGeneration(userId, fingerprint, clock.instant());
        }
    }

    @Transactional
    public RecommendationView read(long userId) {
        if (!settings.enabled()) {
            return RecommendationView.of(RecommendationView.Status.DISABLED,
                    "As recomendações por IA estão desativadas neste servidor.");
        }
        if (!settings.providerConfigured()) {
            return RecommendationView.of(RecommendationView.Status.UNAVAILABLE,
                    "As recomendações por IA estão indisponíveis: a chave da OpenAI não foi configurada.");
        }
        List<LibraryEntry> entries = library.findAllByUserId(userId);
        if (entries.isEmpty()) {
            return RecommendationView.of(RecommendationView.Status.EMPTY,
                    "Adicione jogos à sua biblioteca para receber recomendações personalizadas.");
        }

        Instant now = clock.instant();
        String fingerprint = fingerprint(entries);
        Set<Long> owned = entries.stream().map(LibraryEntry::gameId).collect(Collectors.toSet());
        Map<Long, Game> games = catalog.findAllGames().stream()
                .collect(Collectors.toMap(Game::id, Function.identity()));
        boolean hasCandidates = games.keySet().stream().anyMatch(id -> !owned.contains(id));

        // Self-healing, at most once per library version: covers libraries changed while the AI was
        // disabled. Repeated reads of the same library never schedule a new paid call.
        Optional<RecommendationState> state = recommendations.findState(userId);
        if (state.isEmpty() || !fingerprint.equals(state.get().requestedFingerprint())) {
            recommendations.requestGeneration(userId, fingerprint, now);
            state = recommendations.findState(userId);
        } else if (state.get().status() == RecommendationStatus.EMPTY && hasCandidates) {
            // New catalogue games appeared after "you own everything".
            recommendations.requeue(userId, now);
            state = recommendations.findState(userId);
        }
        RecommendationState current = state.orElseThrow();

        List<RecommendationView.Item> items = recommendations.findItems(userId).stream()
                .filter(item -> games.containsKey(item.gameId()) && !owned.contains(item.gameId()))
                .map(item -> new RecommendationView.Item(games.get(item.gameId()), item.reason()))
                .toList();

        return switch (current.status()) {
            case PENDING, PROCESSING -> new RecommendationView(RecommendationView.Status.PENDING,
                    current.generatedAt(), !items.isEmpty(), "A IA está analisando sua biblioteca…", items);
            case READY -> new RecommendationView(RecommendationView.Status.READY, current.generatedAt(),
                    !fingerprint.equals(current.generatedFingerprint()), null, items);
            case FAILED -> new RecommendationView(RecommendationView.Status.FAILED, current.generatedAt(),
                    !items.isEmpty(), current.error(), items);
            case EMPTY -> RecommendationView.of(RecommendationView.Status.EMPTY,
                    "Você já possui todos os jogos do catálogo. Não há nada novo para recomendar agora.");
        };
    }

    /** Explicit user action after a failure. Never triggered automatically, to avoid paid retry loops. */
    @Transactional
    public RecommendationView retry(long userId) {
        if (!settings.active()) {
            throw DomainException.conflict("As recomendações por IA não estão habilitadas neste servidor.");
        }
        RecommendationState state = recommendations.findState(userId)
                .orElseThrow(() -> DomainException.conflict("Ainda não há recomendações para gerar novamente."));
        if (state.status() != RecommendationStatus.FAILED) {
            throw DomainException.conflict("Só é possível tentar novamente depois de uma falha na geração.");
        }
        recommendations.requeue(userId, clock.instant());
        return read(userId);
    }

    /** Startup reconciliation for libraries that existed before the integration was enabled. Idempotent. */
    @Transactional
    public int reconcileExistingLibraries() {
        if (!settings.active()) {
            return 0;
        }
        Instant now = clock.instant();
        recommendations.resetInterrupted(now);
        int scheduled = 0;
        for (Long userId : library.findUserIdsWithEntries()) {
            if (recommendations.requestGeneration(userId, fingerprint(library.findAllByUserId(userId)), now)) {
                scheduled++;
            }
        }
        return scheduled;
    }

    @Transactional
    public List<GenerationClaim> claim(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return recommendations.claimPending(limit, clock.instant());
    }

    /**
     * Builds the provider context in a short transaction. Returns empty (and records an EMPTY state)
     * when there is nothing to recommend, so no paid call is made.
     */
    @Transactional
    public Optional<PreparedGeneration> prepare(GenerationClaim claim) {
        Instant now = clock.instant();
        List<LibraryEntry> entries = library.findAllByUserId(claim.userId());
        String fingerprint = fingerprint(entries);
        if (entries.isEmpty()) {
            recommendations.markEmpty(claim, fingerprint, now);
            return Optional.empty();
        }
        Set<Long> owned = entries.stream().map(LibraryEntry::gameId).collect(Collectors.toSet());
        List<Game> allGames = catalog.findAllGames();
        List<Game> candidates = allGames.stream().filter(game -> !owned.contains(game.id())).toList();
        if (candidates.isEmpty()) {
            recommendations.markEmpty(claim, fingerprint, now);
            return Optional.empty();
        }

        Map<Long, Game> gamesById = allGames.stream().collect(Collectors.toMap(Game::id, Function.identity()));
        Map<Long, String> categoryNames = catalog.findAllCategories().stream()
                .collect(Collectors.toMap(Category::id, Category::name));
        Map<Long, String> developerNames = catalog.findAllDevelopers().stream()
                .collect(Collectors.toMap(Developer::id, Developer::name));
        // Only the numeric rating is used; free-text review comments are never sent to the provider.
        Map<Long, Integer> ratings = reviews.findAllByUserId(claim.userId()).stream()
                .collect(Collectors.toMap(Review::gameId, Review::rating, (first, second) -> first));

        List<RecommendationContext.OwnedGame> libraryContext = entries.stream()
                .filter(entry -> gamesById.containsKey(entry.gameId()))
                .sorted(Comparator.comparingInt(LibraryEntry::hoursPlayed).reversed())
                .map(entry -> {
                    Game game = gamesById.get(entry.gameId());
                    return new RecommendationContext.OwnedGame(
                            game.title(),
                            names(game.categoryIds(), categoryNames),
                            developerNames.getOrDefault(game.developerId(), "Desconhecida"),
                            entry.hoursPlayed(),
                            ratings.get(game.id()));
                })
                .toList();
        List<RecommendationContext.Candidate> candidateContext = candidates.stream()
                .map(game -> new RecommendationContext.Candidate(
                        game.id(),
                        game.title(),
                        names(game.categoryIds(), categoryNames),
                        developerNames.getOrDefault(game.developerId(), "Desconhecida"),
                        game.releaseDate() == null ? null : game.releaseDate().getYear(),
                        truncate(game.description(), MAX_DESCRIPTION_LENGTH)))
                .toList();

        int maxItems = Math.min(MAX_ITEMS, candidates.size());
        Set<Long> candidateIds = candidates.stream().map(Game::id).collect(Collectors.toUnmodifiableSet());
        return Optional.of(new PreparedGeneration(claim, fingerprint,
                new RecommendationContext(libraryContext, candidateContext, maxItems), candidateIds));
    }

    /** Validates the provider answer again and publishes it only if the claim is still current. */
    @Transactional
    public boolean complete(PreparedGeneration prepared, List<RecommendationItem> suggestions) {
        Instant now = clock.instant();
        List<RecommendationItem> valid;
        try {
            valid = validate(suggestions, prepared.candidateIds(), prepared.context().maxItems());
        } catch (InvalidSuggestionsException exception) {
            recommendations.markFailed(prepared.claim(),
                    "A IA retornou uma resposta inválida (" + exception.getMessage() + "). Tente novamente.", now);
            return false;
        }
        return recommendations.publish(prepared.claim(), prepared.fingerprint(), valid, now);
    }

    @Transactional
    public void fail(GenerationClaim claim, String userSafeMessage) {
        recommendations.markFailed(claim, userSafeMessage, clock.instant());
    }

    /** Resets work stuck in PROCESSING for longer than the provider timeout allows (e.g. a killed thread). */
    @Transactional
    public int recoverStale(Duration olderThan) {
        return recommendations.resetStale(clock.instant().minus(olderThan), clock.instant());
    }

    static List<RecommendationItem> validate(List<RecommendationItem> suggestions, Set<Long> candidateIds, int maxItems) {
        if (suggestions == null || suggestions.isEmpty()) {
            throw new InvalidSuggestionsException("nenhuma sugestão");
        }
        if (suggestions.size() > maxItems) {
            throw new InvalidSuggestionsException("mais de " + maxItems + " sugestões");
        }
        Set<Long> seen = new HashSet<>();
        List<RecommendationItem> valid = new ArrayList<>();
        for (RecommendationItem suggestion : suggestions) {
            if (suggestion == null || !candidateIds.contains(suggestion.gameId())) {
                throw new InvalidSuggestionsException("jogo fora da lista de candidatos");
            }
            if (!seen.add(suggestion.gameId())) {
                throw new InvalidSuggestionsException("jogo repetido");
            }
            String reason = suggestion.reason() == null ? "" : suggestion.reason().strip().replaceAll("\\s+", " ");
            if (reason.isEmpty()) {
                throw new InvalidSuggestionsException("justificativa vazia");
            }
            if (reason.length() > MAX_REASON_LENGTH) {
                throw new InvalidSuggestionsException("justificativa longa demais");
            }
            valid.add(new RecommendationItem(suggestion.gameId(), reason));
        }
        return List.copyOf(valid);
    }

    /** Identifies the library contents. Entry IDs make a remove + re-acquire a new version. */
    static String fingerprint(List<LibraryEntry> entries) {
        String canonical = entries.stream()
                .sorted(Comparator.comparing(LibraryEntry::id))
                .map(entry -> entry.id() + ":" + entry.gameId())
                .collect(Collectors.joining(","));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", exception);
        }
    }

    private static List<String> names(List<Long> ids, Map<Long, String> lookup) {
        return ids.stream().map(lookup::get).filter(name -> name != null)
                .collect(Collectors.toCollection(LinkedHashSet::new)).stream().toList();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String compact = value.strip().replaceAll("\\s+", " ");
        return compact.length() <= max ? compact : compact.substring(0, max - 1) + "…";
    }

    public record PreparedGeneration(
            GenerationClaim claim,
            String fingerprint,
            RecommendationContext context,
            Set<Long> candidateIds) {
    }

    static final class InvalidSuggestionsException extends RuntimeException {
        InvalidSuggestionsException(String message) {
            super(message);
        }
    }
}
