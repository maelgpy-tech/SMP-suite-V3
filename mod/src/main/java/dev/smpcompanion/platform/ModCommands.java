package dev.smpcompanion.platform;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.smpcompanion.ai.AiOrchestrator;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Commandes purement locales (jamais envoyées au serveur) :
 * <pre>
 *   /smpnav goto &lt;x&gt; &lt;y&gt; &lt;z&gt;     aller à des coordonnées
 *   /smpnav player &lt;pseudo&gt;     rejoindre un ami (visible, ou dernière position en mode full)
 *   /smpnav stop
 *   /smpai clear                vider la mémoire de l'IA
 * </pre>
 * VERIFY(26.3) : {@code ClientCommands.literal/argument} (renommé depuis ClientCommandManager en 26.1),
 * {@code FabricClientCommandSource.sendFeedback}.
 */
final class ModCommands {

    private ModCommands() { }

    static void register(CommandDispatcher<FabricClientCommandSource> d, NavController nav, RadarService radar,
                         AiOrchestrator ai) {
        d.register(ClientCommands.literal("smpnav")
                .then(ClientCommands.literal("stop").executes(ctx -> {
                    nav.stop(Minecraft.getInstance(), "Assistant arrêté.");
                    return 1;
                }))
                .then(ClientCommands.literal("goto")
                        .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                        .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                        .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                            Vec3 target = new Vec3(
                                    DoubleArgumentType.getDouble(ctx, "x"),
                                    DoubleArgumentType.getDouble(ctx, "y"),
                                    DoubleArgumentType.getDouble(ctx, "z"));
                            nav.goTo(Minecraft.getInstance(), target);
                            return 1;
                        })))))
                .then(ClientCommands.literal("player")
                        .then(ClientCommands.argument("pseudo", StringArgumentType.word()).executes(ctx -> {
                            String name = StringArgumentType.getString(ctx, "pseudo");
                            Minecraft mc = Minecraft.getInstance();
                            nav.follow(mc, () -> radar.positionOf(mc, name));
                            return 1;
                        }))));

        d.register(ClientCommands.literal("smpai")
                .then(ClientCommands.literal("clear").executes(ctx -> {
                    ai.clearMemory();
                    ctx.getSource().sendFeedback(Component.literal("[SMP] Mémoire de l'IA vidée."));
                    return 1;
                })));
    }
}
