package dev.smpcompanion.platform;

import dev.smpcompanion.config.AppConfig;
import dev.smpcompanion.radar.LastKnownStore;
import dev.smpcompanion.radar.PresenceTracker;
import dev.smpcompanion.radar.ProximityTracker;
import dev.smpcompanion.radar.RadarFormat;
import dev.smpcompanion.radar.RadarModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Collecte les joueurs <em>déjà présents dans le monde client</em> (entités chargées), calcule le radar,
 * et émet les alertes (proximité, arrivées/départs). N'interroge jamais le serveur et n'utilise aucune
 * information que le client de base ne reçoit pas déjà.
 *
 * <p>VERIFY(26.3) : {@code level.players()}, {@code connection.getOnlinePlayers()},
 * {@code PlayerInfo.getProfile()} (le record GameProfile expose {@code name()} depuis 1.21.9),
 * {@code Gui.getChat().addMessage(Component)}.
 */
final class RadarService {

    private static final int REFRESH_TICKS = 5;

    private final Supplier<AppConfig> config;
    private final LastKnownStore lastKnown = new LastKnownStore();
    private final ProximityTracker proximity = new ProximityTracker();
    private final PresenceTracker presence = new PresenceTracker();

    private volatile List<String> hudLines = List.of();
    private boolean visible = true;
    private boolean visibleInitialised;
    private int tickCounter;
    private Object lastLevel;

    RadarService(Supplier<AppConfig> config) {
        this.config = config;
    }

    List<String> hudLines() {
        return visible ? hudLines : List.of();
    }

    boolean toggle() {
        return visible = !visible;
    }

    /** Fin de tick client. */
    void tick(Minecraft mc) {
        AppConfig.Radar cfg = config.get().radar;
        LocalPlayer self = mc.player;
        if (!cfg.enabled || self == null || mc.level == null) {
            hudLines = List.of();
            return;
        }
        if (!visibleInitialised) {
            visible = cfg.startVisible;
            visibleInitialised = true;
        }
        if (lastLevel != mc.level) { // changement de monde/dimension : repartir de zéro
            lastLevel = mc.level;
            proximity.reset();
        }
        if (++tickCounter % REFRESH_TICKS != 0) return;

        String dimension = mc.level.dimension().toString();
        long now = System.currentTimeMillis();
        String selfName = mc.getUser().getName();

        List<RadarModel.Observed> observed = new ArrayList<>();
        Map<String, Double> distances = new HashMap<>();
        for (AbstractClientPlayer other : mc.level.players()) {
            String name = other.getName().getString();
            if (other == self || name.equalsIgnoreCase(selfName) || other.isInvisible()) continue;
            observed.add(new RadarModel.Observed(name, other.getX(), other.getY(), other.getZ()));
            distances.put(name, (double) self.distanceTo(other));
            lastKnown.update(name, dimension, other.getX(), other.getY(), other.getZ(), now);
        }

        if (cfg.proximityAlerts) {
            for (ProximityTracker.Event e : proximity.update(distances, cfg.alertRadius)) {
                notify(mc, "§7[SMP] §f" + e.name() + " §7est à " + Math.round(e.distance()) + " m.");
            }
        }
        if (cfg.joinLeaveNotifications && mc.getConnection() != null) {
            Set<String> online = new HashSet<>();
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                String n = info.getProfile().name();
                if (!n.equalsIgnoreCase(selfName)) online.add(n);
            }
            PresenceTracker.Change ch = presence.update(online);
            ch.joined().forEach(n -> notify(mc, "§7[SMP] §a+ §f" + n + " §7a rejoint."));
            ch.left().forEach(n -> {
                notify(mc, "§7[SMP] §c- §f" + n + " §7est parti.");
                lastKnown.forget(n);
            });
        }

        List<RadarModel.Entry> entries = RadarModel.compute(cfg, self.getX(), self.getY(), self.getZ(),
                self.getYRot(), dimension, observed, lastKnown.snapshot(), now);
        List<String> lines = new ArrayList<>();
        for (RadarModel.Entry e : entries) lines.add(RadarFormat.line(e));
        hudLines = lines;
    }

    /** Position d'un ami pour le suivi. En fair_play : uniquement s'il est actuellement chargé/visible. */
    Optional<net.minecraft.world.phys.Vec3> positionOf(Minecraft mc, String name) {
        if (mc.level == null) return Optional.empty();
        for (AbstractClientPlayer p : mc.level.players()) {
            if (p.getName().getString().equalsIgnoreCase(name) && p != mc.player) {
                return Optional.of(p.position());
            }
        }
        AppConfig.Radar cfg = config.get().radar;
        if (cfg.isFull() && cfg.showLastKnown) {
            RadarModel.LastSeen s = lastKnown.snapshot().entrySet().stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse(null);
            if (s != null && s.dimension().equals(mc.level.dimension().toString())) {
                return Optional.of(new net.minecraft.world.phys.Vec3(s.x(), s.y(), s.z()));
            }
        }
        return Optional.empty();
    }

    private static void notify(Minecraft mc, String text) {
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal(text));
    }
}
