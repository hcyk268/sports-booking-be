package dev.booking.sports.court.recommendation;

import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

class RecommendationServiceTest {

    @Test
    void fallsBackWhenPersonalizedRankingTimesOut() {
        var customer = UUID.randomUUID();
        var context = new RecommendationContext(null, null, null, null, null, null);
        var settings = new RecommendationSettings(true, true,
                RecommendationSettings.Strategy.PERSONALIZED, RecommendationSettings.ModelVersion.V1);
        var preferences = mock(RecommendationPreferences.class);
        var ranker = mock(RecommendationRanker.class);
        var results = mock(RecommendationResults.class);
        var popular = List.of(new RecommendationRanker.Candidate(UUID.randomUUID(), false, null, 0));
        when(preferences.settings()).thenReturn(settings);
        when(ranker.personalized(customer, context, settings)).thenThrow(new QueryTimeoutException("test"));
        when(ranker.fallback(context, false)).thenReturn(popular);

        new RecommendationService(preferences, ranker, results).recommend(customer, context);

        verify(results).build(popular, context);
    }
}
