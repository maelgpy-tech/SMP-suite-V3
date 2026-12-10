package dev.smpcompanion;

import dev.smpcompanion.config.AppConfig;
import dev.smpcompanion.radar.PresenceTracker;
import dev.smpcompanion.radar.ProximityTracker;
import dev.smpcompanion.radar.RadarFormat;
import dev.smpcompanion.radar.RadarMath;
import dev.smpcompanion.radar.RadarModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RadarTest {

    @Test
    void arrowPointsToTheCorrectSide() {
        // Je regarde vers le sud (yaw 0). Un joueur à l'ouest (-x) est à ma DROITE.
        double rel = RadarMath.relativeAngle(0, RadarMath.yawTo(0, 0, -10, 0));
        assertEquals(90, rel, 1e-6);
        assertEquals("→", RadarMath.arrow(rel));
        // Un joueur au sud est devant, un joueur au nord derrière.
        assertEquals("↑", RadarMath.arrow(RadarMath.relativeAngle(0, RadarMath.yawTo(0, 0, 0, 10))));
        assertEquals("↓", RadarMath.arrow(RadarMath.relativeAngle(0, RadarMath.yawTo(0, 0, 0, -10))));
    }

    @Test
    void relativeAngleWraps() {
        assertEquals(-170, RadarMath.relativeAngle(170, 0), 1e-9);
        assertEquals(20, RadarMath.relativeAngle(350, 10), 1e-9);
    }

    @Test
    void compassMatchesMinecraftYaw() {
        assertEquals("N", RadarMath.compass(180));
        assertEquals("S", RadarMath.compass(0));
        assertEquals("O", RadarMath.compass(90));
        assertEquals("E", RadarMath.compass(270));
        assertEquals("NE", RadarMath.compass(225));
    }

    @Test
    void fairPlayHidesLastKnownAndCoordinates() {
        AppConfig.Radar cfg = new AppConfig.Radar();
        cfg.mode = "fair_play";
        cfg.showLastKnown = true;      // demandé mais ignoré en fair_play
        cfg.showCoordinates = true;
        List<RadarModel.Entry> out = RadarModel.compute(cfg, 0, 64, 0, 0f, "overworld",
                List.of(new RadarModel.Observed("Alex", 10, 64, 0)),
                Map.of("Steve", new RadarModel.LastSeen("overworld", 100, 64, 100, 0)), 1000);
        assertEquals(1, out.size());
        assertEquals("Alex", out.get(0).name());
        assertEquals("", out.get(0).coords());
    }

    @Test
    void fullModeShowsLastKnownAndHidesOtherDimensionPosition() {
        AppConfig.Radar cfg = new AppConfig.Radar();
        cfg.mode = "full";
        cfg.showLastKnown = true;
        cfg.showCoordinates = true;
        List<RadarModel.Entry> out = RadarModel.compute(cfg, 0, 64, 0, 0f, "overworld", List.of(),
                Map.of("Steve", new RadarModel.LastSeen("overworld", 0, 64, 30, 0),
                       "Nina", new RadarModel.LastSeen("the_nether", 5, 70, 5, 0)), 60_000);
        assertEquals(2, out.size());
        RadarModel.Entry nether = out.stream().filter(e -> e.name().equals("Nina")).findFirst().orElseThrow();
        assertTrue(Double.isNaN(nether.distance()));
        assertEquals("", nether.arrow());
        RadarModel.Entry steve = out.stream().filter(e -> e.name().equals("Steve")).findFirst().orElseThrow();
        assertEquals(30.0, steve.distance(), 1e-6);
        assertEquals("0 64 30", steve.coords());
        assertEquals(60, steve.ageSeconds());
    }

    @Test
    void liveEntriesAreSortedByDistanceAndLimited() {
        AppConfig.Radar cfg = new AppConfig.Radar();
        cfg.maxEntries = 2;
        List<RadarModel.Entry> out = RadarModel.compute(cfg, 0, 64, 0, 0f, "overworld",
                List.of(new RadarModel.Observed("Far", 40, 64, 0), new RadarModel.Observed("Near", 5, 64, 0),
                        new RadarModel.Observed("Mid", 20, 64, 0)), Map.of(), 0);
        assertEquals(List.of("Near", "Mid"), out.stream().map(RadarModel.Entry::name).toList());
    }

    @Test
    void proximityHasHysteresis() {
        ProximityTracker t = new ProximityTracker();
        assertEquals(1, t.update(Map.of("Alex", 40.0), 48).size());      // entre
        assertEquals(0, t.update(Map.of("Alex", 50.0), 48).size());      // 50 < 48*1.15 : reste « dedans »
        assertEquals(0, t.update(Map.of("Alex", 47.0), 48).size());      // pas de nouvelle alerte
        assertEquals(0, t.update(Map.of("Alex", 60.0), 48).size());      // sort vraiment
        assertEquals(1, t.update(Map.of("Alex", 30.0), 48).size());      // ré-entre : nouvelle alerte
    }

    @Test
    void presenceIgnoresFirstSnapshotThenReportsChanges() {
        PresenceTracker p = new PresenceTracker();
        assertTrue(p.update(Set.of("A", "B")).isEmpty());
        PresenceTracker.Change c = p.update(Set.of("B", "C"));
        assertEquals(List.of("C"), c.joined());
        assertEquals(List.of("A"), c.left());
    }

    @Test
    void formatsLines() {
        var live = new RadarModel.Entry("Alex", RadarModel.Source.LIVE, "↗", 23.4, 0, "overworld", "");
        assertEquals("Alex ↗ 23 m", RadarFormat.line(live));
        var last = new RadarModel.Entry("Steve", RadarModel.Source.LAST_KNOWN, "↑", 80.2, 125, "overworld", "1 2 3");
        assertEquals("Steve ↑ 80 m (vu il y a 2 min) [1 2 3]", RadarFormat.line(last));
        var nether = new RadarModel.Entry("Nina", RadarModel.Source.LAST_KNOWN, "", Double.NaN, 30,
                "ResourceKey[minecraft:dimension / minecraft:the_nether]", "");
        assertEquals("Nina (the_nether, il y a 30 s)", RadarFormat.line(nether));
    }
}
