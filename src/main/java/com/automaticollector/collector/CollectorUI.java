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
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo;
import com.hypixel.hytale.server.core.ui.LocalizableString;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Interactive page of the collector block.
 *
 * Network design: a single chest scan happens when the page opens (and again
 * at collect time for safety). Category browsing and search both filter the
 * in-memory cache, so a typical session costs only a handful of UI events.
 */
public class CollectorUI extends InteractiveCustomUIPage<CollectorUI.CollectorEventData> {

    private final World world;
    private final int blockX, blockY, blockZ;

    // Cached scan result: itemId -> total quantity across all nearby chests
    private Map<String, Integer> cachedContents = Map.of();
    // Number of chests containing each item (used by the keep-one max)
    private Map<String, Integer> chestCountsByItem = Map.of();
    // Category -> (itemId -> quantity), categories sorted by item count desc
    private LinkedHashMap<String, TreeMap<String, Integer>> byCategory = new LinkedHashMap<>();

    // Server-side UI state
    private String currentCategory = null;
    private String selectedItemId = null;
    private boolean keepOneState = true; // matches the checkbox default in the .ui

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

        // Single scan on page open; all later filtering uses the caches
        refreshCaches(ChestScanner.scanAround(world, blockX, blockY, blockZ));

        commandBuilder.set("#CategoryDropdown.Entries", buildCategoryEntries());

