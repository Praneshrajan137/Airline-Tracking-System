package com.airlinetracker.flightdata.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Edge proxy routing summary, SHA-256 evidence receipts, and SSE streams to the verifier service. */
@RestController
@RequestMapping("/api/v1/flight")
public class SummaryEdgeProxyController {
    private final RestClient restClient;
    private final HttpClient streamClient;
    private final String summaryBaseUrl;

    public SummaryEdgeProxyController(
            @Value("${summary.service.base-url:http://localhost:8082}") String summaryBaseUrl) {
        this.summaryBaseUrl = summaryBaseUrl.replaceAll("/+$", "");
        this.restClient = RestClient.builder().baseUrl(this.summaryBaseUrl).build();
        this.streamClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    @GetMapping("/{ident}/summary")
    public ResponseEntity<byte[]> proxyLegacySummary(@PathVariable String ident) {
        return forwardGet("/api/v1/flight/" + encode(ident) + "/summary");
    }

    @GetMapping("/{ident}/summary/{faFlightId}")
    public ResponseEntity<byte[]> proxyInstanceSummary(
            @PathVariable String ident,
            @PathVariable String faFlightId,
            @RequestParam(required = false) Long afterSeq) {
        String suffix = afterSeq != null ? "?afterSeq=" + afterSeq : "";
        return forwardGet("/api/v1/flight/" + encode(ident) + "/summary/" + encode(faFlightId) + suffix);
    }

    @GetMapping("/{ident}/evidence/{faFlightId}")
    public ResponseEntity<byte[]> proxyEvidenceReceipt(@PathVariable String ident, @PathVariable String faFlightId) {
        return forwardGet("/api/v1/flight/" + encode(ident) + "/evidence/" + encode(faFlightId));
    }

    @GetMapping("/{ident}/evidence/{faFlightId}/history")
    public ResponseEntity<byte[]> proxyEvidenceHistory(@PathVariable String ident, @PathVariable String faFlightId) {
        return forwardGet("/api/v1/flight/" + encode(ident) + "/evidence/" + encode(faFlightId) + "/history");
    }

    @GetMapping(value = "/{ident}/evidence/{faFlightId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> streamEvidence(
            @PathVariable String ident,
            @PathVariable String faFlightId,
            @RequestParam(required = false) Long afterSeq) {
        String suffix = afterSeq != null ? "?afterSeq=" + afterSeq : "";
        String target = summaryBaseUrl + "/api/v1/flight/" + encode(ident) + "/evidence/" + encode(faFlightId) + "/stream" + suffix;
        StreamingResponseBody body = outputStream -> {
            HttpRequest request = HttpRequest.newBuilder(URI.create(target))
                    .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
                    .timeout(Duration.ofSeconds(35))
                    .GET()
                    .build();
            try {
                HttpResponse<InputStream> response = streamClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    byte[] buffer = new byte[1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, read);
                        outputStream.flush();
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // Client disconnected or upstream closed stream
            }
        };
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(body);
    }

    private ResponseEntity<byte[]> forwardGet(String path) {
        try {
            ResponseEntity<byte[]> upstream = restClient.get()
                    .uri(path)
                    .retrieve()
                    .toEntity(byte[].class);
            return ResponseEntity.status(upstream.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(upstream.getBody());
        } catch (HttpStatusCodeException exception) {
            return ResponseEntity.status(exception.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(exception.getResponseBodyAsByteArray());
        } catch (Exception exception) {
            return ResponseEntity.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"status\":503,\"error\":\"Summary service unavailable\",\"message\":\"The verification service is temporarily unavailable.\"}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String encode(String segment) {
        return UriUtils.encodePathSegment(segment, StandardCharsets.UTF_8);
    }
}
