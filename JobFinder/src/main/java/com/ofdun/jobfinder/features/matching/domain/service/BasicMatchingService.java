package com.ofdun.jobfinder.features.matching.domain.service;

import com.ofdun.jobfinder.features.clients.ai.AiClient;
import com.ofdun.jobfinder.features.matching.domain.model.MatchResultModel;
import com.ofdun.jobfinder.features.resume.domain.repository.VectorResumeRepository;
import com.ofdun.jobfinder.features.vacancy.domain.repository.VacancyRepository;
import io.micrometer.observation.annotation.Observed;
import java.util.Collections;
import java.util.List;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BasicMatchingService implements MatchingService {
    private final VacancyRepository vacancyRepository;
    private final VectorResumeRepository vectorResumeRepository;
    private final AiClient aiClient;
    private final com.ofdun.jobfinder.features.payments.AiSubscriptionService subscriptions;

    @Override
    @Observed(
            name = "jobfinder.matching.service.findSuitableCandidates",
            contextualName = "Подбор кандидатов на вакансию",
            lowCardinalityKeyValues = {"feature", "matching", "layer", "service"})
    public List<MatchResultModel> findSuitableCandidates(
            @NonNull Long vacancyId, @NonNull Integer maxAmount) {
        if (maxAmount <= 0) {
            return Collections.emptyList();
        }

        var vacancyEmbedding = getVacancyEmbedding(vacancyId);
        return vectorResumeRepository.getMostSimilarResumes(vacancyEmbedding, maxAmount);
    }

    private List<Float> getVacancyEmbedding(@NonNull Long vacancyId) {
        var vacancy =
                vacancyRepository
                        .getVacancyById(vacancyId)
                        .orElseThrow(
                                () ->
                                        new com.ofdun.jobfinder.features.api.ApiFailure(
                                                "NOT_FOUND", 404, "Вакансия не найдена"));
        subscriptions.requireActive(vacancy.getEmployerId());
        return aiClient.getEmbedding(vacancy.toString());
    }
}
