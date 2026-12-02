package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.features.applicant.domain.model.ApplicantModel;
import com.ofdun.jobfinder.features.applicant.domain.repository.ApplicantRepository;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Component
@Primary
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class RemoteApplicantRepository implements ApplicantRepository {
    private final AccountsClient client;

    public RemoteApplicantRepository(AccountsClient client) {
        this.client = client;
    }

    private ApplicantModel model(Account a) {
        return new ApplicantModel(
                a.getId(),
                a.getName(),
                a.getEmail(),
                a.getPasswordHash(),
                a.hasAddress() ? a.getAddress() : null,
                a.hasPhoneNumber() ? a.getPhoneNumber() : null,
                a.getLocationId());
    }

    private Account account(ApplicantModel a) {
        var result =
                Account.newBuilder()
                        .setRole(AccountRole.APPLICANT)
                        .setName(a.getName())
                        .setEmail(a.getEmail())
                        .setPasswordHash(a.getPasswordHash())
                        .setLocationId(a.getLocationId());
        if (a.getId() != null) result.setId(a.getId());
        if (a.getAddress() != null) result.setAddress(a.getAddress());
        if (a.getPhoneNumber() != null) result.setPhoneNumber(a.getPhoneNumber());
        return result.build();
    }

    public Long createApplicant(ApplicantModel a) {
        return client.save(account(a), true).getId();
    }

    public Optional<ApplicantModel> getApplicantById(Long id) {
        return client.find(
                        AccountLookup.newBuilder().setRole(AccountRole.APPLICANT).setId(id).build())
                .map(this::model);
    }

    public Optional<ApplicantModel> getApplicantByEmail(String email) {
        return client.find(
                        AccountLookup.newBuilder()
                                .setRole(AccountRole.APPLICANT)
                                .setEmail(email)
                                .build())
                .map(this::model);
    }

    public ApplicantModel updateApplicant(ApplicantModel a) {
        return model(client.save(account(a), false));
    }

    public Boolean deleteApplicant(Long id) {
        return client.delete(AccountRole.APPLICANT, id);
    }
}
