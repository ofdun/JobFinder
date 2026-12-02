package com.ofdun.jobfinder.services.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.ofdun.jobfinder.contracts.*;
import io.grpc.*;
import io.grpc.stub.StreamObserver;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;

class RpcTransportTest {
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        server =
                ServerBuilder.forPort(0)
                        .intercept(RpcSecurity.server("test-service-secret"))
                        .addService(
                                new MatchingGrpc.MatchingImplBase() {
                                    public void findCandidates(
                                            MatchQuery request,
                                            StreamObserver<MatchResults> observer) {
                                        if (request.getVacancyId() == 99) return;
                                        RpcCalls.respond(
                                                observer,
                                                () -> {
                                                    if (request.getVacancyId() <= 0)
                                                        throw new IllegalArgumentException(
                                                                "Invalid ID");
                                                    return MatchResults.newBuilder()
                                                            .addItems(
                                                                    Match.newBuilder()
                                                                            .setResumeId(123)
                                                                            .setScore(0.75f))
                                                            .build();
                                                });
                                    }
                                })
                        .build()
                        .start();
        channel =
                ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort())
                        .usePlaintext()
                        .build();
    }

    @AfterEach
    void stop() throws Exception {
        channel.shutdownNow().awaitTermination(3, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(3, TimeUnit.SECONDS);
    }

    private MatchingGrpc.MatchingBlockingStub authenticated() {
        return MatchingGrpc.newBlockingStub(
                ClientInterceptors.intercept(channel, RpcSecurity.client("test-service-secret")));
    }

    @Test
    void rejectsMissingServiceCredential() {
        var error =
                assertThrows(
                        StatusRuntimeException.class,
                        () ->
                                MatchingGrpc.newBlockingStub(channel)
                                        .findCandidates(
                                                MatchQuery.newBuilder().setVacancyId(1).build()));
        assertEquals(Status.Code.UNAUTHENTICATED, error.getStatus().getCode());
    }

    @Test
    void rejectsWrongServiceCredential() {
        var stub =
                MatchingGrpc.newBlockingStub(
                        ClientInterceptors.intercept(channel, RpcSecurity.client("wrong")));
        var error =
                assertThrows(
                        StatusRuntimeException.class,
                        () -> stub.findCandidates(MatchQuery.newBuilder().setVacancyId(1).build()));
        assertEquals(Status.Code.UNAUTHENTICATED, error.getStatus().getCode());
    }

    @Test
    void authenticatedTypedContractWorks() {
        var result =
                authenticated().findCandidates(MatchQuery.newBuilder().setVacancyId(1).build());
        assertEquals(123, result.getItems(0).getResumeId());
        assertEquals(0.75f, result.getItems(0).getScore());
    }

    @Test
    void mapsInvalidInputToGrpcStatus() {
        var error =
                assertThrows(
                        StatusRuntimeException.class,
                        () -> authenticated().findCandidates(MatchQuery.getDefaultInstance()));
        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
    }

    @Test
    void deadlineBoundsUnresponsiveDependency() {
        var error =
                assertThrows(
                        StatusRuntimeException.class,
                        () ->
                                authenticated()
                                        .withDeadlineAfter(150, TimeUnit.MILLISECONDS)
                                        .findCandidates(
                                                MatchQuery.newBuilder().setVacancyId(99).build()));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, error.getStatus().getCode());
    }

    @Test
    void eventContractPreservesDeletionAndVersion() {
        var event =
                ResumeChanged.newBuilder()
                        .setEventId("event-1")
                        .setResumeId(42)
                        .setVersion(8)
                        .setDeleted(true)
                        .setTraceParent("parent")
                        .build();
        assertEquals(event, assertDoesNotThrow(() -> ResumeChanged.parseFrom(event.toByteArray())));
    }
}
