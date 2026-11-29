package com.ofdun.jobfinder.features.payments;

import com.ofdun.jobfinder.features.api.ApiFailure;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AiSubscriptionService {
    private static final String COLLECTION = "ai_subscriptions";
    private final MongoTemplate mongo;

    public record Status(boolean active, Instant activeUntil) {}

    public Status status(long employer) {
        var subscription = mongo.findById(employer, Document.class, COLLECTION);
        Instant until =
                subscription == null ? null : subscription.getDate("activeUntil").toInstant();
        return new Status(until != null && until.isAfter(Instant.now()), until);
    }

    public void requireActive(long employer) {
        if (!status(employer).active())
            throw new ApiFailure(
                    "SUBSCRIPTION_REQUIRED", 402, "Для ИИ-подбора нужна активная подписка");
    }

    public void activate(PromotionPayment payment) {
        if (payment.getProduct() != PaymentProduct.AI_SUBSCRIPTION
                || !payment.getStatus().equals("succeeded")) return;
        var owner = Query.query(Criteria.where("_id").is(payment.getEmployerId()));
        try {
            mongo.upsert(
                    owner,
                    new Update()
                            .setOnInsert("activeUntil", Date.from(Instant.EPOCH))
                            .setOnInsert("payments", List.of()),
                    COLLECTION);
        } catch (DuplicateKeyException ignored) {
        }
        var filter =
                new Document("_id", payment.getEmployerId())
                        .append("payments", new Document("$ne", payment.getId()));
        var start = new Document("$max", List.of("$activeUntil", Date.from(Instant.now())));
        var until = new Document("$add", List.of(start, payment.getDays() * 86400000L));
        var ids = new Document("$concatArrays", List.of("$payments", List.of(payment.getId())));
        var update =
                new Document("$set", new Document("activeUntil", until).append("payments", ids));
        mongo.execute(COLLECTION, collection -> collection.updateOne(filter, List.of(update)));
    }
}
