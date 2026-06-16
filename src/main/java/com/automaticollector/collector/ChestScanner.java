package com.automaticollector.collector;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.math.util.ChunkUtil;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Scans for item containers (chests) around a position.
 * Mirrors the logic used by crafting benches to gather nearby materials,
 * reusing the same gameplay config values (radius and chest limit).
 *
 * Chests whose line of sight from the collector is blocked by bedrock are
 * excluded, so players can protect storage by walling it with bedrock.
 */
public class ChestScanner {

    /** Result of a chest scan: containers, their block components, and world positions. */
    public record ScanResult(
            List<ItemContainer> containers,
            List<ItemContainerBlock> states,
            List<Vector3i> positions
    ) {}

    /**
     * Finds all reachable item containers around the given block position.
     * A container is reachable if no bedrock blocks the straight line from the
     * collector center to the container center.
     */
    @Nonnull
    public static ScanResult scanAround(@Nonnull World world, int x, int y, int z) {
        List<ItemContainer> containers = new ArrayList<>();
        List<ItemContainerBlock> states = new ArrayList<>();
        List<Vector3i> positions = new ArrayList<>();

        Store<ChunkStore> store = world.getChunkStore().getStore();

        int limit = world.getGameplayConfig().getCraftingConfig().getBenchMaterialChestLimit();
        double horizontalRadius = world.getGameplayConfig().getCraftingConfig().getBenchMaterialHorizontalChestSearchRadius();
        double verticalRadius = world.getGameplayConfig().getCraftingConfig().getBenchMaterialVerticalChestSearchRadius();

        Vector3d blockPos = new Vector3d(x, y, z);

        SpatialResource<Ref<ChunkStore>, ChunkStore> spatialResource =
                (SpatialResource) store.getResource(BlockModule.get().getItemContainerSpatialResourceType());
        List<Ref<ChunkStore>> results = SpatialResource.getThreadLocalReferenceList();
        spatialResource.getSpatialStructure()
                .ordered3DAxis(blockPos, horizontalRadius, verticalRadius, horizontalRadius, results);

        for (Ref<ChunkStore> ref : results) {
            if (!ref.isValid()) continue;

            ItemContainerBlock chest = store.getComponent(ref, ItemContainerBlock.getComponentType());
            if (chest == null) continue;

            // World position of this chest, via its BlockStateInfo (chunk + index)
            Vector3i pos = chestPosition(store, ref);
            if (pos == null) continue;

            // Bedrock protection: skip chests hidden behind bedrock
            if (BedrockRaycast.isBlockedByBedrock(world, x, y, z, pos.x, pos.y, pos.z)) {
                continue;
            }

            containers.add(chest.getItemContainer());
            states.add(chest);
            positions.add(pos);

            if (containers.size() >= limit) break;
        }

        return new ScanResult(containers, states, positions);
    }

    /** Extracts the world coordinates of a container block from its BlockStateInfo. */
    private static Vector3i chestPosition(@Nonnull Store<ChunkStore> store, @Nonnull Ref<ChunkStore> ref) {
        BlockModule.BlockStateInfo info = store.getComponent(ref, BlockModule.get().getBlockStateInfoComponentType());
        if (info == null) return null;

        WorldChunk chunk = store.getComponent(info.getChunkRef(), WorldChunk.getComponentType());
        if (chunk == null) return null;

        int index = info.getIndex();
        int wx = ChunkUtil.worldCoordFromLocalCoord(chunk.getX(), ChunkUtil.xFromBlockInColumn(index));
        int wy = ChunkUtil.yFromBlockInColumn(index);
        int wz = ChunkUtil.worldCoordFromLocalCoord(chunk.getZ(), ChunkUtil.zFromBlockInColumn(index));
        return new Vector3i(wx, wy, wz);
    }

    /** Aggregates the content of all containers into a map of itemId -> total quantity. */
    @Nonnull
    public static Map<String, Integer> aggregateContents(@Nonnull List<ItemContainer> containers) {
        Map<String, Integer> totals = new HashMap<>();
        for (ItemContainer container : containers) {
            container.forEach((slot, itemStack) -> {
                if (itemStack == null) return;
                totals.merge(itemStack.getItemId(), itemStack.getQuantity(), Integer::sum);
            });
        }
        return totals;
    }
}