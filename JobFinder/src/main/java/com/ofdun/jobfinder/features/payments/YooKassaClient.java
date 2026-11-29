package com.ofdun.jobfinder.features.payments;

import com.ofdun.jobfinder.features.api.ApiFailure;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class YooKassaClient {
    private final PaymentSettings settings;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public YooKassaClient(PaymentSettings settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder().connectTimeout(settings.getTimeout()).build();
    }

    @io.micrometer.observation.annotation.Observed(
            name = "jobfinder.payments.provider.create",
            contextualName = "ЮKassa: создание платежа")
    public JsonNode create(PromotionPayment payment) {
        return send(
                "POST",
                "/payments",
                payment.getId(),
                Map.of(
                        "amount", Map.of("value", payment.getAmount(), "currency", "RUB"),
                        "capture", true,
                        "confirmation",
                                Map.of("type", "redirect", "return_url", returnUrl(payment)),
                        "description", description(payment),
                        "metadata", Map.of("order_id", payment.getId())));
    }

    private String returnUrl(PromotionPayment payment) {
        String target =
                payment.getProduct() == PaymentProduct.AI_SUBSCRIPTION
                        ? settings.getSubscriptionReturnUrl()
                        : settings.getReturnUrl() + payment.getVacancyId();
        return target + "?payment=" + payment.getId();
    }

    private String description(PromotionPayment payment) {
        String name =
                payment.getProduct() == PaymentProduct.AI_SUBSCRIPTION
                        ? "Подписка на ИИ-подбор"
                        : "Выделение вакансии №" + payment.getVacancyId();
        return name + " на " + payment.getDays() + " дней";
    }

    @io.micrometer.observation.annotation.Observed(
            name = "jobfinder.payments.provider.get",
            contextualName = "ЮKassa: проверка платежа")
    public JsonNode get(String id) {
        if (!id.matches("[a-zA-Z0-9-]{1,64}")) throw invalidResponse();
        return send("GET", "/payments/" + id, null, null);
    }

    public boolean available() {
        return settings.isEnabled();
    }

    private JsonNode send(String method, String path, String key, Object body) {
        if (!available()) throw new ApiFailure("PAYMENTS_DISABLED", 503, "Оплата пока недоступна");
        if (settings.getShopId().isBlank() || !settings.getSecretKey().startsWith("test_"))
            throw new ApiFailure(
                    "PAYMENTS_CONFIGURATION", 503, "Не настроен тестовый магазин ЮKassa");
        var credentials = settings.getShopId() + ":" + settings.getSecretKey();
        var request =
                HttpRequest.newBuilder(URI.create(settings.getBaseUrl() + path))
                        .timeout(settings.getTimeout())
                        .header("Content-Type", "application/json")
                        .header(
                                "Authorization",
                                "Basic "
                                        + Base64.getEncoder()
                                                .encodeToString(
                                                        credentials.getBytes(
                                                                StandardCharsets.UTF_8)));
        if (key != null) request.header("Idempotence-Key", key);
        request.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return execute(request.build());
    }

    private JsonNode execute(HttpRequest request) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429)
                throw new ApiFailure("PAYMENT_RATE_LIMIT", 503, "Повторите проверку оплаты позже");
            if (response.statusCode() / 100 != 2)
                throw new ApiFailure("PAYMENT_PROVIDER", 502, "Платёжный сервис отклонил запрос");
            return json.readTree(response.body());
        } catch (HttpTimeoutException error) {
            throw new ApiFailure(
                    "PAYMENT_TIMEOUT",
                    504,
                    "Платёжный сервис не ответил. Повторите запрос с тем же платежом");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ApiFailure("PAYMENT_INTERRUPTED", 503, "Проверка оплаты прервана");
        } catch (java.io.IOException error) {
            throw new ApiFailure("PAYMENT_CONNECTION", 502, "Нет связи с платёжным сервисом");
        } catch (tools.jackson.core.JacksonException error) {
            throw invalidResponse();
        }
    }

    public static ApiFailure invalidResponse() {
        return new ApiFailure("PAYMENT_RESPONSE", 502, "Некорректный ответ платёжного сервиса");
    }
}
