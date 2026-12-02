package com.ofdun.jobfinder.features.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.ofdun.jobfinder.services.RpcClients;
import com.ofdun.jobfinder.services.runtime.Environment;
import io.grpc.Status;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class RpcReadRetryTest {
    @ParameterizedTest
    @EnumSource(
            value = Status.Code.class,
            names = {"UNAVAILABLE", "DEADLINE_EXCEEDED"})
    void transientReadFailureUsesOneOtherInstance(Status.Code code) {
        try (var environment = mockStatic(Environment.class, CALLS_REAL_METHODS)) {
            environment
                    .when(() -> Environment.get("ACCOUNTS_READ_TARGETS", "accounts-primary:9090"))
                    .thenReturn("localhost:1,localhost:2,localhost:3");
            var clients = new RpcClients();
            try {
                var calls = new AtomicInteger();
                String result =
                        clients.call(
                                "ACCOUNTS",
                                false,
                                channel -> {
                                    if (calls.incrementAndGet() == 1)
                                        throw code.toStatus().asRuntimeException();
                                    return "account";
                                });
                assertEquals("account", result);
                assertEquals(2, calls.get());
                calls.set(0);
                var failure =
                        assertThrows(
                                ApiFailure.class,
                                () ->
                                        clients.call(
                                                "ACCOUNTS",
                                                false,
                                                channel -> {
                                                    calls.incrementAndGet();
                                                    throw code.toStatus().asRuntimeException();
                                                }));
                assertEquals(503, failure.getStatus());
                assertEquals(2, calls.get());
            } finally {
                clients.close();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = Status.Code.class,
            names = {"UNAVAILABLE", "DEADLINE_EXCEEDED"})
    void ambiguousWritesAreNeverRetried(Status.Code code) {
        var clients = new RpcClients();
        try {
            var calls = new AtomicInteger();
            assertThrows(
                    ApiFailure.class,
                    () ->
                            clients.call(
                                    "ACCOUNTS",
                                    true,
                                    channel -> {
                                        calls.incrementAndGet();
                                        throw code.toStatus().asRuntimeException();
                                    }));
            assertEquals(1, calls.get());
        } finally {
            clients.close();
        }
    }
}
