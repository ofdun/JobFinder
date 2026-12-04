package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.services.runtime.*;
import com.rabbitmq.client.*;
import io.opentelemetry.api.trace.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class OutboxPublisher {
    private final DataSource dataSource;
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        var t = new Thread(r, "outbox-publisher");
                        t.setDaemon(true);
                        return t;
                    });

    public OutboxPublisher(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @PostConstruct
    public void start() {
        if (!Environment.readOnly())
            worker.scheduleWithFixedDelay(this::publish, 1, 2, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }

    private void publish() {
        try (var db = dataSource.getConnection()) {
            db.setAutoCommit(false);
            try (var rows =
                    db.prepareStatement(
                            "SELECT event_id,payload,trace_parent FROM jobfinder.event_outbox WHERE"
                                + " published_at IS NULL AND available_at<=now() ORDER BY version"
                                + " LIMIT 10 FOR UPDATE SKIP LOCKED")) {
                try (var result = rows.executeQuery()) {
                    if (!result.next()) {
                        db.commit();
                        return;
                    }
                    try (var connection = Messaging.connect();
                            var channel = connection.createChannel()) {
                        Messaging.declare(channel);
                        channel.confirmSelect();
                        var returned = new java.util.concurrent.atomic.AtomicBoolean();
                        channel.addReturnListener(message -> returned.set(true));
                        do {
                            String id = result.getString(1);
                            var span =
                                    Telemetry.tracer()
                                            .spanBuilder("resume.changed publish")
                                            .setSpanKind(SpanKind.PRODUCER)
                                            .setParent(Telemetry.extract(result.getString(3)))
                                            .setAttribute("messaging.system", "rabbitmq")
                                            .setAttribute("messaging.message.id", id)
                                            .startSpan();
                            try (var scope = span.makeCurrent()) {
                                returned.set(false);
                                var props =
                                        new AMQP.BasicProperties.Builder()
                                                .deliveryMode(2)
                                                .contentType("application/x-protobuf")
                                                .messageId(id)
                                                .headers(Map.of("traceparent", Telemetry.parent()))
                                                .build();
                                channel.basicPublish(
                                        Messaging.EXCHANGE,
                                        "resume.changed",
                                        true,
                                        props,
                                        result.getBytes(2));
                                channel.waitForConfirmsOrDie(3000);
                                if (returned.get())
                                    throw new IllegalStateException("Unroutable event");
                                try (var update =
                                        db.prepareStatement(
                                                "UPDATE jobfinder.event_outbox SET"
                                                        + " published_at=now() WHERE event_id=?")) {
                                    update.setString(1, id);
                                    update.executeUpdate();
                                }
                                Telemetry.log("Resume event published", Map.of("eventId", id));
                            } catch (Exception e) {
                                span.setStatus(StatusCode.ERROR);
                                throw e;
                            } finally {
                                span.end();
                            }
                        } while (result.next());
                        db.commit();
                    } catch (Exception failure) {
                        db.rollback();
                        try (var postpone =
                                db.prepareStatement(
                                        "UPDATE jobfinder.event_outbox SET"
                                            + " attempts=attempts+1,available_at=now()+make_interval(secs=>LEAST(60,2*power(2,LEAST(attempts,5)))::int)"
                                            + " WHERE published_at IS NULL AND"
                                            + " available_at<=now()")) {
                            postpone.executeUpdate();
                        }
                        db.commit();
                        Telemetry.log(
                                "Outbox delivery deferred",
                                Map.of("error", failure.getClass().getSimpleName()));
                    }
                }
            }
        } catch (Exception e) {
            Telemetry.log("Outbox poll failed", Map.of("error", e.getClass().getSimpleName()));
        }
    }
}
