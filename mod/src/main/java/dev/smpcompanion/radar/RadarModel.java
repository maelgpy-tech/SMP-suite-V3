package dev.smpcompanion.radar;

import dev.smpcompanion.config.AppConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Calcule les lignes du radar à afficher. Pur : aucune dépendance Minecraft.
 *
 * <p>Respect du SMP : en mode {@code fair_play} on n'affiche que les joueurs <em>actuellement chargés
 * côté client</em> (donc déjà visibles dans le monde, simplement signalés par une flèche). Les
 * dernières positions connues et les coordonnées exigent {@code mode = full} <b>et</b> leur option dédiée.
 * Un joueur d'une autre dimension n'est jamais localisé (ni flèche, ni distance).
 */
public final class RadarModel {

    private RadarModel() { }

    /** Un joueur actuellement chargé côté client. */
    public record Observed(String name, double x, double y, double z) { }

    /** Dernière position vue d'un joueur (voir {@link LastKnownStore}). */
    public record LastSeen(String dimension, double x, double y, double z, long atMs) { }

    public enum Source { LIVE, LAST_KNOWN }

    /**
     * @param arrow     flèche relative au regard, vide si pas de position exploitable
     * @param distance  en blocs, NaN si inconnue (autre dimension)
     * @param ageSeconds âge de l'information (0 pour LIVE)
     * @param coords    "x y z" si autorisé, sinon vide
     */
    public record Entry(String name, Source source, String arrow, double distance, long ageSeconds,
                        String dimension, String coords) { }

    public static List<Entry> compute(AppConfig.Radar cfg, double selfX, double selfY, double selfZ, float selfYaw,
                                      String selfDimension, List<Observed> visible,
                                      Map<String, LastSeen> lastKnown, long nowMs) {
        List<Entry> out = new ArrayList<>();
        boolean full = cfg.isFull();
        boolean coordsAllowed = full && cfg.showCoordinates;

        for (Observed o : visible) {
            double dx = o.x() - selfX;
            double dz = o.z() - selfZ;
            double rel = RadarMath.relativeAngle(selfYaw, RadarMath.yawTo(selfX, selfZ, o.x(), o.z()));
            out.add(new Entry(o.name(), Source.LIVE, RadarMath.arrow(rel),
                    RadarMath.distance3d(dx, o.y() - selfY, dz), 0, selfDimension,
                    coordsAllowed ? fmt(o.x(), o.y(), o.z()) : ""));
        }

        if (full && cfg.showLastKnown) {
            for (Map.Entry<String, LastSeen> e : lastKnown.entrySet()) {
                boolean alreadyLive = visible.stream().anyMatch(v -> v.name().equalsIgnoreCase(e.getKey()));
                if (alreadyLive) continue;
                LastSeen s = e.getValue();
                boolean same = s.dimension().equals(selfDimension);
                String arrow = "";
                double dist = Double.NaN;
                if (same) {
                    double rel = RadarMath.relativeAngle(selfYaw, RadarMath.yawTo(selfX, selfZ, s.x(), s.z()));
                    arrow = RadarMath.arrow(rel);
                    dist = RadarMath.distance3d(s.x() - selfX, s.y() - selfY, s.z() - selfZ);
                }
                out.add(new Entry(e.getKey(), Source.LAST_KNOWN, arrow, dist,
                        Math.max(0, (nowMs - s.atMs()) / 1000),
                        s.dimension(), coordsAllowed ? fmt(s.x(), s.y(), s.z()) : ""));
            }
        }

        // LIVE d'abord (par distance), puis les dernières positions connues (les plus récentes d'abord).
        out.sort(Comparator
                .comparing((Entry e) -> e.source() == Source.LIVE ? 0 : 1)
                .thenComparingDouble(e -> e.source() == Source.LIVE ? e.distance() : e.ageSeconds()));
        return out.size() > cfg.maxEntries ? new ArrayList<>(out.subList(0, cfg.maxEntries)) : out;
    }

    private static String fmt(double x, double y, double z) {
        return Math.round(x) + " " + Math.round(y) + " " + Math.round(z);
    }
}
