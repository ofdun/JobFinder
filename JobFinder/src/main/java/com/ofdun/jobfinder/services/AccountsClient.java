package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.features.auth.domain.model.TokenPair;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class AccountsClient {
    private final RpcClients clients;

    public AccountsClient(RpcClients clients) {
        this.clients = clients;
    }

    private AccountsGrpc.AccountsBlockingStub stub(io.grpc.Channel channel) {
        return AccountsGrpc.newBlockingStub(channel)
                .withWaitForReady()
                .withDeadlineAfter(3, TimeUnit.SECONDS);
    }

    public Optional<Account> find(AccountLookup lookup) {
        var result = clients.call("ACCOUNTS", false, c -> stub(c).findAccount(lookup));
        return result.hasAccount() ? Optional.of(result.getAccount()) : Optional.empty();
    }

    public Account save(Account account, boolean create) {
        var request =
                AccountWrite.newBuilder()
                        .setAccount(account)
                        .setRequestId(UUID.randomUUID().toString())
                        .build();
        return clients.call(
                "ACCOUNTS",
                true,
                c -> create ? stub(c).createAccount(request) : stub(c).updateAccount(request));
    }

    public boolean delete(AccountRole role, long id) {
        var request =
                AccountDelete.newBuilder()
                        .setRole(role)
                        .setId(id)
                        .setRequestId(UUID.randomUUID().toString())
                        .build();
        return clients.call("ACCOUNTS", true, c -> stub(c).deleteAccount(request)).getDeleted();
    }

    public TokenPair login(AccountRole role, String email, String password) {
        var request =
                LoginCommand.newBuilder()
                        .setRole(role)
                        .setEmail(email)
                        .setPassword(password)
                        .build();
        var result = clients.call("ACCOUNTS", true, c -> stub(c).login(request));
        return new TokenPair(result.getAccessToken(), result.getRefreshToken());
    }

    public TokenPair refresh(AccountRole role, String token) {
        var request = TokenCommand.newBuilder().setRole(role).setRefreshToken(token).build();
        var result = clients.call("ACCOUNTS", true, c -> stub(c).refresh(request));
        return new TokenPair(result.getAccessToken(), result.getRefreshToken());
    }

    public void logout(AccountRole role, String token) {
        var request = TokenCommand.newBuilder().setRole(role).setRefreshToken(token).build();
        clients.call("ACCOUNTS", true, c -> stub(c).logout(request));
    }
}
