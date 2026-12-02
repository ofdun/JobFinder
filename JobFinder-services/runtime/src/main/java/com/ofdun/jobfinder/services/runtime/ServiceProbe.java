package com.ofdun.jobfinder.services.runtime;

import com.ofdun.jobfinder.contracts.*;
import io.grpc.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class ServiceProbe {
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("replay-event")) {
            try (var database = new Database();
                    var db = database.connection();
                    var query =
                            db.prepareStatement(
                                    "SELECT payload FROM jobfinder.event_outbox WHERE event_id=?");
                    var connection = Messaging.connect();
                    var channel = connection.createChannel()) {
                query.setString(1, args[1]);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("Event not found");
                    Messaging.declare(channel);
                    channel.confirmSelect();
                    var properties =
                            new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                                    .deliveryMode(2)
                                    .contentType("application/x-protobuf")
                                    .messageId(args[1])
                                    .build();
                    for (int i = 0; i < 2; i++) {
                        channel.basicPublish(
                                Messaging.EXCHANGE, "resume.changed", properties, rows.getBytes(1));
                        channel.waitForConfirmsOrDie(3000);
                    }
                    System.out.println("Republished the selected event twice");
                }
            }
            return;
        }
        if (args.length > 0 && args[0].equals("redrive")) {
            try (var connection = Messaging.connect();
                    var channel = connection.createChannel()) {
                Messaging.declare(channel);
                channel.confirmSelect();
                int count = 0;
                while (count < 100) {
                    var delivery = channel.basicGet(Messaging.DEAD, false);
                    if (delivery == null) break;
                    var props =
                            delivery.getProps().builder().headers(Map.of("attempts", 0)).build();
                    channel.basicPublish("", Messaging.QUEUE, props, delivery.getBody());
                    channel.waitForConfirmsOrDie(3000);
                    channel.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
                    count++;
                }
                System.out.println("Requeued dead-letter events: " + count);
            }
            return;
        }
        for (String deployment : List.of("main", "mirror")) {
            for (String service : List.of("accounts", "matching")) {
                for (String role : List.of("primary", "read-1", "read-2")) {
                    String target = deployment + "-" + service + "-" + role + ":9090";
                    var channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
                    try {
                        var authenticated =
                                ClientInterceptors.intercept(
                                        channel,
                                        RpcSecurity.client(
                                                Environment.secret("SERVICE_TOKEN", "")));
                        if (service.equals("accounts")) {
                            var stub =
                                    AccountsGrpc.newBlockingStub(authenticated)
                                            .withDeadlineAfter(3, TimeUnit.SECONDS);
                            var result =
                                    stub.findAccount(
                                            AccountLookup.newBuilder()
                                                    .setRole(AccountRole.APPLICANT)
                                                    .setId(1)
                                                    .build());
                            if (!result.hasAccount())
                                throw new AssertionError("Baseline account unavailable: " + target);
                            if (!role.equals("primary")) {
                                try {
                                    stub.createAccount(AccountWrite.getDefaultInstance());
                                    throw new AssertionError("Reader accepted write");
                                } catch (StatusRuntimeException e) {
                                    if (e.getStatus().getCode() != Status.Code.FAILED_PRECONDITION)
                                        throw e;
                                }
                            }
                            try {
                                AccountsGrpc.newBlockingStub(channel)
                                        .withDeadlineAfter(3, TimeUnit.SECONDS)
                                        .findAccount(
                                                AccountLookup.newBuilder()
                                                        .setRole(AccountRole.APPLICANT)
                                                        .setId(1)
                                                        .build());
                                throw new AssertionError("Missing auth accepted");
                            } catch (StatusRuntimeException e) {
                                if (e.getStatus().getCode() != Status.Code.UNAUTHENTICATED) throw e;
                            }
                        } else {
                            try {
                                MatchingGrpc.newBlockingStub(authenticated)
                                        .withDeadlineAfter(3, TimeUnit.SECONDS)
                                        .findCandidates(MatchQuery.getDefaultInstance());
                                throw new AssertionError("Invalid input accepted");
                            } catch (StatusRuntimeException e) {
                                if (e.getStatus().getCode() != Status.Code.INVALID_ARGUMENT)
                                    throw e;
                            }
                        }
                        System.out.println("PASS gRPC " + target);
                    } finally {
                        channel.shutdownNow();
                    }
                }
            }
        }
        var channel =
                ManagedChannelBuilder.forTarget("main-accounts-primary:9090")
                        .usePlaintext()
                        .build();
        var stub =
                AccountsGrpc.newBlockingStub(
                        ClientInterceptors.intercept(
                                channel,
                                RpcSecurity.client(Environment.secret("SERVICE_TOKEN", ""))));
        long id = 0;
        try {
            String requestId = UUID.randomUUID().toString();
            var account =
                    Account.newBuilder()
                            .setRole(AccountRole.APPLICANT)
                            .setName("RPC verification")
                            .setEmail("rpc-" + requestId + "@example.test")
                            .setPasswordHash("$2a$10$" + "a".repeat(53))
                            .setLocationId(1)
                            .build();
            var request =
                    AccountWrite.newBuilder().setAccount(account).setRequestId(requestId).build();
            id = stub.withDeadlineAfter(3, TimeUnit.SECONDS).createAccount(request).getId();
            if (stub.withDeadlineAfter(3, TimeUnit.SECONDS).createAccount(request).getId() != id)
                throw new AssertionError("Duplicate write created a new account");
            try {
                stub.withDeadlineAfter(3, TimeUnit.SECONDS)
                        .createAccount(
                                request.toBuilder()
                                        .setAccount(account.toBuilder().setName("Different input"))
                                        .build());
                throw new AssertionError("Conflicting key accepted");
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() != Status.Code.ALREADY_EXISTS) throw e;
            }
            System.out.println("PASS idempotent account creation and conflicting-key rejection");
        } finally {
            if (id > 0)
                stub.withDeadlineAfter(3, TimeUnit.SECONDS)
                        .deleteAccount(
                                AccountDelete.newBuilder()
                                        .setRole(AccountRole.APPLICANT)
                                        .setId(id)
                                        .setRequestId(UUID.randomUUID().toString())
                                        .build());
            channel.shutdownNow();
        }
    }
}
