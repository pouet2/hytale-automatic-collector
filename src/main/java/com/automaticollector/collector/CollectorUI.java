package com.automaticollector.collector;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo;
import com.hypixel.hytale.server.core.ui.LocalizableString;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.automaticollector.AutomaticCollectorPlugin;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;

public class CollectorUI extends InteractiveCustomUIPage<CollectorUI.CollectorEventData> {

    private final World world;
    private final int blockX, blockY, blockZ;

    // Cached scan result: itemId -> total quantity. Filled once on page open.
    // All searches filter this cache: no rescan, no extra spatial queries.
    private Map<String, Integer> cachedContents = Map.of();

    // Currently selected item (server-side state)
    private String selectedItemId = null;

    public CollectorUI(@Nonnull PlayerRef playerRef, @Nonnull World world, int blockX, int blockY, int blockZ) {
        super(playerRef, CustomPageLifetime.CanDismiss, CollectorEventData.CODEC);
        this.world = world;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
    }

    @Override
    public void build(
            @Nonnull Ref<EntityStore> ref,
            @Nonnull UICommandBuilder commandBuilder,
            @Nonnull UIEventBuilder eventBuilder,
            @Nonnull Store<EntityStore> store
    ) {
        commandBuilder.append("Pages/collector_page.ui");

        // Single scan on page open, cached for all later filtering
        ChestScanner.ScanResult scan = ChestScanner.scanAround(world, blockX, blockY, blockZ);
        cachedContents = ChestScanner.aggregateContents(scan.containers());

        // Populate the dropdown, grouped by item category
        commandBuilder.set("#ItemDropdown.Entries", buildDropdownEntries());

        // Dropdown selection -> server stores the selected item
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.ValueChanged,
                "#ItemDropdown",
                EventData.of("@Selected", "#ItemDropdown.Value"),
                false
        );

