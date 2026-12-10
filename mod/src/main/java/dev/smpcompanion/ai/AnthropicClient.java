package dev.smpcompanion.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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

/** API Messages d'Anthropic : {@code POST {baseUrl}/v1/messages} (baseUrl = https://api.anthropic.com). */
public final class AnthropicClient implements LlmClient {

    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private final AppConfig.Ai cfg;
    private final String apiKey;

    public AnthropicClient(AppConfig.Ai cfg, String apiKey) {
        this.cfg = cfg;
        this.apiKey = apiKey;
    }

    @Override
    public CompletableFuture<String> complete(String systemPrompt, String userMessage) {
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", userMessage);
        JsonArray messages = new JsonArray();
        messages.add(user);

        JsonObject body = new JsonObject();
        body.addProperty("model", cfg.model);
        body.addProperty("max_tokens", cfg.maxTokens);
        body.addProperty("temperature", cfg.temperature);
        body.addProperty("system", systemPrompt);
        body.add("messages", messages);

        HttpRequest req = HttpRequest.newBuilder(URI.create(OpenAiCompatibleClient.trimSlash(cfg.baseUrl) + "/v1/messages"))
                .timeout(Duration.ofSeconds(cfg.timeoutSeconds))
                .header("Content-Type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                .build();

        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(AnthropicClient::extract);
    }

    private static String extract(HttpResponse<String> r) {
        if (r.statusCode() / 100 != 2) {
            throw new CompletionException(new IOException("HTTP " + r.statusCode() + " : "
                    + OpenAiCompatibleClient.abbreviate(r.body())));
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (JsonElement block : JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("content")) {
                JsonObject o = block.getAsJsonObject();
                if ("text".equals(o.get("type").getAsString())) sb.append(o.get("text").getAsString());
            }
            return sb.toString();
        } catch (RuntimeException e) {
            throw new CompletionException(new IOException("Réponse inattendue : "
                    + OpenAiCompatibleClient.abbreviate(r.body())));
        }
    }
}
