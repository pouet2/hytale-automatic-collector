package com.automaticollector.collector;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.accessor.BlockAccessor;

import javax.annotation.Nonnull;

/**
 * Line-of-sight test between two block positions, used to honor bedrock
 * "vaults": a chest hidden behind bedrock cannot be reached by the collector.
 *
 * Uses an Amanatides & Woo voxel traversal (DDA) that visits every block the
 * straight line from the collector center to the chest center passes through,
 * and short-circuits as soon as a bedrock block is found.
 */
public final class BedrockRaycast {

    private static final String BEDROCK_ID = "Rock_Bedrock";

    private BedrockRaycast() {}

    /**
     * @return true if at least one bedrock block lies on the straight line
     *         between the two block centers (both endpoints excluded)
     */
    public static boolean isBlockedByBedrock(
            @Nonnull World world,
            int x0, int y0, int z0,
            int x1, int y1, int z1
    ) {
        double ox = x0 + 0.5, oy = y0 + 0.5, oz = z0 + 0.5;
        double dx = (x1 + 0.5) - ox, dy = (y1 + 0.5) - oy, dz = (z1 + 0.5) - oz;

        int cx = x0, cy = y0, cz = z0;

        int stepX = (int) Math.signum(dx);
        int stepY = (int) Math.signum(dy);
        int stepZ = (int) Math.signum(dz);

        double tMaxX = boundary(ox, dx, stepX);
        double tMaxY = boundary(oy, dy, stepY);
        double tMaxZ = boundary(oz, dz, stepZ);
        double tDeltaX = dx != 0 ? Math.abs(1.0 / dx) : Double.POSITIVE_INFINITY;
        double tDeltaY = dy != 0 ? Math.abs(1.0 / dy) : Double.POSITIVE_INFINITY;
        double tDeltaZ = dz != 0 ? Math.abs(1.0 / dz) : Double.POSITIVE_INFINITY;

        while (true) {
            // Step to the next voxel along the axis with the smallest tMax
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (tMaxX > 1.0) break;
                cx += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                if (tMaxY > 1.0) break;
                cy += stepY;
                tMaxY += tDeltaY;
            } else {
                if (tMaxZ > 1.0) break;
                cz += stepZ;
                tMaxZ += tDeltaZ;
            }

            // Endpoints excluded: stop once we reach the chest voxel
            if (cx == x1 && cy == y1 && cz == z1) break;

            if (isBedrock(world, cx, cy, cz)) {
                return true; // short-circuit
            }
        }
        return false;
    }

    /** Parametric distance (t) to the first voxel boundary along an axis. */
    private static double boundary(double origin, double delta, int step) {
        if (delta == 0) return Double.POSITIVE_INFINITY;
        double frac = origin - Math.floor(origin);
        double dist = step > 0 ? (1.0 - frac) : frac;
        if (dist == 0) dist = 1.0; // exactly on a boundary: a full voxel ahead
        return Math.abs(dist / delta);
    }

    private static boolean isBedrock(@Nonnull World world, int x, int y, int z) {
        long chunkKey = ChunkUtil.indexChunkFromBlock(x, z);
        BlockAccessor accessor = world.getChunkIfLoaded(chunkKey);
        if (accessor == null) return false; // unloaded chunk: don't block sight
        BlockType type = accessor.getBlockType(x, y, z);
        return type != null && BEDROCK_ID.equals(type.getId());
    }
}