package com.ofdun.jobfinder.features.payments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ofdun.jobfinder.features.api.ApiFailure;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class PaymentServiceTest {
    PaymentStore store = mock(PaymentStore.class);
    YooKassaClient client = mock(YooKassaClient.class);
    PaymentSettings settings = new PaymentSettings();
    PaymentService service =
            new PaymentService(store, client, settings, mock(AiSubscriptionService.class));
    PromotionPayment payment;

    @BeforeEach
    void setup() {
        payment = new PromotionPayment();
        payment.setId("order");
        payment.setVacancyId(1);
        payment.setEmployerId(1);
        payment.setAmount("199.00");
        payment.setCreatedAt(Instant.now());
        when(client.available()).thenReturn(true);
        when(store.reserve(any())).thenReturn(payment);
    }

    @ParameterizedTest
    @CsvSource({
        "false,199.00,RUB,order,pending,false",
        "true,200.00,RUB,order,pending,false",
        "true,199.00,USD,order,pending,false",
        "true,199.00,RUB,other,pending,false",
        "true,199.00,RUB,order,unknown,false",
        "true,199.00,RUB,order,succeeded,false"
    })
    void rejectsUntrustedProviderResult(
            boolean test,
            String amount,
            String currency,
            String order,
            String status,
            boolean paid) {
        when(client.create(any()))
                .thenReturn(
                        JsonMapper.builder()
                                .build()
                                .readTree(
                                        """
                                        {"id":"provider","test":%s,"paid":%s,"status":"%s","amount":{"value":"%s","currency":"%s"},"metadata":{"order_id":"%s"}}
                                        """
                                                .formatted(
                                                        test, paid, status, amount, currency,
                                                        order)));
        assertEquals(
                502,
                assertThrows(ApiFailure.class, () -> service.create(1, 1, UUID.randomUUID()))
                        .getStatus());
        verify(store, never()).apply(any(), any(), any(), any());
    }

    @Test
    void rejectsConfirmationRedirectToAnotherHost() {
        when(client.create(any()))
                .thenReturn(
                        JsonMapper.builder()
                                .build()
                                .readTree(
                                        """
                                        {"id":"provider","test":true,"paid":false,"status":"pending","amount":{"value":"199.00","currency":"RUB"},"metadata":{"order_id":"order"},"confirmation":{"confirmation_url":"https://evil.example/checkout"}}
                                        """));
        assertThrows(ApiFailure.class, () -> service.create(1, 1, UUID.randomUUID()));
    }

    @Test
    void refusesRequestKeyForAnotherVacancy() {
        assertEquals(
                409,
                assertThrows(ApiFailure.class, () -> service.create(2, 1, UUID.randomUUID()))
                        .getStatus());
        verify(client, never()).create(any());
    }

    @Test
    void doesNotRecreateUncertainPaymentAfterProviderIdempotencyExpires() {
        payment.setCreatedAt(Instant.now().minusSeconds(86400));
        assertEquals(
                409,
                assertThrows(ApiFailure.class, () -> service.create(1, 1, UUID.randomUUID()))
                        .getStatus());
        verify(client, never()).create(any());
    }

    @Test
    void completedPaymentCannotExtendPromotionOnReplay() {
        payment.setStatus("succeeded");
        payment.setPromotedUntil(Instant.now().plusSeconds(604800));
        assertSame(payment, service.refresh(payment));
        verifyNoInteractions(client);
    }

    @Test
    void unknownNotificationDoesNotContactProvider() {
        service.notify("unknown");
        verifyNoInteractions(client);
    }

    @Test
    void anotherEmployerCannotReadPayment() {
        when(store.get("order")).thenReturn(payment);
        assertEquals(
                403, assertThrows(ApiFailure.class, () -> service.owned("order", 2)).getStatus());
    }

    @Test
    void promotionKeyCannotBeReusedForSubscription() {
        assertEquals(
                409,
                assertThrows(
                                ApiFailure.class,
                                () -> service.createSubscription(1, UUID.randomUUID()))
                        .getStatus());
        verify(client, never()).create(any());
    }
}
