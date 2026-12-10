package dev.smpcompanion.platform;

import com.mojang.blaze3d.platform.InputConstants;
import dev.smpcompanion.ai.AiOrchestrator;
import dev.smpcompanion.config.AppConfig;
import dev.smpcompanion.config.ConfigManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Point d'entrée client : assemble config, IA, radar et assistant de déplacement.
 *
 * <p>Tout ce qui touche à l'API Minecraft/Fabric est dans le package {@code platform} ; les autres
 * packages sont du Java pur testé unitairement. Les passages à vérifier à la première compilation
 * contre 26.3 sont marqués {@code VERIFY(26.3)}.
 */
public final class SmpCompanionClient implements ClientModInitializer {

    public static final String MOD_ID = "smpcompanion";
    private static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    private ConfigManager configManager;
    private AiOrchestrator ai;
    private RadarService radar;
    private NavController nav;
    private int tick;

    @Override
    public void onInitializeClient() {
        configManager = new ConfigManager(FabricLoader.getInstance().getConfigDir().resolve("smpcompanion.json"),
                LOG::warn);
        configManager.writeDefaultIfMissing();
        configManager.reloadIfChanged();

        java.util.function.Supplier<AppConfig> cfg = configManager::get;
        ai = new AiOrchestrator(cfg, new ChatBridge(cfg), LOG::info);
        radar = new RadarService(cfg);
        nav = new NavController(cfg, msg -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal("§7[SMP] §f" + msg));
        });

        // --- Chat : messages système (Paper/plugins, /msg Spigot...) et chat de joueurs (vanilla signé).
        // VERIFY(26.3) : signatures des callbacks GAME / CHAT de ClientReceiveMessageEvents.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) ChatBridge.onMessage(ai, message);
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, received) ->
                ChatBridge.onMessage(ai, message));

        // --- Touches. VERIFY(26.3) : KeyMapping.Category.register(Identifier) et constructeur à 4 arguments (docs Fabric 26.2).
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        KeyMapping toggleRadar = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.smpcompanion.toggle_radar", InputConstants.KEY_R, category));
        KeyMapping clearMemory = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.smpcompanion.clear_memory", InputConstants.UNKNOWN.getValue(), category));

        // --- Tick : rechargement à chaud de la config, radar, assistant de déplacement.
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (++tick % 40 == 0 && configManager.reloadIfChanged()) {
                LOG.info("Configuration rechargée.");
            }
            while (toggleRadar.consumeClick()) {
                boolean on = radar.toggle();
                if (mc.player != null) mc.player.sendOverlayMessage(
                        net.minecraft.network.chat.Component.literal("[SMP] Radar " + (on ? "affiché" : "masqué")));
            }
            while (clearMemory.consumeClick()) ai.clearMemory();
            radar.tick(mc);
            nav.tick(mc);
        });

        // --- HUD. VERIFY(26.3) : le nom de la méthode de dessin du texte sur GuiGraphicsExtractor.
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(MOD_ID, "radar"), this::renderRadar);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                ModCommands.register(dispatcher, nav, radar, ai));
    }

    private void renderRadar(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        AppConfig.Radar cfg = configManager.get().radar;
        int y = cfg.hudY;
        for (String line : radar.hudLines()) {
            graphics.text(mc.font, line, cfg.hudX, y, 0xFFFFFFFF, true);
            y += mc.font.lineHeight + 1;
        }
    }
}
