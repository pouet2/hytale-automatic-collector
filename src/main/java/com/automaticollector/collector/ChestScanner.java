package com.automaticollector.collector;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * Scans for item containers (chests) around a position.
 * Mirrors the logic used by crafting benches to gather nearby materials,
 * reusing the same gameplay config values (radius and chest limit).
 */
public class ChestScanner {

    /**
     * Result of a chest scan: the found containers and their block components.
     */
    public record ScanResult(
            List<ItemContainer> containers,
            List<ItemContainerBlock> states
    ) {}

    /**
     * Finds all item containers around the given block position.
     *
     * @param world the world to scan in
     * @param x     collector block X
     * @param y     collector block Y
     * @param z     collector block Z
     * @return the scan result containing all containers within range
     */
    @Nonnull
    public static ScanResult scanAround(@Nonnull World world, int x, int y, int z) {
        List<ItemContainer> containers = new ArrayList<>();
        List<ItemContainerBlock> states = new ArrayList<>();

        Store<ChunkStore> store = world.getChunkStore().getStore();

        // Reuse the bench gameplay config so the collector behaves like benches
        int limit = world.getGameplayConfig().getCraftingConfig().getBenchMaterialChestLimit();
        double horizontalRadius = world.getGameplayConfig().getCraftingConfig().getBenchMaterialHorizontalChestSearchRadius();
        double verticalRadius = world.getGameplayConfig().getCraftingConfig().getBenchMaterialVerticalChestSearchRadius();

        Vector3d blockPos = new Vector3d(x, y, z);

        // Query the spatial index of all container blocks
        SpatialResource<Ref<ChunkStore>, ChunkStore> spatialResource =
                (SpatialResource) store.getResource(BlockModule.get().getItemContainerSpatialResourceType());
        List<Ref<ChunkStore>> results = SpatialResource.getThreadLocalReferenceList();
        spatialResource.getSpatialStructure()
                .ordered3DAxis(blockPos, horizontalRadius, verticalRadius, horizontalRadius, results);

        for (Ref<ChunkStore> ref : results) {
            if (!ref.isValid()) continue;

            ItemContainerBlock chest = store.getComponent(ref, ItemContainerBlock.getComponentType());
            if (chest == null) continue;

            containers.add(chest.getItemContainer());
            states.add(chest);

            if (containers.size() >= limit) break;
        }

        return new ScanResult(containers, states);
    }

    /**
     * Aggregates the content of all containers into a map of item ID -> total quantity.
     *
     * @param containers the containers to read
     * @return a map of item ID to total available quantity across all containers
     */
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

