package com.ofdun.jobfinder.services.matching;

import com.fasterxml.jackson.databind.*;
import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.services.runtime.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

final class CandidateIndex {
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String qdrant = Environment.get("QDRANT_URL", "http://qdrant:6333");
    private final String collection = Environment.get("QDRANT_COLLECTION", "job-finder");

    private JsonNode request(String method, String uri, Object body, int seconds) throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create(uri))
                        .timeout(Duration.ofSeconds(seconds))
                        .header("Content-Type", "application/json")
                        .header("traceparent", Telemetry.parent());
        request.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300)
            throw new IllegalStateException("Index dependency HTTP " + response.statusCode());
        return json.readTree(response.body());
    }

    private JsonNode embedding(String text) throws Exception {
        var response =
                request(
                        "POST",
                        Environment.get("OLLAMA_URL", "http://ollama:11434") + "/api/embed",
                        Map.of(
                                "model",
                                Environment.get("OLLAMA_MODEL", "mxbai-embed-large"),
                                "input",
                                text),
                        20);
        var embeddings = response.path("embeddings");
        if (!embeddings.isArray() || embeddings.isEmpty())
            throw new IllegalStateException("Embedding response is empty");
        return embeddings.get(0);
    }

    void apply(ResumeChanged event) throws Exception {
        RpcCalls.writable();
        if (event.getDeleted()) {
            request(
                    "POST",
                    qdrant + "/collections/" + collection + "/points/delete?wait=true",
                    Map.of("points", List.of(event.getResumeId())),
                    5);
        } else {
            var vector = embedding(event.getText());
            var probe =
                    http.send(
                            HttpRequest.newBuilder(
                                            URI.create(qdrant + "/collections/" + collection))
                                    .timeout(Duration.ofSeconds(3))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.discarding());
            if (probe.statusCode() == 404)
                request(
                        "PUT",
                        qdrant + "/collections/" + collection,
                        Map.of("vectors", Map.of("size", vector.size(), "distance", "Cosine")),
                        5);
            request(
                    "PUT",
                    qdrant + "/collections/" + collection + "/points?wait=true",
                    Map.of("points", List.of(Map.of("id", event.getResumeId(), "vector", vector))),
                    5);
        }
    }

    MatchResults find(MatchQuery query) throws Exception {
        if (query.getVacancyId() <= 0
                || query.getLimit() < 1
                || query.getLimit() > 100
                || query.getVacancyText().isBlank())
            throw new IllegalArgumentException("Invalid matching query");
        var result =
                request(
                        "POST",
                        qdrant + "/collections/" + collection + "/points/search",
                        Map.of(
                                "vector",
                                embedding(query.getVacancyText()),
                                "limit",
                                query.getLimit()),
                        5);
        var response = MatchResults.newBuilder();
        for (var point : result.path("result"))
            response.addItems(
                    Match.newBuilder()
                            .setResumeId(point.path("id").asLong())
                            .setScore((float) point.path("score").asDouble()));
        return response.build();
    }
}
