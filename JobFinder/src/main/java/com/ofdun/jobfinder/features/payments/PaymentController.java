package com.ofdun.jobfinder.features.payments;

import com.ofdun.jobfinder.features.api.ApiAccess;
import com.ofdun.jobfinder.features.auth.enums.AccountType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/payments", "/api/v2/payments"})
@RequiredArgsConstructor
public class PaymentController {
    private final ApiAccess access;
    private final PaymentService service;
    private final AiSubscriptionService subscriptions;
    private final PaymentSettings settings;
    private final PaymentStore store;

    public record Create(@Positive long vacancyId, @NotNull UUID requestId) {}

    public record Payment(
            String id,
            PaymentProduct product,
            long vacancyId,
            String status,
            String amount,
            String confirmationUrl,
            Instant promotedUntil) {
        static Payment from(PromotionPayment p) {
            return new Payment(
                    p.getId(),
                    p.getProduct(),
                    p.getVacancyId(),
                    p.getStatus(),
                    p.getAmount(),
                    p.getConfirmationUrl(),
                    p.getPromotedUntil());
        }
    }

    public record Notification(@NotNull @Valid NotificationObject object) {}

    public record NotificationObject(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64)
                    String id) {}

    @GetMapping("/offer")
    public Map<String, Object> offer() {
        return Map.of(
                "enabled",
                settings.isEnabled(),
                "amount",
                settings.getPrice(),
                "days",
                settings.getDays(),
                "currency",
                "RUB",
                "test",
                true);
    }

    public record Subscribe(@NotNull UUID requestId) {}

    @GetMapping("/subscription/offer")
    public Map<String, Object> subscriptionOffer() {
        return Map.of(
                "enabled",
                settings.isEnabled(),
                "amount",
                settings.getSubscriptionPrice(),
                "days",
                settings.getSubscriptionDays(),
                "currency",
                "RUB",
                "test",
                true);
    }

    @GetMapping("/subscription")
    public AiSubscriptionService.Status subscription(Authentication auth) {
        return subscriptions.status(access.role(auth, AccountType.EMPLOYER).id());
    }

    @PostMapping("/subscription")
    public Payment subscribe(Authentication auth, @Valid @RequestBody Subscribe input) {
        return Payment.from(
                service.createSubscription(
                        access.role(auth, AccountType.EMPLOYER).id(), input.requestId()));
    }

    @PostMapping
    public Payment create(Authentication auth, @Valid @RequestBody Create input) {
        var vacancy = access.ownVacancy(auth, input.vacancyId());
        return Payment.from(
                service.create(vacancy.getId(), vacancy.getEmployerId(), input.requestId()));
    }

    @GetMapping("/{id}")
    public Payment get(Authentication auth, @PathVariable UUID id) {
        return Payment.from(
                service.refresh(
                        service.owned(
                                id.toString(), access.role(auth, AccountType.EMPLOYER).id())));
    }

    @PostMapping("/notifications")
    public void notification(@Valid @RequestBody Notification input) {
        service.notify(input.object().id());
    }

    @GetMapping("/promotions")
    public Map<Long, Instant> promotions(@RequestParam List<Long> ids) {
        if (ids.size() > 100) throw new IllegalArgumentException("Не более 100 вакансий");
        return store.active(ids).stream()
                .collect(
                        Collectors.toMap(
                                PromotionPayment::getVacancyId,
                                PromotionPayment::getPromotedUntil,
                                (a, b) -> a.isAfter(b) ? a : b));
    }
}
