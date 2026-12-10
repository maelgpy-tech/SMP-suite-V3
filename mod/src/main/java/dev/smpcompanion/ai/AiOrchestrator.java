package dev.smpcompanion.ai;

import dev.smpcompanion.chat.ChatParser;
import dev.smpcompanion.config.AppConfig;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Chef d'orchestre : ligne de chat → parseur → mémoire → politique → délai simulé → LLM → nettoyage → envoi.
 *
 * <p>Aucune dépendance à Minecraft : l'envoi passe par l'interface {@link Sink}, implémentée par la
 * couche Fabric (qui renvoie l'appel sur le thread client).
 */
public final class AiOrchestrator implements AutoCloseable {

    /** Envoi dans le jeu. Appelé depuis un thread d'arrière-plan : l'implémentation doit changer de thread. */
    public interface Sink {
        void sendPublic(String text);
        void sendPrivate(String player, String text);
    }

    private static final Pattern PLAYER_NAME = Pattern.compile("^\\w{1,16}$");

    private final Supplier<AppConfig> config;
    private final Sink sink;
    private final Consumer<String> log;
    private final ConversationMemory memory = new ConversationMemory();
    private final ReplyPolicy policy = new ReplyPolicy();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "smpcompanion-ai");
        t.setDaemon(true);
        return t;
    });

    // Caches reconstruits uniquement quand la config change (nouvelle instance après un rechargement).
    private AppConfig parserFor;
    private ChatParser parser;
    private AppConfig clientFor;
    private LlmClient client;

    public AiOrchestrator(Supplier<AppConfig> config, Sink sink, Consumer<String> log) {
        this.config = config;
        this.sink = sink;
        this.log = log;
    }

    public void clearMemory() {
        memory.clear();
    }

    /** Point d'entrée : une ligne de chat reçue (texte brut), et le pseudo du joueur local. */
    public void onChatLine(String raw, String selfName) {
        AppConfig cfg = config.get();
        if (cfg.chatPatterns.logRawMessages) log.accept("[chat brut] " + raw);

        Optional<ChatParser.Parsed> parsed = parser(cfg).parse(raw, selfName);
        if (parsed.isEmpty()) return;
        ChatParser.Parsed msg = parsed.get();

        boolean isPrivate = msg.kind() == ChatParser.Kind.PRIVATE_IN;
        if (cfg.memory.enabled) {
            memory.add(new ConversationMemory.Entry(msg.sender(), msg.text(), isPrivate ? msg.sender() : null),
                    cfg.memory.maxMessages);
        }

        ReplyPolicy.Decision d = policy.decide(msg, cfg, System.currentTimeMillis(), ThreadLocalRandom.current().nextDouble());
        if (!d.reply()) {
            if (cfg.chatPatterns.logRawMessages) log.accept("[ia] pas de réponse à " + msg.sender() + " : " + d.reason());
            return;
        }

        int min = cfg.triggers.reactionDelayMinMs;
        int max = cfg.triggers.reactionDelayMaxMs;
        long delay = max > min ? ThreadLocalRandom.current().nextLong(min, max + 1L) : min;
        scheduler.schedule(() -> respond(cfg, msg, d), delay, TimeUnit.MILLISECONDS);
    }

    private void respond(AppConfig cfg, ChatParser.Parsed msg, ReplyPolicy.Decision d) {
        LlmClient llm = client(cfg);
        if (llm == null) return;

        String peer = d.viaPrivate() ? msg.sender() : null;
        List<ConversationMemory.Entry> context = cfg.memory.enabled ? memory.snapshotFor(peer) : List.of();
        String system = PromptBuilder.system(cfg);
        String user = PromptBuilder.user(context, msg.sender(), d.cleanedText(), d.viaPrivate());

        llm.complete(system, user).whenComplete((text, err) -> {
            if (err != null) {
                Throwable root = err.getCause() != null ? err.getCause() : err;
                log.accept("Erreur LLM : " + root.getMessage());
                return;
            }
            String prefix = cfg.persona.prefixReplies ? cfg.persona.replyPrefix : "";
            Optional<String> out = ReplySanitizer.clean(text, cfg.persona.maxReplyChars, prefix);
            if (out.isEmpty()) return;

            if (d.viaPrivate()) {
                if (!PLAYER_NAME.matcher(msg.sender()).matches()) return; // jamais de nom douteux dans une commande
                sink.sendPrivate(msg.sender(), out.get());
            } else {
                sink.sendPublic(out.get());
            }
            if (cfg.memory.enabled) {
                memory.add(new ConversationMemory.Entry(cfg.persona.botName,
                        out.get().substring(prefix.length()), peer), cfg.memory.maxMessages);
            }
        });
    }

    private synchronized ChatParser parser(AppConfig cfg) {
        if (parserFor != cfg) {
            parser = new ChatParser(cfg.chatPatterns);
            parserFor = cfg;
            parser.errors().forEach(e -> log.accept("[regex] " + e));
        }
        return parser;
    }

    private synchronized LlmClient client(AppConfig cfg) {
        if (clientFor != cfg) {
            client = LlmClients.create(cfg.ai, log).orElse(null);
            clientFor = cfg;
        }
        return client;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
