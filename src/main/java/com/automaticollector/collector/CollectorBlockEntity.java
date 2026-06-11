package com.automaticollector.collector;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.logging.Level;

import com.automaticollector.AutomaticCollectorPlugin;

public class CollectorBlockEntity extends EntityEventSystem<EntityStore, UseBlockEvent.Pre> {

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
        // Check that the targeted block is our collector
        if (event.getBlockType() == null) return;
        if (!event.getBlockType().getId().equals("collector_block")) return;

        // Get the player
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;

        // Get the player reference component (modern replacement for getPlayerRef())
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        AutomaticCollectorPlugin.getInstance().getLogger().at(Level.INFO)
                .log("Click on Collector Block detected!");

        // Cancel the default interaction
        event.setCancelled(true);

        // Get the clicked block position
        org.joml.Vector3i blockPos = event.getTargetBlock();

        // Open the UI with the collector position so it can scan around itself
        player.getPageManager().openCustomPage(ref, store,
                new CollectorUI(playerRef, player.getWorld(), blockPos.x, blockPos.y, blockPos.z));
    }
}