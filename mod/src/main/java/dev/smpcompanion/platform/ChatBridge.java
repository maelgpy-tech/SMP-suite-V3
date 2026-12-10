package dev.smpcompanion.platform;

import dev.smpcompanion.ai.AiOrchestrator;
import dev.smpcompanion.config.AppConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.function.Supplier;

/**
 * Relie le jeu à l'orchestrateur IA : écoute les messages reçus, et envoie les réponses.
 *
 * <p>Seuls deux types d'envoi existent, et uniquement vers le chat/les MP : {@code sendChat(texte)} et
 * {@code sendCommand("msg joueur texte")}. Le texte a déjà été nettoyé par {@code ReplySanitizer}
 * (jamais de « / » en tête, une seule ligne, longueur bornée) : l'IA ne peut donc pas exécuter de
 * commande arbitraire.
 *
 * <p>VERIFY(26.3) : {@code ClientPacketListener.sendChat(String)} et {@code sendCommand(String)}
 * (présents en 1.21.4, d'après Baritone), à confirmer en 26.3.
 */
final class ChatBridge implements AiOrchestrator.Sink {

    private final Supplier<AppConfig> config;

    ChatBridge(Supplier<AppConfig> config) {
        this.config = config;
    }

    /** Appelé depuis l'écouteur d'événements de chat Fabric (thread client). */
    static void onMessage(AiOrchestrator ai, net.minecraft.network.chat.Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ai.onChatLine(message.getString(), mc.getUser().getName());
    }

    @Override
    public void sendPublic(String text) {
        Minecraft.getInstance().execute(() -> {
            ClientPacketListener conn = connection();
            if (conn != null) conn.sendChat(text);
        });
    }

    @Override
    public void sendPrivate(String player, String text) {
        // Gabarit configurable (« msg {player} {text} », « w {player} {text} »...). {player} est déjà validé (\w{1,16}).
        String command = config.get().chatPatterns.sendPrivateCommand
                .replace("{player}", player).replace("{text}", text);
        Minecraft.getInstance().execute(() -> {
            ClientPacketListener conn = connection();
            if (conn != null) conn.sendCommand(command.startsWith("/") ? command.substring(1) : command);
        });
    }

    private static ClientPacketListener connection() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null ? null : mc.player.connection;
    }
}
