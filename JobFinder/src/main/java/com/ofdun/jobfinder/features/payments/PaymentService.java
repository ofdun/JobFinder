package com.ofdun.jobfinder.features.payments;

import com.ofdun.jobfinder.features.api.ApiFailure;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class PaymentService {
    private final PaymentStore store;
    private final YooKassaClient provider;
    private final PaymentSettings settings;
    private final AiSubscriptionService subscriptions;

    public PromotionPayment create(long vacancy, long employer, UUID requestId) {
        return createOrder(vacancy, employer, requestId, PaymentProduct.VACANCY_PROMOTION);
    }

    public PromotionPayment createSubscription(long employer, UUID requestId) {
        return createOrder(0, employer, requestId, PaymentProduct.AI_SUBSCRIPTION);
    }

    private PromotionPayment createOrder(
            long vacancy, long employer, UUID requestId, PaymentProduct product) {
        if (!provider.available())
            throw new ApiFailure("PAYMENTS_DISABLED", 503, "Оплата пока недоступна");
        var payment = reserve(vacancy, employer, requestId, product);
        if (payment.getVacancyId() != vacancy || payment.getProduct() != product)
            throw new ApiFailure(
                    "PAYMENT_KEY_REUSED", 409, "Этот ключ уже использован для другой покупки");
        if (!payment.getStatus().equals("creating")) return refresh(payment);
        if (Duration.between(payment.getCreatedAt(), Instant.now()).toHours() >= 23)
            throw new ApiFailure(
                    "PAYMENT_EXPIRED",
                    409,
                    "Срок повторного создания платежа истёк. Создайте новый платёж");
        return apply(payment, provider.create(payment));
    }

    private PromotionPayment reserve(
            long vacancy, long employer, UUID requestId, PaymentProduct product) {
        var payment = new PromotionPayment();
        payment.setId(
                UUID.nameUUIDFromBytes(
                                (employer + ":" + requestId).getBytes(StandardCharsets.UTF_8))
                        .toString());
        payment.setProduct(product);
        payment.setVacancyId(vacancy);
        payment.setEmployerId(employer);
        boolean subscription = product == PaymentProduct.AI_SUBSCRIPTION;
        payment.setAmount(
                new BigDecimal(subscription ? settings.getSubscriptionPrice() : settings.getPrice())
                        .setScale(2)
                        .toPlainString());
        payment.setDays(subscription ? settings.getSubscriptionDays() : settings.getDays());
        payment.setCreatedAt(Instant.now());
        return store.reserve(payment);
    }

    public PromotionPayment owned(String id, long employer) {
        var payment = store.get(id);
        if (payment == null) throw new ApiFailure("PAYMENT_NOT_FOUND", 404, "Платёж не найден");
        if (payment.getEmployerId() != employer)
            throw new ApiFailure("FORBIDDEN", 403, "Нет доступа к платежу");
        return payment;
    }

    public PromotionPayment refresh(PromotionPayment payment) {
        if (List.of("succeeded", "canceled", "creating").contains(payment.getStatus())) {
            subscriptions.activate(payment);
            return payment;
        }
        return apply(payment, provider.get(payment.getProviderId()));
    }

    public void notify(String providerId) {
        var payment = store.byProvider(providerId);
        if (payment != null) refresh(payment);
    }

    private PromotionPayment apply(PromotionPayment payment, JsonNode response) {
        validate(payment, response);
        String status = response.path("status").asText();
        String url = response.path("confirmation").path("confirmation_url").asText("");
        if (status.equals("pending")) validateUrl(url);
        var updated = store.apply(payment, response.path("id").asText(), status, url);
        subscriptions.activate(updated);
        return updated;
    }

    private void validate(PromotionPayment payment, JsonNode response) {
        if (!response.path("test").asBoolean()
                || !response.path("metadata").path("order_id").asText().equals(payment.getId()))
            throw YooKassaClient.invalidResponse();
        if (!response.path("amount").path("currency").asText().equals("RUB"))
            throw YooKassaClient.invalidResponse();
        validateAmount(payment, response);
        String id = response.path("id").asText();
        if (!id.matches("[a-zA-Z0-9-]{1,64}")) throw YooKassaClient.invalidResponse();
        if (payment.getProviderId() != null && !payment.getProviderId().equals(id))
            throw YooKassaClient.invalidResponse();
        validateStatus(response);
    }

    private void validateAmount(PromotionPayment payment, JsonNode response) {
        try {
            if (new BigDecimal(response.path("amount").path("value").asText())
                            .compareTo(new BigDecimal(payment.getAmount()))
                    != 0) throw YooKassaClient.invalidResponse();
        } catch (NumberFormatException error) {
            throw YooKassaClient.invalidResponse();
        }
    }

    private void validateStatus(JsonNode response) {
        String status = response.path("status").asText();
        if (!List.of("pending", "waiting_for_capture", "succeeded", "canceled").contains(status))
            throw YooKassaClient.invalidResponse();
        if (status.equals("succeeded") && !response.path("paid").asBoolean())
            throw YooKassaClient.invalidResponse();
    }

    private void validateUrl(String url) {
        try {
            URI uri = URI.create(url);
            URI allowed = URI.create(settings.getConfirmationOrigin());
            if (!allowed.getScheme().equals(uri.getScheme())
                    || !allowed.getAuthority().equals(uri.getAuthority()))
                throw YooKassaClient.invalidResponse();
        } catch (IllegalArgumentException error) {
            throw YooKassaClient.invalidResponse();
        }
    }
}
