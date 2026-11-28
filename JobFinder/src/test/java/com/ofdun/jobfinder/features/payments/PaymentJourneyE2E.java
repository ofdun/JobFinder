package com.ofdun.jobfinder.features.payments;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.server.port=0",
            "app.qdrant.embedding-dimension=3",
            "app.qdrant.collection-name=payments"
        })
@ActiveProfiles("test-postgres")
@Tag("e2e")
class PaymentJourneyE2E {
    static final boolean real = Boolean.getBoolean("payments.real");
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine");
    static final MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");
    static final GenericContainer<?> redis =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static final GenericContainer<?> qdrant =
            new GenericContainer<>("qdrant/qdrant:v1.17.0").withExposedPorts(6333, 6334);
    static Process mock;
    static String mockUrl;
    static final JsonMapper json = JsonMapper.builder().build();
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PaymentStore store;
    @Autowired AiSubscriptionService subscriptions;
    @Autowired org.springframework.data.mongodb.core.MongoTemplate database;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.ofdun.jobfinder.features.clients.ai.AiClient ai;

    String token;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry p) throws Exception {
        postgres.start();
        mongo.start();
        redis.start();
        qdrant.start();
        if (!real) startMock();
        p.add("spring.datasource.url", postgres::getJdbcUrl);
        p.add("spring.datasource.username", postgres::getUsername);
        p.add("spring.datasource.password", postgres::getPassword);
        p.add("spring.mongodb.uri", mongo::getReplicaSetUrl);
        p.add("spring.data.mongodb.uri", mongo::getReplicaSetUrl);
        p.add("spring.data.redis.host", redis::getHost);
        p.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        p.add("app.qdrant.base", qdrant::getHost);
        p.add("app.qdrant.grpc-port", () -> qdrant.getMappedPort(6334));
        p.add("app.qdrant.rest-port", () -> qdrant.getMappedPort(6333));
        p.add("app.jwt.secret", () -> "payment-tests-" + "x".repeat(64));
        p.add("app.payments.enabled", () -> true);
        p.add("app.payments.base-url", () -> real ? "https://api.yookassa.ru/v3" : mockUrl + "/v3");
        p.add("app.payments.shop-id", () -> real ? System.getenv("YOOKASSA_SHOP_ID") : "mock-shop");
        p.add(
                "app.payments.secret-key",
                () -> real ? System.getenv("YOOKASSA_SECRET_KEY") : "test_mock");
        p.add("app.payments.confirmation-origin", () -> real ? "https://yoomoney.ru" : mockUrl);
        p.add("app.payments.timeout", () -> real ? "15s" : "1s");
    }

    static void startMock() throws Exception {
        var builder =
                new ProcessBuilder("python3", "../payments/mock/server.py")
                        .redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().put("PORT", "0");
        mock = builder.start();
        String port = new BufferedReader(new InputStreamReader(mock.getInputStream())).readLine();
        mockUrl = "http://127.0.0.1:" + Integer.parseInt(port);
    }

    @AfterAll
    static void shutdown() {
        if (mock != null) mock.destroy();
        qdrant.stop();
        redis.stop();
        mongo.stop();
        postgres.stop();
    }

    @BeforeEach
    void login() throws Exception {
        database.remove(
                new org.springframework.data.mongodb.core.query.Query(), "ai_subscriptions");
        reset(ai);
        when(ai.getEmbedding(anyString())).thenReturn(List.of(1.0f, 0.0f, 0.0f));
        jdbc.update(
                "update jobfinder.employers set password_hash=? where id=1",
                BCrypt.hashpw("payment-password", BCrypt.gensalt()));
        token =
                request(
                                "POST",
                                "/api/v1/auth/employer/login",
                                null,
                                Map.of(
                                        "email",
                                        "employer@example.com",
                                        "password",
                                        "payment-password"),
                                200)
                        .path("accessToken")
                        .asText();
    }

    @Test
    void createsPaymentThroughApplicationAndReadsSamePaymentFromProvider() throws Exception {
        String requestId = UUID.randomUUID().toString();
        var created = create(requestId);
        assertEquals("pending", created.path("status").asText());
        assertEquals("199.00", created.path("amount").asText());
        assertTrue(created.path("confirmationUrl").asText().startsWith("http"));
        var repeated = create(requestId);
        assertEquals(created.path("id"), repeated.path("id"));
        assertEquals(
                "pending",
                request("GET", "/api/v1/payments/" + created.path("id").asText(), token, null, 200)
                        .path("status")
                        .asText());
        assertNotNull(store.get(created.path("id").asText()).getProviderId());
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void paidPromotionSurvivesDuplicateNotificationsAndForgedNotificationCannotActivateIt()
            throws Exception {
        var created = create(UUID.randomUUID().toString());
        String id = created.path("id").asText();
        String providerId = store.get(id).getProviderId();
        var notification = Map.of("event", "payment.succeeded", "object", Map.of("id", providerId));
        request("POST", "/api/v1/payments/notifications", null, notification, 200);
        assertEquals("pending", store.get(id).getStatus());
        request(
                "POST",
                mockUrl + "/checkout/" + providerId + "?outcome=succeeded",
                null,
                null,
                303);
        request("POST", "/api/v1/payments/notifications", null, notification, 200);
        var until = store.get(id).getPromotedUntil();
        assertNotNull(until);
        request("POST", "/api/v1/payments/notifications", null, notification, 200);
        assertEquals(until, store.get(id).getPromotedUntil());
        assertTrue(request("GET", "/api/v1/payments/promotions?ids=1", null, null, 200).has("1"));
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void declinedPaymentDoesNotGrantPromotion() throws Exception {
        var created = create(UUID.randomUUID().toString());
        String id = created.path("id").asText();
        request(
                "POST",
                mockUrl + "/checkout/" + store.get(id).getProviderId() + "?outcome=canceled",
                null,
                null,
                303);
        assertEquals(
                "canceled",
                request("GET", "/api/v1/payments/" + id, token, null, 200).path("status").asText());
        assertNull(store.get(id).getPromotedUntil());
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void concurrentRequestsCreateOnlyOneProviderPayment() throws Exception {
        String key = UUID.randomUUID().toString();
        int before =
                request("GET", mockUrl + "/__admin/stats", null, null, 200)
                        .path("payments")
                        .asInt();
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = new ArrayList<Future<JsonNode>>();
            for (int i = 0; i < 4; i++) futures.add(executor.submit(() -> create(key)));
            var ids = new HashSet<String>();
            for (var future : futures)
                ids.add(future.get(30, TimeUnit.SECONDS).path("id").asText());
            assertEquals(1, ids.size());
            assertEquals(
                    before + 1,
                    request("GET", mockUrl + "/__admin/stats", null, null, 200)
                            .path("payments")
                            .asInt());
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void providerFailureAndTimeoutAreReportedAndCanBeRetried() throws Exception {
        var body = Map.of("vacancyId", 1, "requestId", UUID.randomUUID().toString());
        try {
            request("POST", mockUrl + "/__admin/config", null, Map.of("status", 429), 200);
            request("POST", "/api/v1/payments", token, body, 503);
            request("POST", mockUrl + "/__admin/config", null, Map.of("delay", 2), 200);
            request("POST", "/api/v1/payments", token, body, 504);
        } finally {
            request("POST", mockUrl + "/__admin/config", null, Map.of(), 200);
        }
        assertEquals(
                "pending",
                request("POST", "/api/v1/payments", token, body, 200).path("status").asText());
    }

    @Test
    void anonymousCannotCreateOrReadPayment() throws Exception {
        request(
                "POST",
                "/api/v1/payments",
                null,
                Map.of("vacancyId", 1, "requestId", UUID.randomUUID().toString()),
                403);
        request("GET", "/api/v1/payments/" + UUID.randomUUID(), null, null, 403);
    }

    @Test
    void cannotPayForAnotherEmployersVacancy() throws Exception {
        jdbc.update(
                "insert into jobfinder.employers(id,name,email,password_hash,address,location_id)"
                    + " values(9999,'Other employer','other-payment@example.test','hash','Test',1)"
                    + " on conflict do nothing");
        jdbc.update(
                "insert into"
                    + " jobfinder.vacancies(id,employer_id,location_id,salary,payment_frequency,work_experience,work_format,description,publication_date,employment_type,address)"
                    + " select"
                    + " 9999,9999,location_id,salary,payment_frequency,work_experience,work_format,description,publication_date,employment_type,address"
                    + " from jobfinder.vacancies where id=1 on conflict do nothing");
        request(
                "POST",
                "/api/v1/payments",
                token,
                Map.of("vacancyId", 9999, "requestId", UUID.randomUUID().toString()),
                403);
    }

    @Test
    void subscriptionPurchaseRequiresEmployerAccount() throws Exception {
        request("GET", "/api/v1/payments/subscription", null, null, 403);
        request(
                "POST",
                "/api/v1/payments/subscription",
                null,
                Map.of("requestId", UUID.randomUUID().toString()),
                403);
        assertEquals(
                "499.00",
                request("GET", "/api/v2/payments/subscription/offer", null, null, 200)
                        .path("amount")
                        .asText());
        jdbc.update(
                "update jobfinder.applicants set password_hash=? where id=1",
                BCrypt.hashpw("payment-password", BCrypt.gensalt()));
        String email =
                jdbc.queryForObject(
                        "select email from jobfinder.applicants where id=1", String.class);
        String applicant =
                request(
                                "POST",
                                "/api/v1/auth/applicant/login",
                                null,
                                Map.of("email", email, "password", "payment-password"),
                                200)
                        .path("accessToken")
                        .asText();
        request("GET", "/api/v1/payments/subscription", applicant, null, 403);
        request(
                "POST",
                "/api/v1/payments/subscription",
                applicant,
                Map.of("requestId", UUID.randomUUID().toString()),
                403);
    }

    @Test
    void subscriptionCheckoutUsesServerPriceAndRequestKey() throws Exception {
        String key = UUID.randomUUID().toString();
        var created = subscribe(key);
        assertEquals("499.00", created.path("amount").asText());
        assertEquals("AI_SUBSCRIPTION", created.path("product").asText());
        assertEquals("pending", created.path("status").asText());
        assertEquals(created.path("id"), subscribe(key).path("id"));
        assertFalse(subscription().path("active").asBoolean());
        verifyNoInteractions(ai);
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void paidSubscriptionUnlocksRestAndGraphqlAndExpiryClosesAccess() throws Exception {
        deniedMatching();
        var created = subscribe(UUID.randomUUID().toString());
        deniedMatching();
        String id = created.path("id").asText();
        complete(created, "succeeded");
        request("GET", "/api/v1/payments/" + id, token, null, 200);
        var active = subscription();
        assertTrue(active.path("active").asBoolean());
        var until = java.time.Instant.parse(active.path("activeUntil").asText());
        assertTrue(until.isAfter(java.time.Instant.now().plusSeconds(29 * 86400L)));
        request("GET", "/api/v1/matching/vacancies/1/candidates", token, null, 200);
        request("GET", "/api/v2/matching/vacancies/1/candidates", token, null, 200);
        assertTrue(graphqlMatching().path("data").path("matchingCandidates").isArray());
        jdbc.update(
                "insert into"
                    + " jobfinder.vacancies(id,employer_id,location_id,salary,payment_frequency,work_experience,work_format,description,publication_date,employment_type,address)"
                    + " select"
                    + " 8888,1,location_id,salary,payment_frequency,work_experience,work_format,description,publication_date,employment_type,address"
                    + " from jobfinder.vacancies where id=1 on conflict do nothing");
        request("GET", "/api/v1/matching/vacancies/8888/candidates", token, null, 200);
        verify(ai, times(4)).getEmbedding(anyString());
        database.updateFirst(
                org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("_id").is(1L)),
                new org.springframework.data.mongodb.core.query.Update()
                        .set(
                                "activeUntil",
                                java.util.Date.from(java.time.Instant.now().minusSeconds(1))),
                "ai_subscriptions");
        request("GET", "/api/v1/payments/" + id, token, null, 200);
        clearInvocations(ai);
        deniedMatching();
        assertFalse(subscription().path("active").asBoolean());
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void concurrentRenewalsAddEachPurchasedPeriodExactlyOnce() throws Exception {
        var first = subscribe(UUID.randomUUID().toString());
        complete(first, "succeeded");
        String firstId = first.path("id").asText();
        request("GET", "/api/v1/payments/" + firstId, token, null, 200);
        var until = java.time.Instant.parse(subscription().path("activeUntil").asText());
        var second = subscribe(UUID.randomUUID().toString());
        var third = subscribe(UUID.randomUUID().toString());
        complete(second, "succeeded");
        complete(third, "succeeded");
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = new ArrayList<Future<?>>();
            for (var payment : List.of(first, second, third, second)) {
                futures.add(
                        executor.submit(
                                () -> {
                                    String providerId =
                                            store.get(payment.path("id").asText()).getProviderId();
                                    return request(
                                            "POST",
                                            "/api/v1/payments/notifications",
                                            null,
                                            Map.of("object", Map.of("id", providerId)),
                                            200);
                                }));
            }
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        }
        assertEquals(
                until.plusSeconds(60 * 86400L),
                java.time.Instant.parse(subscription().path("activeUntil").asText()));
        assertNull(store.get(firstId).getPromotedUntil());
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void canceledSubscriptionAndOtherEmployersSubscriptionDoNotGrantAccess() throws Exception {
        var payment = subscribe(UUID.randomUUID().toString());
        complete(payment, "canceled");
        request("GET", "/api/v1/payments/" + payment.path("id").asText(), token, null, 200);
        var another = new PromotionPayment();
        another.setId(UUID.randomUUID().toString());
        another.setEmployerId(9999);
        another.setProduct(PaymentProduct.AI_SUBSCRIPTION);
        another.setStatus("succeeded");
        another.setDays(30);
        subscriptions.activate(another);
        assertTrue(subscriptions.status(9999).active());
        deniedMatching();
    }

    @Test
    @EnabledIfSystemProperty(named = "payments.real", matches = "false")
    void expiredSubscriptionRenewsFromPaymentTime() throws Exception {
        database.insert(
                new org.bson.Document("_id", 1L)
                        .append(
                                "activeUntil",
                                java.util.Date.from(java.time.Instant.now().minusSeconds(86400)))
                        .append("payments", List.of()),
                "ai_subscriptions");
        var payment = subscribe(UUID.randomUUID().toString());
        complete(payment, "succeeded");
        var before = java.time.Instant.now();
        request("GET", "/api/v1/payments/" + payment.path("id").asText(), token, null, 200);
        var until = java.time.Instant.parse(subscription().path("activeUntil").asText());
        assertFalse(until.isBefore(before.plusSeconds(30 * 86400L).minusMillis(1)));
        assertFalse(until.isAfter(java.time.Instant.now().plusSeconds(30 * 86400L)));
    }

    void deniedMatching() throws Exception {
        request("GET", "/api/v1/matching/vacancies/1/candidates", token, null, 402);
        request("GET", "/api/v2/matching/vacancies/1/candidates", token, null, 402);
        assertEquals(
                "SUBSCRIPTION_REQUIRED",
                graphqlMatching().path("errors").get(0).path("extensions").path("code").asText());
        verifyNoInteractions(ai);
    }

    JsonNode graphqlMatching() throws Exception {
        return request(
                "POST",
                "/api/v2",
                token,
                Map.of(
                        "query",
                        "query Matching { matchingCandidates(vacancyId: \"1\", limit: 1) { id score"
                                + " } }",
                        "operationName",
                        "Matching",
                        "variables",
                        Map.of()),
                200);
    }

    JsonNode subscription() throws Exception {
        return request("GET", "/api/v1/payments/subscription", token, null, 200);
    }

    JsonNode subscribe(String key) throws Exception {
        return request(
                "POST", "/api/v1/payments/subscription", token, Map.of("requestId", key), 200);
    }

    void complete(JsonNode payment, String outcome) throws Exception {
        String providerId = store.get(payment.path("id").asText()).getProviderId();
        request(
                "POST",
                mockUrl + "/checkout/" + providerId + "?outcome=" + outcome,
                null,
                null,
                303);
    }

    JsonNode create(String key) throws Exception {
        return request(
                "POST", "/api/v1/payments", token, Map.of("vacancyId", 1, "requestId", key), 200);
    }

    JsonNode request(String method, String path, String auth, Object body, int status)
            throws Exception {
        var builder =
                HttpRequest.newBuilder(
                                URI.create(
                                        path.startsWith("http")
                                                ? path
                                                : "http://localhost:" + port + path))
                        .timeout(Duration.ofSeconds(30));
        if (auth != null) builder.header("Authorization", "Bearer " + auth);
        if (body != null) builder.header("Content-Type", "application/json");
        var response =
                http.send(
                        builder.method(
                                        method,
                                        body == null
                                                ? HttpRequest.BodyPublishers.noBody()
                                                : HttpRequest.BodyPublishers.ofString(
                                                        json.writeValueAsString(body)))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), method + " " + path + " " + response.body());
        if (response.body().isBlank()) return json.nullNode();
        return json.readTree(response.body());
    }
}
