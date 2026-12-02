package com.ofdun.jobfinder.services.accounts;

import java.sql.*;

record AccountRow(
        long id,
        String name,
        String email,
        String passwordHash,
        String address,
        String phoneNumber,
        String description,
        String websiteLink,
        long locationId) {
    static AccountRow read(ResultSet row, AccountProfile.Kind kind) throws SQLException {
        boolean applicant = kind == AccountProfile.Kind.APPLICANT;
        return new AccountRow(
                row.getLong("id"),
                row.getString("name"),
                row.getString("email"),
                row.getString("password_hash"),
                row.getString("address"),
                applicant ? row.getString("phone_number") : null,
                applicant ? null : row.getString("description"),
                applicant ? null : row.getString("website_link"),
                row.getLong("location_id"));
    }

    AccountProfile toDomain(AccountProfile.Kind kind) {
        return new AccountProfile(
                id,
                kind,
                name,
                email,
                passwordHash,
                address,
                phoneNumber,
                description,
                websiteLink,
                locationId);
    }
}
