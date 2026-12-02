package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.features.employer.domain.model.EmployerModel;
import com.ofdun.jobfinder.features.employer.domain.repository.EmployerRepository;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Component
@Primary
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class RemoteEmployerRepository implements EmployerRepository {
    private final AccountsClient client;

    public RemoteEmployerRepository(AccountsClient client) {
        this.client = client;
    }

    private EmployerModel model(Account a) {
        return new EmployerModel(
                a.getId(),
                a.getName(),
                a.getPasswordHash(),
                a.hasDescription() ? a.getDescription() : null,
                a.hasAddress() ? a.getAddress() : null,
                a.hasWebsiteLink() ? a.getWebsiteLink() : null,
                a.getEmail(),
                a.getLocationId());
    }

    private Account account(EmployerModel a) {
        var result =
                Account.newBuilder()
                        .setRole(AccountRole.EMPLOYER)
                        .setName(a.getName())
                        .setEmail(a.getEmail())
                        .setPasswordHash(a.getPasswordHash())
                        .setLocationId(a.getLocationId());
        if (a.getId() != null) result.setId(a.getId());
        if (a.getAddress() != null) result.setAddress(a.getAddress());
        if (a.getDescription() != null) result.setDescription(a.getDescription());
        if (a.getWebsiteLink() != null) result.setWebsiteLink(a.getWebsiteLink());
        return result.build();
    }

    public Long createEmployer(EmployerModel a) {
        return client.save(account(a), true).getId();
    }

    public Optional<EmployerModel> getEmployerById(Long id) {
        return client.find(
                        AccountLookup.newBuilder().setRole(AccountRole.EMPLOYER).setId(id).build())
                .map(this::model);
    }

    public Optional<EmployerModel> getEmployerByEmail(String email) {
        return client.find(
                        AccountLookup.newBuilder()
                                .setRole(AccountRole.EMPLOYER)
                                .setEmail(email)
                                .build())
                .map(this::model);
    }

    public EmployerModel updateEmployer(EmployerModel a) {
        return model(client.save(account(a), false));
    }

    public Boolean deleteEmployer(Long id) {
        return client.delete(AccountRole.EMPLOYER, id);
    }
}
