package br.com.gregfabio.gamersbusiness.presentation.controller;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.gregfabio.gamersbusiness.application.service.RecommendationService;
import br.com.gregfabio.gamersbusiness.presentation.dto.response.RecommendationResponse;

/** Private AI recommendations of the authenticated user; the user ID always comes from the JWT. */
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/me/recommendations")
public class RecommendationController {
    private final RecommendationService recommendations;

    public RecommendationController(RecommendationService recommendations) {
        this.recommendations = recommendations;
    }

    /** Reads persisted results. Never calls the AI provider directly. */
    @GetMapping
    public RecommendationResponse get(Authentication authentication) {
        return RecommendationResponse.from(recommendations.read(userId(authentication)));
    }

    /** Re-queues a failed generation on explicit user request (409 when the state is not failed). */
    @PostMapping("/retry")
    public RecommendationResponse retry(Authentication authentication) {
        return RecommendationResponse.from(recommendations.retry(userId(authentication)));
    }

    private static long userId(Authentication authentication) {
        return Long.parseLong(authentication.getName());
    }
}
