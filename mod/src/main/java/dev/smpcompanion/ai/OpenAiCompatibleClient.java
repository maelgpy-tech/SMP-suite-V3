package dev.smpcompanion.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.smpcompanion.config.AppConfig;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Endpoint {@code POST {baseUrl}/chat/completions} : OpenAI, Ollama, LM Studio, OpenRouter, vLLM... */
public final class OpenAiCompatibleClient implements LlmClient {

    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private final AppConfig.Ai cfg;
    private final String apiKey;

    public OpenAiCompatibleClient(AppConfig.Ai cfg, String apiKey) {
        this.cfg = cfg;
        this.apiKey = apiKey == null ? "" : apiKey;
    }

    @Override
    public CompletableFuture<String> complete(String systemPrompt, String userMessage) {
        JsonArray messages = new JsonArray();
        messages.add(message("system", systemPrompt));
        messages.add(message("user", userMessage));

        JsonObject body = new JsonObject();
        body.addProperty("model", cfg.model);
        body.add("messages", messages);
        body.addProperty("temperature", cfg.temperature);
        body.addProperty(cfg.maxTokensField, cfg.maxTokens);

        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(trimSlash(cfg.baseUrl) + "/chat/completions"))
                .timeout(Duration.ofSeconds(cfg.timeoutSeconds))
                .header("Content-Type", "application/json");
        if (!apiKey.isBlank()) rb.header("Authorization", "Bearer " + apiKey);

        return HTTP.sendAsync(rb.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body))).build(),
                        HttpResponse.BodyHandlers.ofString())
                .thenApply(OpenAiCompatibleClient::extract);
    }

    private static String extract(HttpResponse<String> r) {
        if (r.statusCode() / 100 != 2) {
            // On tronque le corps et on n'y inclut jamais la requête (donc jamais la clé).
            throw new CompletionException(new IOException("HTTP " + r.statusCode() + " : " + abbreviate(r.body())));
        }
        try {
            return JsonParser.parseString(r.body()).getAsJsonObject()
                    .getAsJsonArray("choices").get(0).getAsJsonObject()
                    .getAsJsonObject("message").get("content").getAsString();
        } catch (RuntimeException e) {
            throw new CompletionException(new IOException("Réponse inattendue : " + abbreviate(r.body())));
        }
    }

    private static JsonObject message(String role, String content) {
        JsonObject o = new JsonObject();
        o.addProperty("role", role);
        o.addProperty("content", content);
        return o;
    }

    static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
