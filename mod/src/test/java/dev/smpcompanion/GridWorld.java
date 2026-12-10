package dev.smpcompanion;

import dev.smpcompanion.nav.Cell;
import dev.smpcompanion.nav.WorldView;

import java.util.HashMap;
import java.util.Map;

/** Monde de test : sol plein à y=62 (on se tient donc à y=63), air au-dessus, bords à ±{@code half}. */
public final class GridWorld implements WorldView {

    public static final int GROUND_Y = 63; // niveau des pieds

    private final Map<String, Cell> overrides = new HashMap<>();
    private final int half;

    public GridWorld(int half) {
        this.half = half;
    }

    public GridWorld set(int x, int y, int z, Cell c) {
        overrides.put(x + "," + y + "," + z, c);
        return this;
    }

    /** Mur plein de y=63 à y=66 le long de x = {@code x}, pour z dans [z0, z1]. */
    public GridWorld wallX(int x, int z0, int z1) {
        for (int z = z0; z <= z1; z++) {
            for (int y = GROUND_Y; y <= GROUND_Y + 3; y++) set(x, y, z, Cell.SOLID);
        }
        return this;
    }

    @Override
    public boolean isLoaded(int x, int z) {
        return Math.abs(x) <= half && Math.abs(z) <= half;
    }

    @Override
    public Cell cell(int x, int y, int z) {
        Cell o = overrides.get(x + "," + y + "," + z);
        if (o != null) return o;
        return y < GROUND_Y ? Cell.SOLID : Cell.AIR;
    }

    @Override
    public int minY() {
        return 0;
    }

    @Override
    public int maxY() {
        return 255;
    }
}
