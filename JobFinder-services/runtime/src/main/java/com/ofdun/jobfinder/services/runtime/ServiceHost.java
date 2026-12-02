package com.ofdun.jobfinder.services.runtime;

import com.sun.net.httpserver.HttpServer;
import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

public final class ServiceHost {
    public static void run(String name, BindableService service, BooleanSupplier ready)
            throws Exception {
        Telemetry.initialize(name);
        Server grpc =
                ServerBuilder.forPort(Integer.parseInt(Environment.get("GRPC_PORT", "9090")))
                        .executor(Executors.newVirtualThreadPerTaskExecutor())
                        .intercept(RpcSecurity.server(Environment.secret("SERVICE_TOKEN", "")))
                        .addService(service)
                        .build()
                        .start();
        HttpServer http =
                HttpServer.create(
                        new InetSocketAddress(
                                Integer.parseInt(Environment.get("MANAGEMENT_PORT", "9000"))),
                        0);
        http.createContext(
                "/health",
                exchange -> {
                    byte[] body = "UP".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        http.createContext(
                "/ready",
                exchange -> {
                    boolean ok = ready.getAsBoolean();
                    byte[] body = (ok ? "UP" : "DOWN").getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(ok ? 200 : 503, body.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        http.createContext(
                "/metrics",
                exchange -> {
                    var runtime = Runtime.getRuntime();
                    StringBuilder metrics =
                            new StringBuilder(
                                    "# TYPE jobfinder_service_up gauge\njobfinder_service_up 1\n");
                    metrics.append(
                                    "# TYPE jvm_memory_used_bytes gauge\n"
                                            + "jvm_memory_used_bytes{area=\"heap\"} ")
                            .append(runtime.totalMemory() - runtime.freeMemory())
                            .append('\n');
                    metrics.append("# TYPE jobfinder_grpc_requests_total counter\n");
                    Telemetry.RPC_COUNTS.forEach(
                            (key, value) -> {
                                var parts = key.split("\\|");
                                metrics.append("jobfinder_grpc_requests_total{method=\"")
                                        .append(parts[0])
                                        .append("\",code=\"")
                                        .append(parts[1])
                                        .append("\"} ")
                                        .append(value.sum())
                                        .append('\n');
                            });
                    byte[] body = metrics.toString().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4");
                    exchange.sendResponseHeaders(200, body.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.start();
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(
                                () -> {
                                    grpc.shutdown();
                                    http.stop(0);
                                }));
        Telemetry.log(
                "Service started",
                java.util.Map.of("service", name, "readOnly", Environment.readOnly()));
        grpc.awaitTermination();
    }
}
