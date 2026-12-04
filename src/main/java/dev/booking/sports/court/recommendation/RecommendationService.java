package dev.booking.sports.court.recommendation;

import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import dev.booking.sports.court.recommendation.RecommendationResults.Item;
import dev.booking.sports.court.recommendation.RecommendationSettings.Strategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendationService {

    private final RecommendationPreferences preferences;
    private final RecommendationRanker ranker;
    private final RecommendationResults results;

    public List<Item> recommend(UUID customer, RecommendationContext context) {
        context.validate();
        var settings = preferences.settings();
        if (customer == null || settings.strategy() != Strategy.PERSONALIZED
                || (!settings.useBookings() && !settings.useViews())) {
            return results.build(ranker.fallback(context, settings.strategy() == Strategy.RATING), context);
        }

        List<RecommendationRanker.Candidate> candidates;
        try {
            candidates = ranker.personalized(customer, context, settings);
        } catch (DataAccessException error) {
            log.warn("Court recommendation model failed; using popularity ({}).",
                    error.getClass().getSimpleName());
            candidates = ranker.fallback(context, false);
        }
        return results.build(candidates, context);
    }
}
