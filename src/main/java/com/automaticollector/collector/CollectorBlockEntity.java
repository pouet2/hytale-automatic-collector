package com.automaticollector.collector;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Intercepts right-clicks on the collector block and opens the collector UI
 * for the interacting player.
 */
public class CollectorBlockEntity extends EntityEventSystem<EntityStore, UseBlockEvent.Pre> {

    /** Runtime block id: Hytale derives it from the asset file name. */
    private static final String COLLECTOR_BLOCK_ID = "collector_block";

    public CollectorBlockEntity() {
        super(UseBlockEvent.Pre.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return Player.getComponentType();
    }

    @Override
    public void handle(
            int index,
            @Nonnull ArchetypeChunk<EntityStore> chunk,
            @Nonnull Store<EntityStore> store,
            @Nonnull CommandBuffer<EntityStore> buffer,
            @Nonnull UseBlockEvent.Pre event
    ) {
        // Only react to our collector block
        if (event.getBlockType() == null) return;
        if (!event.getBlockType().getId().equals(COLLECTOR_BLOCK_ID)) return;

        Player player = store.getComponent(chunk.getReferenceTo(index), Player.getComponentType());
        if (player == null) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        // Cancel the default interaction and open the collector UI,
        // passing the block position so the page can scan around itself
        event.setCancelled(true);
        Vector3i blockPos = event.getTargetBlock();
        player.getPageManager().openCustomPage(ref, store,
                new CollectorUI(playerRef, player.getWorld(), blockPos.x, blockPos.y, blockPos.z));
    }
}