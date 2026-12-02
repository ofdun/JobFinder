package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.features.api.ApiFailure;
import com.ofdun.jobfinder.services.runtime.*;
import io.grpc.*;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class RpcClients {
    private final Map<String, Connection> channels = new java.util.concurrent.ConcurrentHashMap<>();

    private record Connection(ManagedChannel channel, long createdAt) {}

    public RpcClients() {
        java.security.Security.setProperty("networkaddress.cache.ttl", "5");
        java.security.Security.setProperty("networkaddress.cache.negative.ttl", "1");
        Telemetry.initialize("recruitment");
    }

    private Channel channel(String target) {
        var connection =
                channels.compute(
                        target,
                        (t, old) -> {
                            long now = System.nanoTime();
                            if (old != null
                                    && now - old.createdAt()
                                            < java.util.concurrent.TimeUnit.SECONDS.toNanos(30))
                                return old;
                            if (old != null) old.channel().shutdown();
                            return new Connection(
                                    ManagedChannelBuilder.forTarget(t)
                                            .usePlaintext()
                                            .disableRetry()
                                            .build(),
                                    now);
                        });
        var managed = connection.channel();
        if (managed.getState(false) == ConnectivityState.TRANSIENT_FAILURE)
            managed.resetConnectBackoff();
        return ClientInterceptors.intercept(
                managed, RpcSecurity.client(Environment.secret("SERVICE_TOKEN", "")));
    }

    public <T> T call(String service, boolean write, Function<Channel, T> operation) {
        String writer =
                Environment.get(service + "_WRITE_TARGET", service.toLowerCase() + "-primary:9090");
        String[] reads = Environment.get(service + "_READ_TARGETS", writer).split(",");
        for (int attempt = 0; attempt < (write ? 1 : Math.min(2, reads.length)); attempt++) {
            try {
                return operation.apply(channel(write ? writer : reads[attempt]));
            } catch (StatusRuntimeException e) {
                if (java.util.Set.of(
                                Status.Code.UNAVAILABLE,
                                Status.Code.DEADLINE_EXCEEDED,
                                Status.Code.FAILED_PRECONDITION,
                                Status.Code.UNIMPLEMENTED)
                        .contains(e.getStatus().getCode())) {
                    var stale = channels.remove(write ? writer : reads[attempt]);
                    if (stale != null) stale.channel().shutdown();
                }
                if (!write
                        && attempt == 0
                        && reads.length > 1
                        && Set.of(Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED)
                                .contains(e.getStatus().getCode())) continue;
                throw switch (e.getStatus().getCode()) {
                    case NOT_FOUND -> new ApiFailure("NOT_FOUND", 404, "Resource not found");
                    case ALREADY_EXISTS -> new ApiFailure("CONFLICT", 409, "Resource conflict");
                    case INVALID_ARGUMENT -> new ApiFailure("BAD_USER_INPUT", 400, "Invalid input");
                    case UNAUTHENTICATED ->
                            new ApiFailure("UNAUTHENTICATED", 401, "Authentication required");
                    case PERMISSION_DENIED -> new ApiFailure("FORBIDDEN", 403, "Access denied");
                    default ->
                            new ApiFailure(
                                    "SERVICE_UNAVAILABLE", 503, "Service temporarily unavailable");
                };
            }
        }
        throw new ApiFailure("SERVICE_UNAVAILABLE", 503, "Service temporarily unavailable");
    }

    @PreDestroy
    public void close() {
        channels.values().forEach(c -> c.channel().shutdown());
    }
}
