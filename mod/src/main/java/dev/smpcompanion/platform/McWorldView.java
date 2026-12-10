package dev.smpcompanion.platform;

import dev.smpcompanion.nav.Cell;
import dev.smpcompanion.nav.WorldView;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * Traduit les blocs du monde client en {@link Cell}. Lit uniquement les chunks déjà chargés côté
 * client (aucune information que le joueur ne « possède » pas déjà). Thread client uniquement.
 *
 * <p>VERIFY(26.3) : noms Mojang non vérifiés par compilation : {@code getMinY/getMaxY},
 * {@code getChunkSource().hasChunk}, tags {@code BlockTags.CLIMBABLE/FIRE/CAMPFIRES}.
 */
public final class McWorldView implements WorldView {

    private final Level level;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    public McWorldView(Level level) {
        this.level = level;
    }

    @Override
    public boolean isLoaded(int x, int z) {
        return level.getChunkSource().hasChunk(x >> 4, z >> 4);
    }

    @Override
    public Cell cell(int x, int y, int z) {
        if (y < minY() || y > maxY()) return Cell.AIR;
        pos.set(x, y, z);
        BlockState s = level.getBlockState(pos);
        FluidState f = s.getFluidState();

        if (f.is(FluidTags.LAVA)) return Cell.DANGER;
        if (s.is(BlockTags.FIRE) || s.is(BlockTags.CAMPFIRES)
                || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.COBWEB) || s.is(Blocks.WITHER_ROSE)) {
            return Cell.DANGER;
        }
        if (s.is(BlockTags.CLIMBABLE)) return Cell.CLIMBABLE;
        // Collision d'abord : une dalle « waterlogged » reste un obstacle.
        if (!s.getCollisionShape(level, pos).isEmpty()) return Cell.SOLID;
        if (f.is(FluidTags.WATER)) return Cell.WATER;
        return Cell.AIR;
    }

    @Override
    public int minY() {
        return level.getMinY();
    }

    @Override
    public int maxY() {
        return level.getMaxY();
    }
}
