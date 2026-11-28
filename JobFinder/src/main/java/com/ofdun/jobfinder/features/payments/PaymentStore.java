package com.ofdun.jobfinder.features.payments;

import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PaymentStore {
    private final MongoTemplate mongo;
    private final PaymentSettings settings;

    @jakarta.annotation.PostConstruct
    void createIndexes() {
        if (!settings.isEnabled()) return;
        var indexes = mongo.indexOps(PromotionPayment.class);
        indexes.createIndex(
                new org.springframework.data.mongodb.core.index.Index()
                        .on("providerId", org.springframework.data.domain.Sort.Direction.ASC));
        indexes.createIndex(
                new org.springframework.data.mongodb.core.index.Index()
                        .on("vacancyId", org.springframework.data.domain.Sort.Direction.ASC)
                        .on("status", org.springframework.data.domain.Sort.Direction.ASC)
                        .on("promotedUntil", org.springframework.data.domain.Sort.Direction.DESC));
    }

    public PromotionPayment reserve(PromotionPayment payment) {
        try {
            return mongo.insert(payment);
        } catch (DuplicateKeyException conflict) {
            return get(payment.getId());
        }
    }

    public PromotionPayment get(String id) {
        return mongo.findById(id, PromotionPayment.class);
    }

    public PromotionPayment byProvider(String id) {
        return mongo.findOne(
                Query.query(Criteria.where("providerId").is(id)), PromotionPayment.class);
    }

    public PromotionPayment apply(
            PromotionPayment payment, String providerId, String status, String url) {
        var query =
                Query.query(
                        Criteria.where("_id")
                                .is(payment.getId())
                                .and("status")
                                .nin("succeeded", "canceled"));
        var update =
                new Update()
                        .set("providerId", providerId)
                        .set("status", status)
                        .set("confirmationUrl", url);
        if (status.equals("succeeded") && payment.getProduct() == PaymentProduct.VACANCY_PROMOTION)
            update.set("promotedUntil", Instant.now().plusSeconds(payment.getDays() * 86400L));
        mongo.updateFirst(query, update, PromotionPayment.class);
        return get(payment.getId());
    }

    public List<PromotionPayment> active(List<Long> vacancies) {
        return mongo.find(
                Query.query(
                        Criteria.where("vacancyId")
                                .in(vacancies)
                                .and("status")
                                .is("succeeded")
                                .and("promotedUntil")
                                .gt(Instant.now())),
                PromotionPayment.class);
    }
}
