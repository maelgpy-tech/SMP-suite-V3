package dev.smpcompanion.ai;

import java.util.concurrent.CompletableFuture;

/** Abstraction d'un fournisseur de LLM. Les implémentations ne bloquent jamais le thread appelant. */
public interface LlmClient {
    CompletableFuture<String> complete(String systemPrompt, String userMessage);
}
