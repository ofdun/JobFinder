package com.ofdun.jobfinder.services.runtime;

import com.rabbitmq.client.*;
import java.util.Map;

public final class Messaging {
    public static final String EXCHANGE = "jobfinder.events";
    public static final String QUEUE = "jobfinder.matching.resume";
    public static final String RETRY = QUEUE + ".retry";
    public static final String DEAD = QUEUE + ".dead";

    public static Connection connect() throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost(Environment.get("RABBITMQ_HOST", "rabbitmq"));
        factory.setUsername(Environment.get("RABBITMQ_USER", "jobfinder"));
        factory.setPassword(Environment.secret("RABBITMQ_PASSWORD", ""));
        factory.setConnectionTimeout(2000);
        factory.setHandshakeTimeout(3000);
        factory.setAutomaticRecoveryEnabled(false);
        factory.setRequestedHeartbeat(15);
        return factory.newConnection();
    }

    public static void declare(Channel channel) throws Exception {
        channel.exchangeDeclare(EXCHANGE, "topic", true);
        channel.queueDeclare(
                QUEUE,
                true,
                false,
                false,
                Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", DEAD));
        channel.queueBind(QUEUE, EXCHANGE, "resume.changed");
        channel.queueDeclare(
                RETRY,
                true,
                false,
                false,
                Map.of(
                        "x-message-ttl",
                        10000,
                        "x-dead-letter-exchange",
                        "",
                        "x-dead-letter-routing-key",
                        QUEUE));
        channel.queueDeclare(DEAD, true, false, false, Map.of());
    }
}
