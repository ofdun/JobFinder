package com.ofdun.jobfinder.services.accounts;

record AccountProfile(
        long id,
        Kind kind,
        String name,
        String email,
        String passwordHash,
        String address,
        String phoneNumber,
        String description,
        String websiteLink,
        long locationId) {
    enum Kind {
        APPLICANT,
        EMPLOYER
    }

    void validate() {
        if (name == null
                || name.isBlank()
                || name.length() < 2
                || name.length() > 100
                || email == null
                || !email.contains("@")
                || locationId <= 0
                || passwordHash == null
                || !passwordHash.matches("^\\$2[aby]\\$.{56}$"))
            throw new IllegalArgumentException("Invalid account fields");
    }
}
