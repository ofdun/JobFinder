package com.ofdun.jobfinder.services.accounts;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.services.runtime.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.SecretKey;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import redis.clients.jedis.JedisPooled;

public final class AccountsEndpoint extends AccountsGrpc.AccountsImplBase {
    private final AccountRepository repository;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final JedisPooled redis = new JedisPooled(Environment.get("REDIS_HOST", "redis"), 6379);
    private final SecretKey signingKey =
            Keys.hmacShaKeyFor(
                    Environment.secret("JWT_SECRET", "").getBytes(StandardCharsets.UTF_8));

    AccountsEndpoint(AccountRepository repository) {
        this.repository = repository;
    }

    private Account find(AccountLookup request) throws Exception {
        var profile =
                repository.find(
                        AccountMapper.kind(request.getRole()),
                        request.hasId() ? request.getId() : null,
                        request.hasEmail() ? request.getEmail() : null);
        return profile == null ? null : AccountMapper.toProto(profile);
    }

    @Override
    public void findAccount(AccountLookup request, StreamObserver<AccountResult> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    var account = find(request);
                    var result = AccountResult.newBuilder();
                    if (account != null) result.setAccount(account);
                    return result.build();
                });
    }

    @Override
    public void createAccount(AccountWrite request, StreamObserver<Account> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    return Account.parseFrom(
                            repository.idempotent(
                                    "create",
                                    request.getRequestId(),
                                    request.toByteArray(),
                                    () ->
                                            AccountMapper.toProto(
                                                            repository.save(
                                                                    AccountMapper.fromProto(
                                                                            request.getAccount()),
                                                                    true))
                                                    .toByteArray()));
                });
    }

    @Override
    public void updateAccount(AccountWrite request, StreamObserver<Account> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    return Account.parseFrom(
                            repository.idempotent(
                                    "update",
                                    request.getRequestId(),
                                    request.toByteArray(),
                                    () ->
                                            AccountMapper.toProto(
                                                            repository.save(
                                                                    AccountMapper.fromProto(
                                                                            request.getAccount()),
                                                                    false))
                                                    .toByteArray()));
                });
    }

    @Override
    public void deleteAccount(AccountDelete request, StreamObserver<DeleteResult> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    return DeleteResult.parseFrom(
                            repository.idempotent(
                                    "delete",
                                    request.getRequestId(),
                                    request.toByteArray(),
                                    () ->
                                            DeleteResult.newBuilder()
                                                    .setDeleted(
                                                            repository.delete(
                                                                    AccountMapper.kind(
                                                                            request.getRole()),
                                                                    request.getId()))
                                                    .build()
                                                    .toByteArray()));
                });
    }

    private String token(AccountRole role, long id, String purpose, long lifetime) {
        return Jwts.builder()
                .subject(Long.toString(id))
                .claim("role", role.name())
                .claim("token_use", purpose)
                .id(UUID.randomUUID().toString())
                .issuedAt(new java.util.Date())
                .expiration(new java.util.Date(System.currentTimeMillis() + lifetime))
                .signWith(signingKey)
                .compact();
    }

    private Tokens issue(AccountRole role, long id) {
        var result =
                Tokens.newBuilder()
                        .setAccessToken(token(role, id, "access", 3600000))
                        .setRefreshToken(token(role, id, "refresh", 604800000))
                        .build();
        redis.psetex(result.getRefreshToken(), 604800000, Long.toString(id));
        return result;
    }

    @Override
    public void login(LoginCommand request, StreamObserver<Tokens> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    {
                        var account =
                                find(
                                        AccountLookup.newBuilder()
                                                .setRole(request.getRole())
                                                .setEmail(request.getEmail())
                                                .build());
                        if (account == null
                                || !passwords.matches(
                                        request.getPassword(), account.getPasswordHash()))
                            throw Status.UNAUTHENTICATED
                                    .withDescription("Invalid credentials")
                                    .asRuntimeException();
                        return issue(request.getRole(), account.getId());
                    }
                });
    }

    private Claims refreshClaims(TokenCommand request) {
        try {
            var claims =
                    Jwts.parser()
                            .verifyWith(signingKey)
                            .build()
                            .parseSignedClaims(request.getRefreshToken())
                            .getPayload();
            if (!request.getRole().name().equals(claims.get("role", String.class))
                    || (claims.get("token_use") != null
                            && !"refresh".equals(claims.get("token_use", String.class))))
                throw new IllegalArgumentException();
            return claims;
        } catch (Exception e) {
            throw Status.UNAUTHENTICATED
                    .withDescription("Invalid refresh token")
                    .asRuntimeException();
        }
    }

    private String consumeRefresh(String token) throws Exception {
        String id = redis.getDel(token);
        if (id != null) return id;
        var bytes = new java.io.ByteArrayOutputStream();
        try (var output = new java.io.ObjectOutputStream(bytes)) {
            output.writeObject(token);
        }
        byte[] legacy = redis.getDel(bytes.toByteArray());
        if (legacy == null) return null;
        try (var input = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(legacy))) {
            input.setObjectInputFilter(
                    info ->
                            info.serialClass() == null || info.serialClass() == String.class
                                    ? java.io.ObjectInputFilter.Status.ALLOWED
                                    : java.io.ObjectInputFilter.Status.REJECTED);
            return (String) input.readObject();
        }
    }

    @Override
    public void refresh(TokenCommand request, StreamObserver<Tokens> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    var claims = refreshClaims(request);
                    String id = consumeRefresh(request.getRefreshToken());
                    if (id == null || !id.equals(claims.getSubject()))
                        throw Status.UNAUTHENTICATED
                                .withDescription("Session expired")
                                .asRuntimeException();
                    {
                        if (find(
                                        AccountLookup.newBuilder()
                                                .setRole(request.getRole())
                                                .setId(Long.parseLong(id))
                                                .build())
                                == null) throw Status.UNAUTHENTICATED.asRuntimeException();
                    }
                    return issue(request.getRole(), Long.parseLong(id));
                });
    }

    @Override
    public void logout(TokenCommand request, StreamObserver<DeleteResult> observer) {
        RpcCalls.respond(
                observer,
                () -> {
                    RpcCalls.writable();
                    refreshClaims(request);
                    return DeleteResult.newBuilder()
                            .setDeleted(consumeRefresh(request.getRefreshToken()) != null)
                            .build();
                });
    }
}
