package com.ofdun.jobfinder.services.accounts;

import com.ofdun.jobfinder.services.runtime.*;

public final class AccountsApplication {
    public static void main(String[] args) throws Exception {
        var database = new Database();
        Runtime.getRuntime().addShutdownHook(new Thread(database::close));
        ServiceHost.run(
                "accounts",
                new AccountsEndpoint(new JdbcAccountRepository(database)),
                database::ready);
    }
}
