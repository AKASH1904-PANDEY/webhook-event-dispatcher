package com.webhookdispatcher.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import com.webhookdispatcher.config.DispatcherProperties;
import com.webhookdispatcher.entity.DeliveryStatus;
import com.webhookdispatcher.service.SignatureService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JdkWebhookHttpClientTest {

    private HttpServer server;
    private String baseUrl;
    private JdkWebhookHttpClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        DispatcherProperties properties = new DispatcherProperties();
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setReadTimeout(Duration.ofMillis(300));
        properties.setMaxResponseBodyLength(64);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        client = new JdkWebhookHttpClient(httpClient, properties);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsSignedJsonPayloadWithWebhookHeadersOn2xxSuccess() {
        AtomicReference<Headers> capturedHeaders = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        server.createContext("/ok", exchange -> {
            capturedHeaders.set(exchange.getRequestHeaders());
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] responseBytes = "{\"received\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, responseBytes.length);
            exchange.getResponseBody().write(responseBytes);
            exchange.close();
        });

        UUID eventId = UUID.randomUUID();
        String payload = "{\"orderId\":42}";
        DeliveryResult result = client.deliver(
                baseUrl + "/ok",
                payload,
                "sha256=abc123",
                "order.created",
                eventId,
                2
        );

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.status()).isEqualTo(DeliveryStatus.SUCCESS);
        assertThat(result.httpStatusCode()).isEqualTo(200);
        assertThat(result.responseBody()).isEqualTo("{\"received\":true}");
        assertThat(capturedBody.get()).isEqualTo(payload);

        Headers headers = capturedHeaders.get();
        assertThat(headers.getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(headers.getFirst(SignatureService.SIGNATURE_HEADER)).isEqualTo("sha256=abc123");
        assertThat(headers.getFirst(JdkWebhookHttpClient.EVENT_TYPE_HEADER)).isEqualTo("order.created");
        assertThat(headers.getFirst(JdkWebhookHttpClient.EVENT_ID_HEADER)).isEqualTo(eventId.toString());
        assertThat(headers.getFirst(JdkWebhookHttpClient.DELIVERY_ATTEMPT_HEADER)).isEqualTo("2");
    }

    @Test
    void marksNon2xxResponseAsFailureAndTruncatesOversizedBody() {
        String longBody = "X".repeat(200);
        server.createContext("/fail", exchange -> {
            byte[] responseBytes = longBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, responseBytes.length);
            exchange.getResponseBody().write(responseBytes);
            exchange.close();
        });

        DeliveryResult result = client.deliver(
                baseUrl + "/fail",
                "{}",
                "sha256=abc",
                "order.failed",
                UUID.randomUUID(),
                1
        );

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(DeliveryStatus.FAILURE);
        assertThat(result.httpStatusCode()).isEqualTo(500);
        assertThat(result.errorMessage()).isEqualTo("HTTP 500");
        assertThat(result.responseBody()).hasSize(64);
    }

    @Test
    void marksSlowEndpointAsTimeout() {
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(800L);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });

        DeliveryResult result = client.deliver(
                baseUrl + "/slow",
                "{}",
                "sha256=abc",
                "order.slow",
                UUID.randomUUID(),
                1
        );

        assertThat(result.status()).isEqualTo(DeliveryStatus.TIMEOUT);
        assertThat(result.httpStatusCode()).isNull();
        assertThat(result.errorMessage()).contains("timed out");
    }
}
