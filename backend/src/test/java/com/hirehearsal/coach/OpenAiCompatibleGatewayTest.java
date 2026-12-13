package com.hirehearsal.coach;

import static org.assertj.core.api.Assertions.assertThat;

import com.hirehearsal.coach.llm.ChatMessage;
import com.hirehearsal.coach.llm.OpenAiCompatibleGateway;
import com.hirehearsal.config.HirehearsalProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Key rotation and failover against a stub provider on a local port, plus the metrics they publish. */
class OpenAiCompatibleGatewayTest {

    private static final String REPLY = """
            {"choices": [{"message": {"role": "assistant", "content": "{\\"score\\": 7}"}}]}""";

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<String> keysSeen = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void aRateLimitedKeyIsParkedAndTheNextKeyAnswers() throws IOException {
        OpenAiCompatibleGateway gateway = gateway(Map.of(
                "key-one", new Stub(429, "{}", "120"),
                "key-two", new Stub(200, REPLY, null)), "key-one", "key-two");

        assertThat(gateway.complete(prompt(), 100)).contains("{\"score\": 7}");
        assertThat(keysSeen).containsExactly("key-one", "key-two");
        assertThat(gateway.keysAvailable()).isEqualTo(1);
        assertThat(count("rate_limited")).isEqualTo(1);
        assertThat(count("success")).isEqualTo(1);
        assertThat(meters.get("hirehearsal.llm.keys.available").gauge().value()).isEqualTo(1);

        // The parked key is skipped while it cools down.
        keysSeen.clear();
        gateway.complete(prompt(), 100);
        assertThat(keysSeen).containsExactly("key-two");
    }

    @Test
    void rejectedKeysAreParkedAndTheCoachFallsBackWhenNoneAreLeft() throws IOException {
        OpenAiCompatibleGateway gateway = gateway(Map.of(
                "bad-one", new Stub(401, "{}", null),
                "bad-two", new Stub(403, "{}", null)), "bad-one", "bad-two");

        assertThat(gateway.complete(prompt(), 100)).isEmpty();
        assertThat(gateway.keysAvailable()).isZero();
        assertThat(count("key_rejected")).isEqualTo(2);

        assertThat(gateway.complete(prompt(), 100)).isEmpty();
        assertThat(meters.get("hirehearsal.llm.exhausted").counter().count()).isEqualTo(1);
    }

    @Test
    void aBadRequestIsNotRetriedOnOtherKeys() throws IOException {
        OpenAiCompatibleGateway gateway = gateway(Map.of(
                "key-one", new Stub(400, "{\"error\": \"bad model\"}", null),
                "key-two", new Stub(200, REPLY, null)), "key-one", "key-two");

        assertThat(gateway.complete(prompt(), 100)).isEmpty();
        assertThat(keysSeen).containsExactly("key-one");
        assertThat(gateway.keysAvailable()).isEqualTo(2);
        assertThat(count("request_rejected")).isEqualTo(1);
    }

    @Test
    void aProviderOutageMovesOnToTheNextKey() throws IOException {
        OpenAiCompatibleGateway gateway = gateway(Map.of(
                "key-one", new Stub(503, "{}", null),
                "key-two", new Stub(200, REPLY, null)), "key-one", "key-two");

        assertThat(gateway.complete(prompt(), 100)).isPresent();
        assertThat(count("provider_error")).isEqualTo(1);
        assertThat(gateway.keysAvailable()).isEqualTo(2);
    }

    @Test
    void anUnreachableProviderFallsBackQuietly() {
        OpenAiCompatibleGateway gateway = new OpenAiCompatibleGateway(RestClient.builder(),
                properties("http://127.0.0.1:1", "key-one"), Clock.systemUTC(), meters);

        assertThat(gateway.complete(prompt(), 100)).isEmpty();
        assertThat(count("network_error")).isEqualTo(1);
    }

    private record Stub(int status, String body, String retryAfter) {
    }

    private OpenAiCompatibleGateway gateway(Map<String, Stub> byKey, String... keys) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            String key = exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
            keysSeen.add(key);
            respond(exchange, byKey.get(key));
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new OpenAiCompatibleGateway(RestClient.builder(), properties(baseUrl, keys), Clock.systemUTC(),
                meters);
    }

    private static void respond(HttpExchange exchange, Stub stub) throws IOException {
        byte[] body = stub.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (stub.retryAfter() != null) {
            exchange.getResponseHeaders().add("Retry-After", stub.retryAfter());
        }
        exchange.sendResponseHeaders(stub.status(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static HirehearsalProperties properties(String baseUrl, String... keys) {
        return new HirehearsalProperties(
                new HirehearsalProperties.Llm(baseUrl, "test-model", List.of(keys), Duration.ofSeconds(5), 0.4, "",
                        Duration.ofSeconds(30), Duration.ofMinutes(10)),
                new HirehearsalProperties.Security("unused-secret-unused-secret-unused-0001", Duration.ofDays(7)),
                new HirehearsalProperties.Cors(List.of()),
                new HirehearsalProperties.RateLimit(false, 1, Duration.ofMinutes(1), 1, Duration.ofMinutes(1)));
    }

    private static List<ChatMessage> prompt() {
        return List.of(new ChatMessage("user", "Score this answer."));
    }

    private double count(String outcome) {
        var timer = meters.find("hirehearsal.llm.requests").tag("outcome", outcome).timer();
        return timer == null ? 0 : timer.count();
    }
}
