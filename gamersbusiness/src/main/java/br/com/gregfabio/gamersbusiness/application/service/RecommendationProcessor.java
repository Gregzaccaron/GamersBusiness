package br.com.gregfabio.gamersbusiness.application.service;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import br.com.gregfabio.gamersbusiness.application.port.RecommendationGenerator;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.GenerationClaim;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;

/**
 * Runs one claimed generation: short DB transaction → provider call with no open transaction →
 * short DB transaction that publishes only if the library did not change meanwhile.
 * Intentionally not @Transactional.
 */
@Service
public class RecommendationProcessor {
    private static final Logger log = LoggerFactory.getLogger(RecommendationProcessor.class);

    private final RecommendationService service;
    private final RecommendationGenerator generator;

    public RecommendationProcessor(RecommendationService service, RecommendationGenerator generator) {
        this.service = service;
        this.generator = generator;
    }

    public void process(GenerationClaim claim) {
        Optional<RecommendationService.PreparedGeneration> prepared;
        try {
            prepared = service.prepare(claim);
        } catch (RuntimeException exception) {
            log.error("Could not prepare recommendation context for user {}", claim.userId(), exception);
            safeFail(claim, "Erro interno ao preparar as recomendações.");
            return;
        }
        if (prepared.isEmpty()) {
            return;
        }

        List<RecommendationItem> suggestions;
        try {
            suggestions = generator.generate(prepared.get().context());
        } catch (RecommendationGenerator.GenerationException exception) {
            log.warn("AI recommendation generation failed for user {}: {}", claim.userId(), exception.getMessage());
            safeFail(claim, exception.getMessage());
            return;
        } catch (RuntimeException exception) {
            log.error("Unexpected AI provider error for user {}", claim.userId(), exception);
            safeFail(claim, "Falha inesperada ao consultar a IA.");
            return;
        }

        try {
            boolean published = service.complete(prepared.get(), suggestions);
            if (published) {
                log.info("Published AI recommendations for user {} (version {})", claim.userId(), claim.version());
            } else {
                log.info("Discarded AI recommendations for user {}: version {} is no longer current or invalid",
                        claim.userId(), claim.version());
            }
        } catch (RuntimeException exception) {
            log.error("Could not store AI recommendations for user {}", claim.userId(), exception);
            safeFail(claim, "Erro interno ao salvar as recomendações.");
        }
    }

    private void safeFail(GenerationClaim claim, String message) {
        try {
            service.fail(claim, message);
        } catch (RuntimeException exception) {
            // The stale-processing recovery will put the task back in the queue.
            log.error("Could not record recommendation failure for user {}", claim.userId(), exception);
        }
    }
}
