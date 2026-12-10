package dev.smpcompanion;

import dev.smpcompanion.nav.AStarSearch;
import dev.smpcompanion.nav.ActionCosts;
import dev.smpcompanion.nav.Cell;
import dev.smpcompanion.nav.Goal;
import dev.smpcompanion.nav.MoveType;
import dev.smpcompanion.nav.NavOptions;
import dev.smpcompanion.nav.Path;
import dev.smpcompanion.nav.PathFollower;
import dev.smpcompanion.nav.Steer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NavTest {

    private static final int Y = GridWorld.GROUND_Y;
    private static final long BIG = 5_000_000_000L;

    private static AStarSearch run(GridWorld w, int sx, int sz, Goal g) {
        AStarSearch s = new AStarSearch(w, NavOptions.defaults(), sx, Y, sz, g);
        s.advance(BIG);
        return s;
    }

    @Test
    void straightLineIsFoundAndShort() {
        AStarSearch s = run(new GridWorld(40), 0, 0, Goal.block(10, Y, 0));
        assertEquals(AStarSearch.State.FOUND, s.state());
        assertEquals(11, s.result().length());
        assertTrue(s.result().complete());
    }

    @Test
    void diagonalIsPreferredOverStaircase() {
        Path p = run(new GridWorld(40), 0, 0, Goal.block(8, Y, 8)).result();
        assertEquals(9, p.length()); // 8 diagonales + le départ
        for (int i = 1; i < p.length(); i++) assertEquals(MoveType.DIAGONAL, p.move()[i]);
    }

    @Test
    void detoursAroundAWall() {
        GridWorld w = new GridWorld(40).wallX(5, -10, 10);
        AStarSearch s = run(w, 0, 0, Goal.block(10, Y, 0));
        assertEquals(AStarSearch.State.FOUND, s.state());
        Path p = s.result();
        for (int i = 0; i < p.length(); i++) {
            assertFalse(p.x()[i] == 5 && Math.abs(p.z()[i]) <= 10, "ne traverse pas le mur");
        }
    }

    @Test
    void jumpsUpOneBlock() {
        GridWorld w = new GridWorld(40);
        // Plateforme d'un bloc de haut sur x >= 5 : le sol y=63 devient solide.
        for (int x = 5; x <= 20; x++) for (int z = -20; z <= 20; z++) w.set(x, Y, z, Cell.SOLID);
        AStarSearch s = run(w, 0, 0, Goal.block(8, Y + 1, 0));
        assertEquals(AStarSearch.State.FOUND, s.state());
        boolean ascended = false;
        for (MoveType m : s.result().move()) ascended |= m == MoveType.ASCEND;
        assertTrue(ascended);
    }

    @Test
    void doesNotJumpTwoBlocks() {
        GridWorld w = new GridWorld(40);
        for (int x = 5; x <= 20; x++) for (int z = -20; z <= 20; z++) {
            w.set(x, Y, z, Cell.SOLID);
            w.set(x, Y + 1, z, Cell.SOLID);
        }
        AStarSearch s = run(w, 0, 0, Goal.block(8, Y + 2, 0));
        assertNotEquals(AStarSearch.State.FOUND, s.state());
    }

    @Test
    void descendsUpToMaxFallButNoFurther() {
        // Marche de 3 blocs vers le bas : autorisé. Falaise de 5 : refusé (hors maxFall = 3).
        GridWorld w = new GridWorld(40);
        for (int x = -20; x <= 0; x++) for (int z = -20; z <= 20; z++) {
            for (int y = Y; y < Y + 3; y++) w.set(x, y, z, Cell.SOLID);
        }
        // On part du haut de la marche (x=0, pieds à Y+3) vers le sol (x=1, pieds à Y).
        AStarSearch ok = new AStarSearch(w, NavOptions.defaults(), 0, Y + 3, 0, Goal.block(3, Y, 0));
        ok.advance(BIG);
        assertEquals(AStarSearch.State.FOUND, ok.state());

        GridWorld cliff = new GridWorld(40);
        for (int x = -20; x <= 0; x++) for (int z = -20; z <= 20; z++) {
            for (int y = Y; y < Y + 5; y++) cliff.set(x, y, z, Cell.SOLID);
        }
        AStarSearch no = new AStarSearch(cliff, NavOptions.defaults(), 0, Y + 5, 0, Goal.block(3, Y, 0));
        no.advance(BIG);
        assertNotEquals(AStarSearch.State.FOUND, no.state());
    }

    @Test
    void avoidsLavaAndPaysToKeepAway() {
        GridWorld w = new GridWorld(40);
        // Un lac de lave à travers le chemin direct, avec un contournement possible.
        for (int x = 4; x <= 6; x++) for (int z = -3; z <= 3; z++) w.set(x, Y - 1, z, Cell.DANGER);
        Path p = run(w, 0, 0, Goal.block(10, Y, 0)).result();
        assertNotNull(p);
        for (int i = 0; i < p.length(); i++) {
            assertNotEquals(Cell.DANGER, w.cell(p.x()[i], p.y()[i] - 1, p.z()[i]), "jamais debout sur la lave");
        }
    }

    @Test
    void unreachableGoalGivesPartialPathTowardsIt() {
        // Objectif entouré d'un anneau de murs : inatteignable, mais on doit s'en approcher.
        GridWorld w = new GridWorld(40);
        for (int x = 18; x <= 22; x++) for (int z = -2; z <= 2; z++) {
            boolean ring = x == 18 || x == 22 || z == -2 || z == 2;
            if (ring) for (int y = Y; y <= Y + 3; y++) w.set(x, y, z, Cell.SOLID);
        }
        AStarSearch s = run(w, 0, 0, Goal.block(20, Y, 0));
        assertEquals(AStarSearch.State.PARTIAL, s.state());
        Path p = s.result();
        assertFalse(p.complete());
        assertTrue(p.x()[p.length() - 1] >= 15, "le chemin partiel se rapproche de l'objectif");
    }

    @Test
    void stopsAtTheEdgeOfTheLoadedWorld() {
        AStarSearch s = run(new GridWorld(12), 0, 0, Goal.block(200, Y, 0));
        assertEquals(AStarSearch.State.PARTIAL, s.state());
        assertTrue(s.result().x()[s.result().length() - 1] >= 8);
    }

    @Test
    void searchIsIncrementalAndEventuallyFinishes() {
        GridWorld w = new GridWorld(60);
        AStarSearch s = new AStarSearch(w, NavOptions.defaults(), 0, Y, 0, Goal.block(50, Y, 40));
        int slices = 0;
        while (s.state() == AStarSearch.State.RUNNING && slices < 100_000) {
            s.advance(50_000); // 0,05 ms par tranche
            slices++;
        }
        assertEquals(AStarSearch.State.FOUND, s.state());
        assertTrue(slices > 1, "a bien été découpée en plusieurs tranches");
    }

    @Test
    void nearGoalStopsBeforeTheTarget() {
        Path p = run(new GridWorld(40), 0, 0, Goal.near(20, Y, 0, 3.0)).result();
        assertTrue(p.x()[p.length() - 1] >= 17 && p.x()[p.length() - 1] <= 20);
    }

    @Test
    void fallCostsGrowWithHeight() {
        assertTrue(ActionCosts.fallTicks(3) > ActionCosts.fallTicks(1));
        assertEquals(0.0, ActionCosts.fallTicks(0), 1e-9);
    }

    // ------------------------------------------------------------------ suiveur

    @Test
    void followerSmoothsAStaircaseIntoAStraightAim() {
        GridWorld w = new GridWorld(40);
        // Chemin en escalier artificiel : droite/diagonale alternées, sur sol plat dégagé.
        int[] xs = {0, 1, 2, 3, 4, 5};
        int[] zs = {0, 0, 1, 1, 2, 2};
        int[] ys = {Y, Y, Y, Y, Y, Y};
        MoveType[] mv = {MoveType.START, MoveType.TRAVERSE, MoveType.DIAGONAL, MoveType.TRAVERSE,
                MoveType.DIAGONAL, MoveType.TRAVERSE};
        PathFollower f = new PathFollower(new Path(xs, ys, zs, mv, true), w);
        Steer s = f.tick(0.5, Y, 0.5, true, false, true);
        // Cible lissée = dernier nœud (5,2) → cap vers (+x, +z) : yaw entre -90 et 0.
        assertEquals(Steer.Status.FOLLOWING, s.status());
        assertTrue(s.yaw() < -45 && s.yaw() > -90, "yaw=" + s.yaw());
    }

    @Test
    void followerJumpsOnlyNearTheLedge() {
        GridWorld w = new GridWorld(40);
        int[] xs = {0, 1, 2, 3};
        int[] ys = {Y, Y, Y + 1, Y + 1};
        int[] zs = {0, 0, 0, 0};
        MoveType[] mv = {MoveType.START, MoveType.TRAVERSE, MoveType.ASCEND, MoveType.TRAVERSE};
        for (int z = -3; z <= 3; z++) for (int x = 2; x <= 6; x++) w.set(x, Y, z, Cell.SOLID);
        PathFollower f = new PathFollower(new Path(xs, ys, zs, mv, true), w);
        assertFalse(f.tick(0.5, Y, 0.5, true, false, true).jump(), "trop loin du rebord");
        assertTrue(f.tick(1.4, Y, 0.5, true, false, true).jump(), "au pied de la marche");
    }

    @Test
    void followerArrivesAndReportsPartialAsReplan() {
        GridWorld w = new GridWorld(40);
        int[] xs = {0, 1};
        int[] ys = {Y, Y};
        int[] zs = {0, 0};
        MoveType[] mv = {MoveType.START, MoveType.TRAVERSE};
        assertEquals(Steer.Status.ARRIVED,
                new PathFollower(new Path(xs, ys, zs, mv, true), w).tick(1.5, Y, 0.5, true, false, true).status());
        assertEquals(Steer.Status.REPLAN,
                new PathFollower(new Path(xs, ys, zs, mv, false), w).tick(1.5, Y, 0.5, true, false, true).status());
    }

    @Test
    void followerAsksForReplanWhenStuck() {
        GridWorld w = new GridWorld(40);
        int[] xs = {0, 1, 2, 3};
        int[] ys = {Y, Y, Y, Y};
        int[] zs = {0, 0, 0, 0};
        MoveType[] mv = {MoveType.START, MoveType.TRAVERSE, MoveType.TRAVERSE, MoveType.TRAVERSE};
        PathFollower f = new PathFollower(new Path(xs, ys, zs, mv, true), w);
        Steer last = null;
        for (int i = 0; i < 60; i++) last = f.tick(0.5, Y, 0.5, true, false, true); // immobile
        assertEquals(Steer.Status.REPLAN, last.status());
    }

    @Test
    void followerAsksForReplanWhenFarOffPath() {
        GridWorld w = new GridWorld(40);
        int[] xs = {0, 1, 2, 3};
        int[] ys = {Y, Y, Y, Y};
        int[] zs = {0, 0, 0, 0};
        MoveType[] mv = {MoveType.START, MoveType.TRAVERSE, MoveType.TRAVERSE, MoveType.TRAVERSE};
        PathFollower f = new PathFollower(new Path(xs, ys, zs, mv, true), w);
        assertEquals(Steer.Status.REPLAN, f.tick(0.5, Y, 20.5, true, false, true).status());
    }
}
