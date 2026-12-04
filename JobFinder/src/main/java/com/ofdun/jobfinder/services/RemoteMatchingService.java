package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.features.matching.domain.model.MatchResultModel;
import com.ofdun.jobfinder.features.matching.domain.service.MatchingService;
import com.ofdun.jobfinder.features.vacancy.domain.repository.VacancyRepository;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class RemoteMatchingService implements MatchingService {
    private final RpcClients clients;
    private final VacancyRepository vacancies;

    public RemoteMatchingService(RpcClients clients, VacancyRepository vacancies) {
        this.clients = clients;
        this.vacancies = vacancies;
    }

    public List<MatchResultModel> findSuitableCandidates(Long vacancyId, Integer maxAmount) {
        if (maxAmount <= 0) return List.of();
        var vacancy = vacancies.getVacancyById(vacancyId);
        var request =
                MatchQuery.newBuilder()
                        .setVacancyId(vacancyId)
                        .setVacancyText(vacancy.toString())
                        .setLimit(Math.min(maxAmount, 100))
                        .build();
        return clients
                .call(
                        "MATCHING",
                        false,
                        c ->
                                MatchingGrpc.newBlockingStub(c)
                                        .withWaitForReady()
                                        .withDeadlineAfter(25, TimeUnit.SECONDS)
                                        .findCandidates(request))
                .getItemsList()
                .stream()
                .map(m -> new MatchResultModel(m.getResumeId(), m.getScore()))
                .toList();
    }
}
