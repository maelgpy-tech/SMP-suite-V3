package dev.smpcompanion.platform;

import dev.smpcompanion.config.AppConfig;
import dev.smpcompanion.nav.AStarSearch;
import dev.smpcompanion.nav.Goal;
import dev.smpcompanion.nav.NavOptions;
import dev.smpcompanion.nav.Path;
import dev.smpcompanion.nav.PathFollower;
import dev.smpcompanion.nav.Steer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Machine à états du déplacement assisté : IDLE → SEARCHING → FOLLOWING → (replanification) → IDLE.
 *
 * <p>Sécurité / fair-play :
 * <ul>
 *   <li>tout appui physique sur une touche de déplacement, l'ouverture d'un écran, la mort ou un
 *       changement de dimension arrête immédiatement l'assistant ;</li>
 *   <li>la caméra tourne à vitesse bornée (pas de rotation instantanée) ;</li>
 *   <li>le sprint n'est demandé que si la faim le permet ;</li>
 *   <li>la recherche de chemin est découpée en tranches de ~2 ms sur le thread client.</li>
 * </ul>
 */
final class NavController {

    private enum Mode { IDLE, SEARCHING, FOLLOWING }

    private static final long SEARCH_SLICE_NANOS = 2_000_000L;
    private static final int MAX_REPLANS = 12;

    private final Supplier<AppConfig> config;
    private final InputDriver input = new InputDriver();
    private final Consumer<String> say;

    private Mode mode = Mode.IDLE;
    private Supplier<Optional<Vec3>> targetSupplier;   // cible mobile (ami) ou fixe
    private boolean movingTarget;
    private Vec3 goalPos;                              // cible utilisée pour le calcul en cours
    private AStarSearch search;
    private PathFollower follower;
    private int replans;
    private int ticksSinceRetarget;
    private net.minecraft.resources.ResourceKey<?> startDimension;

    NavController(Supplier<AppConfig> config, Consumer<String> say) {
        this.config = config;
        this.say = say;
    }

    boolean isActive() {
        return mode != Mode.IDLE;
    }

    void goTo(Minecraft mc, Vec3 target) {
        start(mc, () -> Optional.of(target), false);
    }

    /** @param supplier position actuelle de l'ami, vide s'il est hors de portée. */
    void follow(Minecraft mc, Supplier<Optional<Vec3>> supplier) {
        start(mc, supplier, true);
    }

    void stop(Minecraft mc, String why) {
        boolean was = mode != Mode.IDLE;
        mode = Mode.IDLE;
        search = null;
        follower = null;
        input.release(mc);
        if (was && why != null) say.accept(why);
    }

    private void start(Minecraft mc, Supplier<Optional<Vec3>> supplier, boolean moving) {
        AppConfig.Nav nav = config.get().nav;
        if (!nav.enabled) {
            say.accept("Assistant de déplacement désactivé dans la config.");
            return;
        }
        if (mc.player == null || mc.level == null) return;
        Optional<Vec3> t = supplier.get();
        if (t.isEmpty()) {
            say.accept("Cible introuvable (hors de portée de vue).");
            return;
        }
        stop(mc, null);
        targetSupplier = supplier;
        movingTarget = moving;
        replans = 0;
        ticksSinceRetarget = 0;
        startDimension = mc.level.dimension();
        beginSearch(mc, t.get());
    }

    /** À appeler à la fin de chaque tick client. */
    void tick(Minecraft mc) {
        if (mode == Mode.IDLE) return;
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || !p.isAlive()) {
            stop(mc, "Assistant arrêté.");
            return;
        }
        if (mc.gui.screen() != null) { stop(mc, "Assistant arrêté (écran ouvert)."); return; }
        if (mc.level.dimension() != startDimension) { stop(mc, "Assistant arrêté (changement de dimension)."); return; }
        if (config.get().nav.enabled && input.userIsMoving(mc)) { stop(mc, "Assistant arrêté : à toi de jouer."); return; }

        if (movingTarget && ++ticksSinceRetarget >= 30) {
            ticksSinceRetarget = 0;
            Optional<Vec3> t = targetSupplier.get();
            if (t.isEmpty()) { stop(mc, "Cible hors de vue : assistant arrêté."); return; }
            if (goalPos == null || t.get().distanceTo(goalPos) > 4.0) {
                beginSearch(mc, t.get());
            }
        }

        if (mode == Mode.SEARCHING) {
            tickSearch(mc);
        } else if (mode == Mode.FOLLOWING) {
            tickFollow(mc, p);
        }
    }

    // ------------------------------------------------------------------ recherche

    private void beginSearch(Minecraft mc, Vec3 target) {
        AppConfig.Nav nav = config.get().nav;
        LocalPlayer p = mc.player;
        goalPos = target;
        int gx = Mth.floor(target.x), gy = Mth.floor(target.y), gz = Mth.floor(target.z);
        Goal goal = movingTarget ? Goal.near(gx, gy, gz, nav.followDistance) : Goal.block(gx, gy, gz);
        NavOptions opt = new NavOptions(nav.maxFallBlocks, nav.allowSwim, 40_000, nav.maxSearchMs, 60);
        search = new AStarSearch(new McWorldView(mc.level), opt,
                Mth.floor(p.getX()), Mth.floor(p.getY()), Mth.floor(p.getZ()), goal);
        mode = Mode.SEARCHING;
        input.release(mc);
    }

    private void tickSearch(Minecraft mc) {
        AStarSearch.State st = search.advance(SEARCH_SLICE_NANOS);
        if (st == AStarSearch.State.RUNNING) return;

        if (st == AStarSearch.State.FAILED) {
            stop(mc, "Aucun chemin trouvé.");
            return;
        }
        Path path = search.result();
        if (st == AStarSearch.State.PARTIAL && replans == 0) {
            say.accept("Trajet long ou partiel : je m'en approche puis je recalcule.");
        }
        follower = new PathFollower(path, new McWorldView(mc.level));
        mode = Mode.FOLLOWING;
    }

    // ------------------------------------------------------------------ suivi

    private void tickFollow(Minecraft mc, LocalPlayer p) {
        boolean canSprint = config.get().nav.sprint && p.getFoodData().getFoodLevel() > 6 && !p.isUsingItem();
        Steer s = follower.tick(p.getX(), p.getY(), p.getZ(), p.onGround(), p.isInWater(), canSprint);

        switch (s.status()) {
            case ARRIVED -> stop(mc, "Arrivé.");
            case REPLAN -> {
                if (++replans > MAX_REPLANS) {
                    stop(mc, "Je n'arrive pas à avancer : arrêt.");
                } else {
                    beginSearch(mc, movingTarget ? targetSupplier.get().orElse(goalPos) : goalPos);
                }
            }
            case FOLLOWING -> {
                // Rotation « humaine » : bornée par tick, et on n'avance pas tant qu'on tourne le dos au cap.
                float cur = p.getYRot();
                float diff = Mth.wrapDegrees(s.yaw() - cur);
                float step = (float) config.get().nav.turnSpeedDegPerTick;
                p.setYRot(cur + Mth.clamp(diff, -step, step));
                boolean aligned = Math.abs(diff) < 50f;
                input.apply(mc, s.forward() && aligned, s.sprint() && aligned, s.jump());
            }
        }
    }
}
