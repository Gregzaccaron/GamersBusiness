package br.com.gregfabio.gamersbusiness.infrastructure.ai;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.com.gregfabio.gamersbusiness.application.service.RecommendationProcessor;
import br.com.gregfabio.gamersbusiness.application.service.RecommendationService;
import br.com.gregfabio.gamersbusiness.application.service.RecommendationSettings;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.GenerationClaim;
import jakarta.annotation.PreDestroy;

/**
 * Background queue consumer. Tasks live in PostgreSQL (recomendacao_estado), so they survive restarts;
 * this class only polls them and runs at most {@code maxConcurrency} provider calls at a time.
 * When the AI is disabled or has no key, it never touches the provider.
 */
@Component
public class RecommendationWorker {
    private static final Logger log = LoggerFactory.getLogger(RecommendationWorker.class);

    private final RecommendationService service;
    private final RecommendationProcessor processor;
    private final RecommendationSettings settings;
    private final int maxConcurrency;
    private final Duration staleAfter;
    private final ExecutorService executor;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicBoolean ready = new AtomicBoolean(false);

    public RecommendationWorker(
            RecommendationService service,
            RecommendationProcessor processor,
            RecommendationSettings settings,
            OpenAiSettings openAi,
            @Value("${app.ai.worker.max-concurrency:2}") int maxConcurrency) {
        if (maxConcurrency < 1) {
            throw new IllegalStateException("app.ai.worker.max-concurrency must be at least 1");
        }
        this.service = service;
        this.processor = processor;
        this.settings = settings;
        this.maxConcurrency = maxConcurrency;
        // Anything still PROCESSING well after the provider timeout belongs to a thread that died.
        this.staleAfter = openAi.timeout().multipliedBy(3).plusMinutes(2);
        AtomicInteger threads = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(maxConcurrency, runnable -> {
            Thread thread = new Thread(runnable, "ai-recommendation-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!settings.enabled()) {
            log.info("AI recommendations are disabled (AI_RECOMMENDATIONS_ENABLED=false)");
            return;
        }
        if (!settings.providerConfigured()) {
            log.warn("AI recommendations are enabled but OPENAI_API_KEY is empty; the feature reports 'unavailable'");
            return;
        }
        try {
            int scheduled = service.reconcileExistingLibraries();
            log.info("AI recommendations enabled; {} existing libraries scheduled for generation", scheduled);
        } catch (RuntimeException exception) {
            // The platform keeps working; reads also schedule missing generations once per library version.
            log.error("Could not reconcile existing libraries for AI recommendations", exception);
        }
        ready.set(true);
    }

    @Scheduled(fixedDelayString = "${app.ai.worker.poll-interval-ms:3000}",
            initialDelayString = "${app.ai.worker.poll-interval-ms:3000}")
    public void poll() {
        if (!ready.get() || !settings.active()) {
            return;
        }
        try {
            service.recoverStale(staleAfter);
            int free = maxConcurrency - inFlight.get();
            if (free <= 0) {
                return;
            }
            List<GenerationClaim> claims = service.claim(free);
            for (GenerationClaim claim : claims) {
                inFlight.incrementAndGet();
                try {
                    executor.execute(() -> {
                        try {
                            processor.process(claim);
                        } finally {
                            inFlight.decrementAndGet();
                        }
                    });
                } catch (RejectedExecutionException exception) {
                    inFlight.decrementAndGet();
                    // Left in PROCESSING: the stale recovery will re-queue it.
                    log.warn("Recommendation task for user {} was rejected by the executor", claim.userId());
                }
            }
        } catch (RuntimeException exception) {
            log.warn("AI recommendation polling failed: {}", exception.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        ready.set(false);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                // Interrupted work stays PROCESSING and is re-queued on the next startup.
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
