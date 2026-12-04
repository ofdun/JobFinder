package com.ofdun.jobfinder.services.accounts;

import com.ofdun.jobfinder.contracts.*;

final class AccountMapper {
    static AccountProfile.Kind kind(AccountRole role) {
        return switch (role) {
            case APPLICANT -> AccountProfile.Kind.APPLICANT;
            case EMPLOYER -> AccountProfile.Kind.EMPLOYER;
            default -> throw new IllegalArgumentException("Account role required");
        };
    }

    static AccountProfile fromProto(Account a) {
        return new AccountProfile(
                a.getId(),
                kind(a.getRole()),
                a.getName(),
                a.getEmail(),
                a.getPasswordHash(),
                a.hasAddress() ? a.getAddress() : null,
                a.hasPhoneNumber() ? a.getPhoneNumber() : null,
                a.hasDescription() ? a.getDescription() : null,
                a.hasWebsiteLink() ? a.getWebsiteLink() : null,
                a.getLocationId());
    }

    static Account toProto(AccountProfile a) {
        var p =
                Account.newBuilder()
                        .setId(a.id())
                        .setRole(AccountRole.valueOf(a.kind().name()))
                        .setName(a.name())
                        .setEmail(a.email())
                        .setPasswordHash(a.passwordHash())
                        .setLocationId(a.locationId());
        if (a.address() != null) p.setAddress(a.address());
        if (a.phoneNumber() != null) p.setPhoneNumber(a.phoneNumber());
        if (a.description() != null) p.setDescription(a.description());
        if (a.websiteLink() != null) p.setWebsiteLink(a.websiteLink());
        return p.build();
    }
}
