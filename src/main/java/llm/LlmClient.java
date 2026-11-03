package llm;

//Salje poruke lokalnom serveru (OpenAI-kompatibilan /v1/chat/completions koji ima llama.cpp server) i vraca tekst
//odgovora. Odgovor se ogranicava JSON semom (response_format: json_schema) - llama.cpp tada generise SAMO ispravan
//JSON po toj semi. Qwen3 "razmisljanje" se iskljucuje (enable_thinking=false), jer ovde treba samo komanda.
//made by: @seemovitch

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LlmClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Duration timeout;

    public LlmClient(Duration timeout) {
        this.timeout = timeout;
    }

    public String chat(String baseUrl, String system, String user, Map<String, Object> schema) throws IOException {
        return chat(baseUrl, system, user, schema, 400);
    }

    // maxTokens: duzina odgovora (komanda ~60, sazetak dokumenta ~700)
    public String chat(String baseUrl, String system, String user, Map<String, Object> schema, int maxTokens) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        String model = System.getProperty("papirco.llm.model", System.getenv().getOrDefault("PAPIRCO_LLM_MODEL", "papirco"));
        body.put("model", model);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));
        body.put("temperature", 0);
        body.put("max_tokens", maxTokens);
        if (schema != null) {
            body.put("response_format", Map.of("type", "json_schema",
                    "json_schema", Map.of("name", "komanda", "strict", true, "schema", schema)));
        }
        body.put("chat_template_kwargs", Map.of("enable_thinking", false));

        String url = baseUrl.endsWith("/v1") ? baseUrl + "/chat/completions" : baseUrl + "/v1/chat/completions";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("prekinut razgovor sa modelom", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("model je vratio grešku " + response.statusCode() + ": " + shorten(response.body()));
        }
        try {
            Map<String, Object> json = Json.asMap(Json.parse(response.body()));
            Map<String, Object> message = Json.asMap(Json.asMap(Json.asList(json.get("choices")).get(0)).get("message"));
            String content = String.valueOf(message.get("content"));
            // ako model ipak "razmisli" naglas, to nije deo odgovora
            return content.replaceAll("(?s)<think>.*?</think>", "").trim();
        } catch (RuntimeException e) {
            throw new IOException("neočekivan odgovor modela: " + shorten(response.body()), e);
        }
    }

    private static String shorten(String s) {
        return s == null ? "" : s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
