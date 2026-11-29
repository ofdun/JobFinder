package com.ofdun.jobfinder.features.payments;

import static org.junit.jupiter.api.Assertions.*;

import com.ofdun.jobfinder.features.api.ApiFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class YooKassaClientTest {
    HttpServer server;
    PaymentSettings settings;
    AtomicReference<String> key = new AtomicReference<>();
    AtomicReference<String> body = new AtomicReference<>();
    int responseStatus = 200;
    String responseBody = "{\"id\":\"payment\"}";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v3/payments",
                exchange -> {
                    key.set(exchange.getRequestHeaders().getFirst("Idempotence-Key"));
                    body.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(responseStatus, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
        server.start();
        settings = new PaymentSettings();
        settings.setEnabled(true);
        settings.setShopId("shop");
        settings.setSecretKey("test_key");
        settings.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v3");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendsStableKeyAndServerSidePrice() {
        var payment = new PromotionPayment();
        payment.setId("order-id");
        payment.setVacancyId(42);
        payment.setDays(7);
        payment.setAmount("199.00");
        new YooKassaClient(settings).create(payment);
        assertEquals("order-id", key.get());
        var value = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body.get());
        assertEquals("199.00", value.path("amount").path("value").asText());
        assertEquals("order-id", value.path("metadata").path("order_id").asText());
        assertTrue(value.path("capture").asBoolean());
        assertTrue(
                value.path("confirmation")
                        .path("return_url")
                        .asText()
                        .endsWith("/42?payment=order-id"));
    }

    @ParameterizedTest
    @CsvSource({"401,502", "429,503", "500,502"})
    void mapsProviderErrors(int providerStatus, int applicationStatus) {
        responseStatus = providerStatus;
        assertEquals(
                applicationStatus,
                assertThrows(ApiFailure.class, () -> new YooKassaClient(settings).get("payment"))
                        .getStatus());
    }

    @Test
    void rejectsMalformedJson() {
        responseBody = "not json";
        assertEquals(
                502,
                assertThrows(ApiFailure.class, () -> new YooKassaClient(settings).get("payment"))
                        .getStatus());
    }

    @Test
    void rejectsLiveCredentialsBeforeNetworkCall() {
        settings.setSecretKey("live_key");
        assertEquals(
                503,
                assertThrows(ApiFailure.class, () -> new YooKassaClient(settings).get("payment"))
                        .getStatus());
        assertNull(body.get());
    }
}