        // Category selection -> server fills the item list
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.ValueChanged,
                "#CategoryDropdown",
                EventData.of("@Category", "#CategoryDropdown.Value"),
                false
        );

        // Keep-one toggle -> server updates the displayed max
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.ValueChanged,
                "#KeepOneCheckbox",
                EventData.of("@KeepOneToggled", "#KeepOneCheckbox.Value"),
                false
        );

        // Search validated with Enter only (no per-keystroke traffic)
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.Validating,
                "#SearchInput",
                EventData.of("@Query", "#SearchInput.Value"),
                false
        );

        // Collect: the desired quantity is read client-side at click time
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

        // Keep-one checkbox toggled: remember the state and refresh the max display
        if (data.keepOneToggled != null) {
            keepOneState = data.keepOneToggled;
            if (selectedItemId != null) {
                UICommandBuilder update = new UICommandBuilder();
                update.set("#MaxQuantityLabel.Text", "/ " + computeMax(selectedItemId));
                sendUpdate(update, false);
            }
            return;
        }

        // Category selected: fill the item list with that category's items
        if (data.category != null) {
            currentCategory = data.category;
            UICommandBuilder update = new UICommandBuilder();
            UIEventBuilder events = new UIEventBuilder();
            buildItemList(update, events, data.category);
            sendUpdate(update, events, false);
            return;
        }

        // Search validated (Enter key)
        if (data.query != null) {
            UICommandBuilder update = new UICommandBuilder();
            UIEventBuilder events = new UIEventBuilder();
            buildSearchList(update, events, data.query.trim());
            sendUpdate(update, events, false);
            return;
        }

        // Item selected from the list
        if (data.selected != null) {
            selectItem(data.selected);
            return;
        }

        // Collect button
        if ("collect".equals(data.action)) {
            handleCollect(ref, store, data);
        }
    }

    /** Validates the request, performs the transfer and refreshes the UI. */
    private void handleCollect(
            @Nonnull Ref<EntityStore> ref,
            @Nonnull Store<EntityStore> store,
            @Nonnull CollectorEventData data
    ) {
        if (selectedItemId == null || data.quantity == null) return;
        int requested = data.quantity;
        if (requested <= 0) return;

        // Single source of truth, maintained by the checkbox toggle event
        boolean keepOne = keepOneState;

        // Server-side clamp: never trust the client input
        requested = Math.min(requested, computeMax(selectedItemId));
        if (requested <= 0) return;

        // Fresh scan at collect time: chest contents may have changed
        // since the page was opened (other players, sorting systems...)
        ChestScanner.ScanResult scan = ChestScanner.scanAround(world, blockX, blockY, blockZ);

        int delivered = ItemCollector.collect(
                scan.containers(), selectedItemId, requested, keepOne, ref, store);

        // Refresh all caches and the visible UI
        refreshCaches(scan);
        UICommandBuilder update = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        update.set("#SelectionInfo.Text", "Collected " + delivered + "x");
        if (currentCategory != null) {
            buildItemList(update, events, currentCategory);
        }
        update.set("#MaxQuantityLabel.Text", "/ " + computeMax(selectedItemId));
        sendUpdate(update, events, false);
    }

    /** Rebuilds every cache (contents, per-chest counts, categories) from a scan. */
    private void refreshCaches(@Nonnull ChestScanner.ScanResult scan) {
        cachedContents = ChestScanner.aggregateContents(scan.containers());

        Map<String, Integer> counts = new HashMap<>();
        for (ItemContainer container : scan.containers()) {
            Set<String> seen = new HashSet<>();
            container.forEach((slot, stack) -> {
                if (stack != null && !stack.isEmpty()) seen.add(stack.getItemId());
            });
            seen.forEach(id -> counts.merge(id, 1, Integer::sum));
        }
        chestCountsByItem = counts;

        TreeMap<String, TreeMap<String, Integer>> grouped = new TreeMap<>();
        for (Map.Entry<String, Integer> e : cachedContents.entrySet()) {
            grouped.computeIfAbsent(lookupCategory(e.getKey()), k -> new TreeMap<>())
                    .put(e.getKey(), e.getValue());
        }
        byCategory = grouped.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
    }

    /** Builds the category dropdown entries, using official translation keys. */
    private ObjectList<DropdownEntryInfo> buildCategoryEntries() {
        ObjectList<DropdownEntryInfo> entries = new ObjectArrayList<>();
        for (Map.Entry<String, TreeMap<String, Integer>> cat : byCategory.entrySet()) {
            entries.add(new DropdownEntryInfo(categoryLabel(cat.getKey()), cat.getKey()));
        }
        return entries;
    }

    /** Shows all items of a category in the list. */
    private void buildItemList(@Nonnull UICommandBuilder cb, @Nonnull UIEventBuilder eb, @Nonnull String category) {
        TreeMap<String, Integer> items = byCategory.get(category);
        fillItemList(cb, eb, items != null ? items : Map.of());
    }

    /** Shows search results in the list (the list scrolls, so no result cap). */
    private void buildSearchList(@Nonnull UICommandBuilder cb, @Nonnull UIEventBuilder eb, @Nonnull String query) {
        String lowerQuery = query.toLowerCase();
        TreeMap<String, Integer> matches = new TreeMap<>();
        if (!lowerQuery.isEmpty()) {
            for (Map.Entry<String, Integer> e : cachedContents.entrySet()) {
                if (e.getKey().toLowerCase().contains(lowerQuery)) {
                    matches.put(e.getKey(), e.getValue());
                }
            }
        }
        fillItemList(cb, eb, matches);
    }

    /** Renders icon rows (icon + translated name + quantity) into #ItemList. */
    private void fillItemList(
            @Nonnull UICommandBuilder commandBuilder,
            @Nonnull UIEventBuilder eventBuilder,
            @Nonnull Map<String, Integer> items
    ) {
        commandBuilder.clear("#ItemList");

        int i = 0;
        for (Map.Entry<String, Integer> item : items.entrySet()) {
            String selector = "#ItemList[" + i + "]";
            commandBuilder.append("#ItemList", "Pages/ItemRow.ui");
            commandBuilder.set(selector + " #Icon.ItemId", item.getKey());

            Item asset = Item.getAssetMap().getAsset(item.getKey());
            if (asset != null) {
                commandBuilder.set(selector + " #Name.TextSpans", asset.getTranslationMessage());
            } else {
                // Custom server items may lack a translation: show the raw id
                commandBuilder.set(selector + " #Name.Text", item.getKey());
            }

            commandBuilder.set(selector + " #Quantity.Text", "x" + item.getValue());
            eventBuilder.addEventBinding(
                    CustomUIEventBindingType.Activating,
                    selector,
                    EventData.of("Selected", item.getKey()),
                    false
            );
            i++;
        }
    }

    /** Updates the selection state, icon, name and max quantity display. */
    private void selectItem(@Nonnull String itemId) {
        if (!cachedContents.containsKey(itemId)) return;

        selectedItemId = itemId;
        UICommandBuilder update = new UICommandBuilder();

        update.set("#SelectionIcon.ItemId", itemId);
        Item asset = Item.getAssetMap().getAsset(itemId);
        if (asset != null) {
            update.set("#SelectionInfo.TextSpans", asset.getTranslationMessage());
        } else {
            update.set("#SelectionInfo.Text", itemId);
        }

        update.set("#MaxQuantityLabel.Text", "/ " + computeMax(itemId));
        sendUpdate(update, false);
    }

    /** Computes the collectable max for an item, honoring the keep-one state. */
    private int computeMax(@Nonnull String itemId) {
        Integer available = cachedContents.get(itemId);
        if (available == null) return 0;
        return keepOneState
                ? Math.max(0, available - chestCountsByItem.getOrDefault(itemId, 0))
                : available;
    }

    /**
     * Primary category of an item. Items without categories (e.g. some custom
     * server items) fall back to "Misc" so they always stay visible.
     */
    private String lookupCategory(@Nonnull String itemId) {
        Item item = Item.getAssetMap().getAsset(itemId);
        if (item == null) return "Misc";
        String[] categories = item.getCategories();
        if (categories == null || categories.length == 0) return "Misc";
        return categories[0];
    }

    /** Maps "Blocks.Rocks" to the official translation key "server.ui.itemcategory.rocks". */
    private LocalizableString categoryLabel(@Nonnull String category) {
        String suffix = category.contains(".")
                ? category.substring(category.lastIndexOf('.') + 1)
                : category;
        return LocalizableString.fromMessageId("server.ui.itemcategory." + suffix.toLowerCase());
    }

    /** Event payload decoded from the client UI bindings. */
    public static class CollectorEventData {
        public static final BuilderCodec<CollectorEventData> CODEC =
                BuilderCodec.builder(CollectorEventData.class, CollectorEventData::new)
                        .addField(new KeyedCodec<>("Action", Codec.STRING),
                                (d, v) -> d.action = v, d -> d.action)
                        .addField(new KeyedCodec<>("@Query", Codec.STRING),
                                (d, v) -> d.query = v, d -> d.query)
                        .addField(new KeyedCodec<>("Selected", Codec.STRING),
                                (d, v) -> d.selected = v, d -> d.selected)
                        .addField(new KeyedCodec<>("@KeepOneToggled", Codec.BOOLEAN),
                                (d, v) -> d.keepOneToggled = v, d -> d.keepOneToggled)
                        .addField(new KeyedCodec<>("@Quantity", Codec.INTEGER),
                                (d, v) -> d.quantity = v, d -> d.quantity)
                        .addField(new KeyedCodec<>("@Category", Codec.STRING),
                                (d, v) -> d.category = v, d -> d.category)
                        .build();

        public String action;
        public String query;
        public String selected;
        public Integer quantity;
        public Boolean keepOneToggled;
        public String category;
    }
}