        // Search validated with Enter only (no per-keystroke traffic)
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.Validating,
                "#SearchInput",
                EventData.of("@Query", "#SearchInput.Value"),
                false
        );

        // Collect: sends the desired quantity, read client-side at click time
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.Activating,
                "#CollectButton",
                new EventData()
                        .append("Action", "collect")
                        .append("@Quantity", "#QuantityInput.Value"),
                false
        );
    }

    @Override
    public void handleDataEvent(
            @Nonnull Ref<EntityStore> ref,
            @Nonnull Store<EntityStore> store,
            CollectorEventData data
    ) {
        super.handleDataEvent(ref, store, data);

        // Search validated (Enter key)
        if (data.query != null) {
            UICommandBuilder update = new UICommandBuilder();
            UIEventBuilder events = new UIEventBuilder();
            buildSearchResults(update, events, data.query.trim());
            sendUpdate(update, events, false);
            return;
        }

        // Item selected (from dropdown or search result)
        if (data.selected != null) {
            selectItem(data.selected);
            return;
        }

        // Collect button
        if ("collect".equals(data.action)) {
            if (selectedItemId == null) return;

            int requested;
            try {
                requested = Integer.parseInt(data.quantity.trim());
            } catch (Exception e) {
                return; // invalid input, ignore
            }
            if (requested <= 0) return;

            // Fresh scan at collect time: chest contents may have changed
            // since the page was opened (other players, hoppers, etc.)
            ChestScanner.ScanResult scan = ChestScanner.scanAround(world, blockX, blockY, blockZ);

            int delivered = ItemCollector.collect(
                    scan.containers(), selectedItemId, requested, ref, store);

            // Refresh the cache and the UI feedback
            cachedContents = ChestScanner.aggregateContents(scan.containers());
            UICommandBuilder update = new UICommandBuilder();
            update.set("#SelectionInfo.Text",
                    "Collected " + delivered + "x " + selectedItemId);
            update.set("#ItemDropdown.Entries", buildDropdownEntries());
            sendUpdate(update, false);
            return;
        }
    }

    /**
     * Builds the dropdown entries from the cached scan,
     * grouped and sorted by item category.
     */
    private ObjectList<DropdownEntryInfo> buildDropdownEntries() {
        // TreeMap sorts categories alphabetically
        TreeMap<String, TreeMap<String, Integer>> grouped = new TreeMap<>();
        for (Map.Entry<String, Integer> e : cachedContents.entrySet()) {
            String category = lookupCategory(e.getKey());
            grouped.computeIfAbsent(category, k -> new TreeMap<>())
                    .put(e.getKey(), e.getValue());
        }

        ObjectList<DropdownEntryInfo> entries = new ObjectArrayList<>();
        for (Map.Entry<String, TreeMap<String, Integer>> cat : grouped.entrySet()) {
            for (Map.Entry<String, Integer> item : cat.getValue().entrySet()) {
                String label = "[" + cat.getKey() + "] " + item.getKey() + " (x" + item.getValue() + ")";
                entries.add(new DropdownEntryInfo(
                        LocalizableString.fromString(label),
                        item.getKey()
                ));
            }
        }
        return entries;
    }

    /**
     * Looks up the primary category of an item.
     * Items without categories (e.g. some custom server items) fall back to "Misc"
     * so they always stay visible to the player.
     */
    private String lookupCategory(String itemId) {
        Item item = Item.getAssetMap().getAsset(itemId);
        if (item == null) return "Misc";
        String[] categories = item.getCategories();
        if (categories == null || categories.length == 0) return "Misc";
        return categories[0];
    }

    /**
     * Fills the results list from a search query, filtering the cache only.
     * Results are clickable buttons that select the item.
     */
    private void buildSearchResults(
            @Nonnull UICommandBuilder commandBuilder,
            @Nonnull UIEventBuilder eventBuilder,
            @Nonnull String query
    ) {
        commandBuilder.clear("#ResultsList");
        if (query.isEmpty()) return;

        String lowerQuery = query.toLowerCase();
        int i = 0;
        for (Map.Entry<String, Integer> e : cachedContents.entrySet()) {
            if (!e.getKey().toLowerCase().contains(lowerQuery)) continue;

            String selector = "#ResultsList[" + i + "]";
            commandBuilder.append("#ResultsList", "Common/TextButton.ui");
            commandBuilder.set(selector + " #Button.Text", e.getKey() + " (x" + e.getValue() + ")");
            eventBuilder.addEventBinding(
                    CustomUIEventBindingType.Activating,
                    selector + " #Button",
                    EventData.of("Selected", e.getKey()),   // <- correction ici ("Selected" sans @)
                    false
            );
            i++;
            if (i >= 8) break; // keep the list short, the search can be refined
        }
    }

    /** Updates the selection state and the info label. */
    private void selectItem(@Nonnull String itemId) {
        Integer available = cachedContents.get(itemId);
        if (available == null) return;

        selectedItemId = itemId;
        UICommandBuilder update = new UICommandBuilder();
        update.set("#SelectionInfo.Text", itemId + " — available: " + available);
        sendUpdate(update, false);
    }

    public static class CollectorEventData {
        public static final BuilderCodec<CollectorEventData> CODEC =
                BuilderCodec.builder(CollectorEventData.class, CollectorEventData::new)
                        .addField(new KeyedCodec<>("Action", Codec.STRING),
                                (d, v) -> d.action = v, d -> d.action)
                        .addField(new KeyedCodec<>("@Query", Codec.STRING),
                                (d, v) -> d.query = v, d -> d.query)
                        .addField(new KeyedCodec<>("@Selected", Codec.STRING),
                                (d, v) -> d.selected = v, d -> d.selected)
                        .addField(new KeyedCodec<>("Selected", Codec.STRING),
                                (d, v) -> d.selected = v, d -> d.selected)
                        .addField(new KeyedCodec<>("@Quantity", Codec.STRING),
                                (d, v) -> d.quantity = v, d -> d.quantity)
                        .build();

        public String action;
        public String query;
        public String selected;
        public String quantity;
    }
}