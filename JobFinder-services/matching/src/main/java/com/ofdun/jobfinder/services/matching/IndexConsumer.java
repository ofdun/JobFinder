package com.ofdun.jobfinder.services.matching;

import com.ofdun.jobfinder.contracts.ResumeChanged;
import com.ofdun.jobfinder.services.runtime.*;
import com.rabbitmq.client.*;
import io.opentelemetry.api.trace.*;
import java.util.*;

final class IndexConsumer {
    private final Database database;
    private final CandidateIndex index;

    IndexConsumer(Database database, CandidateIndex index) {
        this.database = database;
        this.index = index;
    }

    void start() {
        Thread.ofPlatform()
                .daemon()
                .name("resume-index-consumer")
                .start(
                        () -> {
                            while (!Thread.currentThread().isInterrupted()) {
                                try (var connection = Messaging.connect();
                                        var channel = connection.createChannel()) {
                                    Messaging.declare(channel);
                                    channel.confirmSelect();
                                    channel.basicQos(1);
                                    var done = new java.util.concurrent.CountDownLatch(1);
                                    channel.addShutdownListener(cause -> done.countDown());
                                    channel.basicConsume(
                                            Messaging.QUEUE,
                                            false,
                                            (tag, delivery) -> handle(channel, delivery),
                                            tag -> done.countDown());
                                    done.await();
                                } catch (Exception e) {
                                    Telemetry.log(
                                            "RabbitMQ connection unavailable; reconnecting",
                                            Map.of("type", e.getClass().getSimpleName()));
                                    try {
                                        Thread.sleep(3000);
                                    } catch (InterruptedException interrupted) {
                                        Thread.currentThread().interrupt();
                                    }
                                }
                            }
                        });
    }

    private void apply(ResumeChanged event) throws Exception {
        if (event.getResumeId() <= 0 || event.getVersion() <= 0 || event.getEventId().isBlank())
            throw new IllegalArgumentException("Invalid resume event");
        try (var c = database.connection()) {
            c.setAutoCommit(false);
            try {
                try (var q = c.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                    q.setLong(1, event.getResumeId());
                    q.execute();
                }
                try (var q =
                        c.prepareStatement(
                                "SELECT version FROM matching.resume_index WHERE resume_id=?")) {
                    q.setLong(1, event.getResumeId());
                    try (var row = q.executeQuery()) {
                        if (row.next() && row.getLong(1) >= event.getVersion()) {
                            c.commit();
                            Telemetry.log(
                                    "Duplicate or stale indexing event ignored",
                                    Map.of("eventId", event.getEventId()));
                            return;
                        }
                    }
                }
                index.apply(event);
                try (var q =
                        c.prepareStatement(
                                "INSERT INTO"
                                    + " matching.resume_index(resume_id,version,deleted,event_id)"
                                    + " VALUES (?,?,?,?) ON CONFLICT (resume_id) DO UPDATE SET"
                                    + " version=excluded.version,deleted=excluded.deleted,event_id=excluded.event_id,updated_at=now()")) {
                    q.setLong(1, event.getResumeId());
                    q.setLong(2, event.getVersion());
                    q.setBoolean(3, event.getDeleted());
                    q.setString(4, event.getEventId());
                    q.executeUpdate();
                }
                c.commit();
                Telemetry.log(
                        "Resume index updated",
                        Map.of(
                                "resumeId",
                                event.getResumeId(),
                                "eventId",
                                event.getEventId(),
                                "version",
                                event.getVersion(),
                                "deleted",
                                event.getDeleted()));
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    private void handle(Channel channel, Delivery delivery) {
        Span span = null;
        try {
            var event = ResumeChanged.parseFrom(delivery.getBody());
            span =
                    Telemetry.tracer()
                            .spanBuilder("resume.changed process")
                            .setSpanKind(SpanKind.CONSUMER)
                            .setParent(
                                    Telemetry.extract(
                                            delivery.getProperties().getHeaders() != null
                                                            && delivery.getProperties()
                                                                            .getHeaders()
                                                                            .get("traceparent")
                                                                    != null
                                                    ? delivery.getProperties()
                                                            .getHeaders()
                                                            .get("traceparent")
                                                            .toString()
                                                    : event.getTraceParent()))
                            .setAttribute("messaging.system", "rabbitmq")
                            .setAttribute("messaging.message.id", event.getEventId())
                            .startSpan();
            try (var scope = span.makeCurrent()) {
                apply(event);
                channel.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
            }
        } catch (Exception failure) {
            if (span != null) span.setStatus(StatusCode.ERROR, failure.getClass().getSimpleName());
            try {
                var headers = new HashMap<String, Object>();
                if (delivery.getProperties().getHeaders() != null)
                    headers.putAll(delivery.getProperties().getHeaders());
                int attempts = ((Number) headers.getOrDefault("attempts", 0)).intValue() + 1;
                headers.put("attempts", attempts);
                var properties =
                        new AMQP.BasicProperties.Builder()
                                .deliveryMode(2)
                                .contentType("application/x-protobuf")
                                .headers(headers)
                                .messageId(delivery.getProperties().getMessageId())
                                .build();
                String queue = attempts >= 5 ? Messaging.DEAD : Messaging.RETRY;
                channel.basicPublish("", queue, properties, delivery.getBody());
                channel.waitForConfirmsOrDie(3000);
                channel.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
                Telemetry.log(
                        "Indexing retry scheduled",
                        Map.of(
                                "attempt",
                                attempts,
                                "queue",
                                queue,
                                "error",
                                failure.getClass().getSimpleName()));
            } catch (Exception publishFailure) {
                try {
                    channel.abort();
                } catch (Exception ignored) {
                }
            }
        } finally {
            if (span != null) span.end();
        }
    }
}
