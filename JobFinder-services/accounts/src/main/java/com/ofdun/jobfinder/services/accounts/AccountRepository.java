package com.ofdun.jobfinder.services.accounts;

interface AccountRepository {
    @FunctionalInterface
    interface Mutation {
        byte[] apply() throws Exception;
    }

    AccountProfile find(AccountProfile.Kind kind, Long id, String email) throws Exception;

    AccountProfile save(AccountProfile profile, boolean create) throws Exception;

    boolean delete(AccountProfile.Kind kind, long id) throws Exception;

    byte[] idempotent(String operation, String key, byte[] request, Mutation action)
            throws Exception;
}
