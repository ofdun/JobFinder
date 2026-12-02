package com.ofdun.jobfinder.services.runtime;

import io.grpc.*;
import io.opentelemetry.api.trace.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

public final class RpcSecurity {
    private static final Metadata.Key<String> TOKEN =
            Metadata.Key.of("x-service-token", Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> TRACE =
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);

    public static ServerInterceptor server(String secret) {
        if (secret.isBlank()) throw new IllegalArgumentException("Service secret must be set");
        return new ServerInterceptor() {
            public <Q, S> ServerCall.Listener<Q> interceptCall(
                    ServerCall<Q, S> call, Metadata headers, ServerCallHandler<Q, S> next) {
                String token = headers.get(TOKEN);
                if (token == null
                        || !MessageDigest.isEqual(
                                secret.getBytes(StandardCharsets.UTF_8),
                                token.getBytes(StandardCharsets.UTF_8))) {
                    call.close(
                            Status.UNAUTHENTICATED.withDescription(
                                    "Service authentication required"),
                            new Metadata());
                    return new ServerCall.Listener<>() {};
                }
                String method = call.getMethodDescriptor().getFullMethodName();
                Span span =
                        Telemetry.tracer()
                                .spanBuilder(method)
                                .setSpanKind(SpanKind.SERVER)
                                .setParent(Telemetry.extract(headers.get(TRACE)))
                                .startSpan();
                var context = Telemetry.extract(headers.get(TRACE)).with(span);
                var wrapper =
                        new ForwardingServerCall.SimpleForwardingServerCall<Q, S>(call) {
                            public void close(Status status, Metadata trailers) {
                                try (var ignored = context.makeCurrent()) {
                                    if (!status.isOk())
                                        span.setStatus(StatusCode.ERROR, status.getCode().name());
                                    span.setAttribute(
                                            "rpc.grpc.status_code", status.getCode().value());
                                    Telemetry.count(method, status.getCode().name());
                                    Telemetry.log(
                                            "gRPC request completed",
                                            Map.of(
                                                    "method",
                                                    method,
                                                    "status",
                                                    status.getCode().name()));
                                } finally {
                                    span.end();
                                }
                                super.close(status, trailers);
                            }
                        };
                ServerCall.Listener<Q> listener;
                try (var ignored = context.makeCurrent()) {
                    listener = next.startCall(wrapper, headers);
                }
                return new ForwardingServerCallListener.SimpleForwardingServerCallListener<Q>(
                        listener) {
                    public void onMessage(Q message) {
                        try (var ignored = context.makeCurrent()) {
                            super.onMessage(message);
                        }
                    }

                    public void onHalfClose() {
                        try (var ignored = context.makeCurrent()) {
                            super.onHalfClose();
                        }
                    }

                    public void onCancel() {
                        try (var ignored = context.makeCurrent()) {
                            super.onCancel();
                        } finally {
                            span.end();
                        }
                    }
                };
            }
        };
    }

    public static ClientInterceptor client(String secret) {
        return new ClientInterceptor() {
            public <Q, S> ClientCall<Q, S> interceptCall(
                    MethodDescriptor<Q, S> method, CallOptions options, Channel next) {
                return new ForwardingClientCall.SimpleForwardingClientCall<Q, S>(
                        next.newCall(method, options)) {
                    public void start(Listener<S> listener, Metadata headers) {
                        Span span =
                                Telemetry.tracer()
                                        .spanBuilder(method.getFullMethodName())
                                        .setSpanKind(SpanKind.CLIENT)
                                        .startSpan();
                        try (var ignored = span.makeCurrent()) {
                            headers.put(TOKEN, secret);
                            headers.put(TRACE, Telemetry.parent());
                        }
                        super.start(
                                new ForwardingClientCallListener.SimpleForwardingClientCallListener<
                                        S>(listener) {
                                    public void onClose(Status status, Metadata trailers) {
                                        if (!status.isOk())
                                            span.setStatus(
                                                    StatusCode.ERROR, status.getCode().name());
                                        span.end();
                                        super.onClose(status, trailers);
                                    }
                                },
                                headers);
                    }
                };
            }
        };
    }
}
