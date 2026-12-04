package com.ofdun.jobfinder.services.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.*;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.*;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

public final class Telemetry {
    public static final Map<String, LongAdder> RPC_COUNTS = new ConcurrentHashMap<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static volatile boolean initialized;

    public static synchronized void initialize(String name) {
        if (initialized) return;
        var exporter =
                OtlpHttpSpanExporter.builder()
                        .setEndpoint(
                                Environment.get("OTEL_EXPORTER_OTLP_ENDPOINT", "http://tempo:4318")
                                        + "/v1/traces")
                        .setTimeout(java.time.Duration.ofSeconds(2))
                        .build();
        var provider =
                SdkTracerProvider.builder()
                        .setResource(
                                Resource.getDefault()
                                        .merge(
                                                Resource.builder()
                                                        .put("service.name", name)
                                                        .put(
                                                                "service.instance.id",
                                                                Environment.get(
                                                                        "APP_INSTANCE", name))
                                                        .put(
                                                                "deployment.environment.name",
                                                                Environment.get(
                                                                        "DEPLOYMENT", "main"))
                                                        .build()))
                        .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(0.25)))
                        .addSpanProcessor(
                                BatchSpanProcessor.builder(exporter).setMaxQueueSize(512).build())
                        .build();
        OpenTelemetrySdk.builder()
                .setTracerProvider(provider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .buildAndRegisterGlobal();
        Runtime.getRuntime().addShutdownHook(new Thread(provider::close));
        initialized = true;
    }

    public static Tracer tracer() {
        return GlobalOpenTelemetry.getTracer("jobfinder.services");
    }

    public static String parent() {
        var map = new HashMap<String, String>();
        GlobalOpenTelemetry.getPropagators()
                .getTextMapPropagator()
                .inject(Context.current(), map, Map::put);
        return map.getOrDefault("traceparent", "");
    }

    public static Context extract(String value) {
        return GlobalOpenTelemetry.getPropagators()
                .getTextMapPropagator()
                .extract(
                        Context.root(),
                        Map.of("traceparent", value == null ? "" : value),
                        new TextMapGetter<Map<String, String>>() {
                            public Iterable<String> keys(Map<String, String> carrier) {
                                return carrier.keySet();
                            }

                            public String get(Map<String, String> carrier, String key) {
                                return carrier.get(key);
                            }
                        });
    }

    public static synchronized void log(String message, Map<String, ?> details) {
        try {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("timestamp", Instant.now().toString());
            fields.put("level", "INFO");
            fields.put("service", Environment.get("SERVICE_NAME", "recruitment"));
            fields.put("instance", Environment.get("APP_INSTANCE", "standalone"));
            fields.put("traceId", Span.current().getSpanContext().getTraceId());
            fields.put("spanId", Span.current().getSpanContext().getSpanId());
            fields.put("message", message);
            fields.putAll(details);
            String line = JSON.writeValueAsString(fields) + "\n";
            System.out.print(line);
            String path = System.getenv("SERVICE_LOG_FILE");
            if (path != null) {
                var file = Path.of(path);
                Files.createDirectories(file.getParent());
                if (Files.exists(file) && Files.size(file) > 10_000_000)
                    Files.move(file, Path.of(path + ".1"), StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception e) {
            System.err.println("Service log write failed: " + e.getClass().getSimpleName());
        }
    }

    public static void count(String method, String code) {
        RPC_COUNTS.computeIfAbsent(method + "|" + code, k -> new LongAdder()).increment();
    }
}
