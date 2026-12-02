package com.ofdun.jobfinder.services.accounts;

import static org.junit.jupiter.api.Assertions.*;

import com.ofdun.jobfinder.contracts.*;
import org.junit.jupiter.api.Test;

class AccountMapperTest {
    @Test
    void optionalFieldsPreserveNullAndExplicitEmpty() {
        var input =
                Account.newBuilder()
                        .setId(7)
                        .setRole(AccountRole.APPLICANT)
                        .setName("Alice")
                        .setEmail("alice@example.test")
                        .setPasswordHash("$2a$10$" + "a".repeat(53))
                        .setLocationId(1)
                        .setAddress("")
                        .build();
        var profile = AccountMapper.fromProto(input);
        profile.validate();
        assertEquals("", profile.address());
        assertNull(profile.phoneNumber());
        assertEquals(input, AccountMapper.toProto(profile));
    }

    @Test
    void unspecifiedRoleIsRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> AccountMapper.fromProto(Account.getDefaultInstance()));
    }

    @Test
    void plainTextPasswordCannotEnterPersistence() {
        var input =
                Account.newBuilder()
                        .setRole(AccountRole.EMPLOYER)
                        .setName("Company")
                        .setEmail("company@example.test")
                        .setPasswordHash("plaintext")
                        .setLocationId(1)
                        .build();
        assertThrows(
                IllegalArgumentException.class, () -> AccountMapper.fromProto(input).validate());
    }
}
