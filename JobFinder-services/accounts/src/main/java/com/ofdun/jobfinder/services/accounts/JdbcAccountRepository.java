package com.ofdun.jobfinder.services.accounts;

import com.ofdun.jobfinder.services.runtime.Database;
import io.grpc.Status;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

final class JdbcAccountRepository implements AccountRepository {
    private final Database database;
    private final ThreadLocal<Connection> transaction = new ThreadLocal<>();

    JdbcAccountRepository(Database database) {
        this.database = database;
    }

    private static String table(AccountProfile.Kind kind) {
        return kind == AccountProfile.Kind.APPLICANT
                ? "jobfinder.applicants"
                : "jobfinder.employers";
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T apply(Connection c) throws Exception;
    }

    private <T> T connection(SqlWork<T> work) throws Exception {
        if (transaction.get() != null) return work.apply(transaction.get());
        try (var c = database.connection()) {
            return work.apply(c);
        }
    }

    public AccountProfile find(AccountProfile.Kind kind, Long id, String email) throws Exception {
        if ((id != null && id <= 0) || (id == null && (email == null || email.isBlank())))
            throw new IllegalArgumentException("Account lookup required");
        return connection(
                c -> {
                    try (var q =
                            c.prepareStatement(
                                    "SELECT * FROM "
                                            + table(kind)
                                            + " WHERE "
                                            + (id != null ? "id" : "email")
                                            + "=?")) {
                        q.setObject(1, id != null ? id : email);
                        try (var rows = q.executeQuery()) {
                            return rows.next() ? AccountRow.read(rows, kind).toDomain(kind) : null;
                        }
                    }
                });
    }

    public AccountProfile save(AccountProfile a, boolean create) throws Exception {
        a.validate();
        return connection(
                c -> {
                    var columns =
                            new ArrayList<>(
                                    List.of(
                                            "name",
                                            "email",
                                            "password_hash",
                                            "location_id",
                                            "address"));
                    var values =
                            new ArrayList<Object>(
                                    List.of(a.name(), a.email(), a.passwordHash(), a.locationId()));
                    values.add(a.address());
                    if (a.kind() == AccountProfile.Kind.APPLICANT) {
                        columns.add("phone_number");
                        values.add(a.phoneNumber());
                    } else {
                        columns.addAll(List.of("description", "website_link"));
                        values.add(a.description());
                        values.add(a.websiteLink());
                    }
                    String sql;
                    if (create)
                        sql =
                                "INSERT INTO "
                                        + table(a.kind())
                                        + " ("
                                        + String.join(",", columns)
                                        + ") VALUES ("
                                        + String.join(",", Collections.nCopies(values.size(), "?"))
                                        + ") RETURNING *";
                    else {
                        if (a.id() <= 0) throw new IllegalArgumentException("Account ID required");
                        sql =
                                "UPDATE "
                                        + table(a.kind())
                                        + " SET "
                                        + String.join(
                                                ",", columns.stream().map(x -> x + "=?").toList())
                                        + " WHERE id=? RETURNING *";
                        values.add(a.id());
                    }
                    try (var q = c.prepareStatement(sql)) {
                        for (int i = 0; i < values.size(); i++) q.setObject(i + 1, values.get(i));
                        try (var row = q.executeQuery()) {
                            if (!row.next())
                                throw Status.NOT_FOUND
                                        .withDescription("Account not found")
                                        .asRuntimeException();
                            return AccountRow.read(row, a.kind()).toDomain(a.kind());
                        }
                    }
                });
    }

    public boolean delete(AccountProfile.Kind kind, long id) throws Exception {
        return connection(
                c -> {
                    try (var q = c.prepareStatement("DELETE FROM " + table(kind) + " WHERE id=?")) {
                        q.setLong(1, id);
                        return q.executeUpdate() > 0;
                    }
                });
    }

    public byte[] idempotent(String operation, String requestId, byte[] request, Mutation action)
            throws Exception {
        if (requestId.isBlank() || requestId.length() > 200)
            throw new IllegalArgumentException("Request ID required (max 200 characters)");
        String key = operation + ":" + requestId;
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(request);
        try (var c = database.connection()) {
            c.setAutoCommit(false);
            transaction.set(c);
            try {
                try (var q =
                        c.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")) {
                    q.setString(1, key);
                    q.execute();
                }
                try (var q =
                        c.prepareStatement(
                                "SELECT request_hash,response FROM accounts.rpc_requests WHERE"
                                        + " request_id=?")) {
                    q.setString(1, key);
                    try (var row = q.executeQuery()) {
                        if (row.next()) {
                            if (!MessageDigest.isEqual(hash, row.getBytes(1)))
                                throw Status.ALREADY_EXISTS
                                        .withDescription(
                                                "Idempotency key reused with different input")
                                        .asRuntimeException();
                            byte[] response = row.getBytes(2);
                            c.commit();
                            return response;
                        }
                    }
                }
                byte[] response = action.apply();
                try (var q =
                        c.prepareStatement(
                                "INSERT INTO"
                                        + " accounts.rpc_requests(request_id,request_hash,response)"
                                        + " VALUES (?,?,?)")) {
                    q.setString(1, key);
                    q.setBytes(2, hash);
                    q.setBytes(3, response);
                    q.executeUpdate();
                }
                c.commit();
                return response;
            } catch (Exception e) {
                c.rollback();
                throw e;
            } finally {
                transaction.remove();
            }
        }
    }
}
