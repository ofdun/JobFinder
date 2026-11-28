package com.ofdun.jobfinder.features.payments;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("promotion_payments")
public class PromotionPayment {
    @Id private String id;
    private PaymentProduct product = PaymentProduct.VACANCY_PROMOTION;
    private long vacancyId;
    private long employerId;
    private String providerId;
    private String amount;
    private int days;
    private String status = "creating";
    private String confirmationUrl;
    private Instant createdAt;
    private Instant promotedUntil;
}
