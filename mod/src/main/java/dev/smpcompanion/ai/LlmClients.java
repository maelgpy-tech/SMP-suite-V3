package dev.smpcompanion.ai;

import dev.smpcompanion.config.AppConfig;

import java.util.Optional;
import java.util.function.Consumer;

/** Fabrique : choisit l'implémentation selon {@code ai.provider} et vérifie que la clé est disponible. */
public final class LlmClients {

    private LlmClients() { }

    /** @return le client, ou vide (avec un message dans {@code warn}) si la configuration est inutilisable. */
    public static Optional<LlmClient> create(AppConfig.Ai ai, Consumer<String> warn) {
        Optional<String> key = ApiKeyResolver.resolve(ai);
        String provider = ai.provider == null ? "" : ai.provider.toLowerCase();

        switch (provider) {
            case "anthropic" -> {
                if (key.isEmpty()) {
                    warn.accept("Pas de clé API (variable " + ai.apiKeyEnv + ") pour Anthropic : IA inactive.");
                    return Optional.empty();
                }
                return Optional.of(new AnthropicClient(ai, key.get()));
            }
            case "openai_compatible" -> {
                if (key.isEmpty() && !ApiKeyResolver.isLoopback(ai.baseUrl)) {
                    warn.accept("Pas de clé API (variable " + ai.apiKeyEnv + ") pour " + ai.baseUrl + " : IA inactive.");
                    return Optional.empty();
                }
                return Optional.of(new OpenAiCompatibleClient(ai, key.orElse("")));
            }
            default -> {
                warn.accept("Provider inconnu : « " + ai.provider + " » (openai_compatible ou anthropic).");
                return Optional.empty();
            }
        }
    }
}
