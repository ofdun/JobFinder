package com.ofdun.jobfinder.features.matching.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.ofdun.jobfinder.features.clients.ai.AiClient;
import com.ofdun.jobfinder.features.matching.domain.model.MatchResultModel;
import com.ofdun.jobfinder.features.matching.domain.service.BasicMatchingService;
import com.ofdun.jobfinder.features.resume.domain.repository.VectorResumeRepository;
import com.ofdun.jobfinder.features.vacancy.domain.model.VacancyModel;
import com.ofdun.jobfinder.features.vacancy.domain.repository.VacancyRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.junit.jupiter.api.Tag("equivalence")
class BasicMatchingServiceTest {

    @Mock private VacancyRepository vacancyRepository;

    @Mock private VectorResumeRepository vectorResumeRepository;

    @Mock private AiClient aiClient;
    @Mock private com.ofdun.jobfinder.features.payments.AiSubscriptionService subscriptions;

    @InjectMocks private BasicMatchingService matchingService;

    @Test
    @org.junit.jupiter.api.Tag("boundary")
    void findSuitableCandidates_whenMaxAmountIsZeroOrLess_thenEmptyListReturned() {
        Long vacancyId = 1L;
        Integer maxAmount = 0;

        List<MatchResultModel> result =
                matchingService.findSuitableCandidates(vacancyId, maxAmount);

        assertTrue(result.isEmpty());
        verifyNoInteractions(vacancyRepository, vectorResumeRepository, aiClient);
    }

    @Test
    @org.junit.jupiter.api.Tag("boundary")
    void findSuitableCandidates_whenMaxAmountIsNegative_thenEmptyListReturned() {
        Long vacancyId = 1L;
        Integer maxAmount = -1;

        List<MatchResultModel> result =
                matchingService.findSuitableCandidates(vacancyId, maxAmount);

        assertTrue(result.isEmpty());
        verifyNoInteractions(vacancyRepository, vectorResumeRepository, aiClient);
    }

    @Test
    void missingVacancyDoesNotCallAi() {
        when(vacancyRepository.getVacancyById(1L)).thenReturn(Optional.empty());
        var error =
                assertThrows(
                        com.ofdun.jobfinder.features.api.ApiFailure.class,
                        () -> matchingService.findSuitableCandidates(1L, 5));
        assertEquals(404, error.getStatus());
        verifyNoInteractions(aiClient, vectorResumeRepository, subscriptions);
    }

    @Test
    void unpaidEmployerCannotReachAiOrVectorSearch() {
        var vacancy = new VacancyModel();
        vacancy.setEmployerId(42L);
        when(vacancyRepository.getVacancyById(1L)).thenReturn(Optional.of(vacancy));
        doThrow(
                        new com.ofdun.jobfinder.features.api.ApiFailure(
                                "SUBSCRIPTION_REQUIRED", 402, "Subscription required"))
                .when(subscriptions)
                .requireActive(42);
        assertThrows(
                com.ofdun.jobfinder.features.api.ApiFailure.class,
                () -> matchingService.findSuitableCandidates(1L, 5));
        verifyNoInteractions(aiClient, vectorResumeRepository);
    }

    @Test
    void findSuitableCandidates_whenValidRequest_thenReturnMatchResults() {
        Long vacancyId = 1L;
        Integer maxAmount = 5;
        VacancyModel mockVacancy = mock(VacancyModel.class);
        List<Float> mockEmbedding = List.of(0.1f, 0.2f, 0.3f);
        List<MatchResultModel> expectedResults = List.of(mock(MatchResultModel.class));

        when(vacancyRepository.getVacancyById(vacancyId)).thenReturn(Optional.of(mockVacancy));
        when(mockVacancy.getEmployerId()).thenReturn(42L);
        when(mockVacancy.toString()).thenReturn("vacancyString");
        when(aiClient.getEmbedding("vacancyString")).thenReturn(mockEmbedding);
        when(vectorResumeRepository.getMostSimilarResumes(mockEmbedding, maxAmount))
                .thenReturn(expectedResults);

        List<MatchResultModel> actualResults =
                matchingService.findSuitableCandidates(vacancyId, maxAmount);

        assertEquals(expectedResults, actualResults);
        verify(subscriptions).requireActive(42);
        verify(vacancyRepository).getVacancyById(vacancyId);
        verify(aiClient).getEmbedding("vacancyString");
        verify(vectorResumeRepository).getMostSimilarResumes(mockEmbedding, maxAmount);
        verifyNoMoreInteractions(vacancyRepository, aiClient, vectorResumeRepository);
    }
}
