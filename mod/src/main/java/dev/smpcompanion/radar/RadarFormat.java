package dev.smpcompanion.radar;

/** Met en forme une ligne de radar. Pur Java (pas de Minecraft) pour rester testable. */
public final class RadarFormat {

    private RadarFormat() { }

    /** Ex. « Alex ↗ 23 m », « Steve ↑ 80 m (vu il y a 2 min) », « Nina (the_nether, il y a 1 min) ». */
    public static String line(RadarModel.Entry e) {
        StringBuilder sb = new StringBuilder(e.name());
        boolean hasPosition = !Double.isNaN(e.distance());
        if (hasPosition) {
            sb.append(' ').append(e.arrow()).append(' ').append(Math.round(e.distance())).append(" m");
        }
        if (e.source() == RadarModel.Source.LAST_KNOWN) {
            sb.append(hasPosition ? " (vu " : " (").append(hasPosition ? "" : shortDimension(e.dimension()) + ", ")
              .append(hasPosition ? "il y a " : "il y a ").append(age(e.ageSeconds())).append(')');
        }
        if (!e.coords().isEmpty()) sb.append(" [").append(e.coords()).append(']');
        return sb.toString();
    }

    static String age(long seconds) {
        if (seconds < 60) return seconds + " s";
        if (seconds < 3600) return (seconds / 60) + " min";
        return (seconds / 3600) + " h";
    }

    /** Garde la fin de l'identifiant de dimension : "ResourceKey[minecraft:dimension / minecraft:the_nether]" → "the_nether". */
    static String shortDimension(String dimension) {
        String d = dimension == null ? "?" : dimension;
        int slash = Math.max(d.lastIndexOf('/'), d.lastIndexOf(':'));
        String tail = slash >= 0 ? d.substring(slash + 1) : d;
        return tail.replace("]", "").strip();
    }
}
