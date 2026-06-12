package com.automaticollector.collector;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.inventory.transaction.ItemStackSlotTransaction;
import com.hypixel.hytale.server.core.inventory.transaction.ItemStackTransaction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Removes a requested quantity of an item from a set of containers
 * and gives it to a player. Never destroys items: anything that does
 * not fit in the player's inventory is returned to its source container.
 */
public class ItemCollector {

    /** Slot snapshot used to plan removals without mutating during iteration. */
    private record SlotEntry(short slot, int quantity) {}

    /**
     * Collects up to {@code requested} items of {@code itemId} from the given
     * containers into the player's inventory.
     *
     * @param keepOne when true, always leaves at least one matching item in
     *                each chest so external sorting systems keep working
     * @return the quantity actually delivered to the player
     */
    public static int collect(
            @Nonnull List<ItemContainer> containers,
            @Nonnull String itemId,
            int requested,
            boolean keepOne,
            @Nonnull Ref<EntityStore> playerRef,
            @Nonnull ComponentAccessor<EntityStore> accessor
    ) {
        int delivered = 0;
        int remaining = requested;

        for (ItemContainer container : containers) {
            if (remaining <= 0) break;

            List<SlotEntry> matchingSlots = new ArrayList<>();
            container.forEach((slot, stack) -> {
                if (stack == null || stack.isEmpty()) return;
                if (!stack.getItemId().equals(itemId)) return;
                matchingSlots.add(new SlotEntry(slot, stack.getQuantity()));
            });
            if (matchingSlots.isEmpty()) continue;

            // With keep-one: leave at least 1 item of this type in this chest
            int containerTotal = matchingSlots.stream().mapToInt(SlotEntry::quantity).sum();
            int takeableFromContainer = keepOne ? containerTotal - 1 : containerTotal;
            if (takeableFromContainer <= 0) continue;


            for (SlotEntry entry : matchingSlots) {
                if (remaining <= 0 || takeableFromContainer <= 0) break;

                int toTake = Math.min(Math.min(remaining, takeableFromContainer), entry.quantity());

                // Remove from the chest
                ItemStackSlotTransaction removal =
                        container.removeItemStackFromSlot(entry.slot(), toTake);
                ItemStack removed = extractRemoved(removal, itemId, toTake);
                if (removed == null || removed.isEmpty()) continue;

                // Give to the player
                ItemStackTransaction give = Player.giveItem(removed, playerRef, accessor);
                if (!give.succeeded()) {
                    // Player inventory is full: return everything to the chest and stop
                    container.addItemStack(removed);
                    return delivered;
                }

                ItemStack leftover = give.getRemainder();
                int given = removed.getQuantity()
                        - (leftover == null || leftover.isEmpty() ? 0 : leftover.getQuantity());

                if (leftover != null && !leftover.isEmpty()) {
                    // Partial fit: return the leftover, no point continuing
                    container.addItemStack(leftover);
                    delivered += given;
                    return delivered;
                }

                delivered += given;
                remaining -= given;
                takeableFromContainer -= given;
            }
        }
        return delivered;
    }

    /** Computes the actually removed stack from the removal transaction. */
    private static ItemStack extractRemoved(
            ItemStackSlotTransaction removal, String itemId, int requested) {
        ItemStack remainder = removal.getRemainder();
        int notRemoved = (remainder == null || remainder.isEmpty()) ? 0 : remainder.getQuantity();
        int actuallyRemoved = requested - notRemoved;
        if (actuallyRemoved <= 0) return null;
        return new ItemStack(itemId, actuallyRemoved);
    }
}