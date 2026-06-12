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
    private Map<String, Integer> chestCountsByItem = Map.of();
    // Hierarchical cache: category -> (itemId -> quantity), categories sorted by item count desc
    private java.util.LinkedHashMap<String, TreeMap<String, Integer>> byCategory = new java.util.LinkedHashMap<>();

    // Currently browsed category (server-side state)
    private String currentCategory = null;

    // Currently selected item (server-side state)
    private String selectedItemId = null;

    // Server-side state of the keep-one checkbox (default: enabled, matches the UI)
    private boolean keepOneState = true;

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
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (ItemContainer c : scan.containers()) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            c.forEach((slot, stack) -> {
                if (stack != null && !stack.isEmpty()) seen.add(stack.getItemId());
            });
            seen.forEach(id -> counts.merge(id, 1, Integer::sum));
        }
        chestCountsByItem = counts;

        rebuildCategoryCache();

        // Checkbox to always keep at least one item in each chest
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

        // Collect: sends the desired quantity, read client-side at click time
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.Activating,
                "#CollectButton",
                new EventData()
                        .append("Action", "collect")
                        .append("@Quantity", "#QuantityInput.Value"),
                false
        );

        // Populate the category dropdown
        commandBuilder.set("#CategoryDropdown.Entries", buildCategoryEntries());

        // Category selection -> server fills the item dropdown
        eventBuilder.addEventBinding(
                CustomUIEventBindingType.ValueChanged,
                "#CategoryDropdown",
                EventData.of("@Category", "#CategoryDropdown.Value"),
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

        // Category selected: fill the item dropdown with that category's items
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

            if (data.quantity == null) return;
            int requested = data.quantity;
            if (requested <= 0) return;

            // Keep-one: single source of truth is the server-side state,
            // maintained by the checkbox toggle event
            boolean keepOne = keepOneState;

            // Server-side clamp: never trust the client input
            requested = Math.min(requested, computeMax(selectedItemId));
            if (requested <= 0) return;

            // Fresh scan at collect time: chest contents may have changed
            ChestScanner.ScanResult scan = ChestScanner.scanAround(world, blockX, blockY, blockZ);

            int delivered = ItemCollector.collect(
                    scan.containers(), selectedItemId, requested, keepOne, ref, store);

            // Refresh the cache and the UI feedback
            cachedContents = ChestScanner.aggregateContents(scan.containers());
            rebuildCategoryCache();
            UICommandBuilder update = new UICommandBuilder();
            UIEventBuilder events = new UIEventBuilder();
            update.set("#SelectionInfo.Text", "Collected " + delivered + "x " + selectedItemId);
            //update.set("#CategoryDropdown.Entries", buildCategoryEntries());
            if (currentCategory != null) {
                buildItemList(update, events, currentCategory);
            }
            update.set("#MaxQuantityLabel.Text", "/ " + computeMax(selectedItemId));
            sendUpdate(update, events, false);
            return;
        }
    }

    /**
     * Builds the dropdown entries from the cached scan,
     * grouped and sorted by item category.
     */
    private ObjectList<DropdownEntryInfo> buildCategoryEntries() {
        ObjectList<DropdownEntryInfo> entries = new ObjectArrayList<>();
        for (Map.Entry<String, TreeMap<String, Integer>> cat : byCategory.entrySet()) {
            entries.add(new DropdownEntryInfo(
                    categoryLabel(cat.getKey()),
                    cat.getKey()
            ));
        }
        return entries;
    }

    /** Fills the item list with icon rows for the given category. */
    /** Fills the item list with icon rows for the given category. */
    private void buildItemList(
            @Nonnull UICommandBuilder commandBuilder,
            @Nonnull UIEventBuilder eventBuilder,
            @Nonnull String category
    ) {
        commandBuilder.clear("#ItemList");
        TreeMap<String, Integer> items = byCategory.get(category);
        if (items == null) return;

        int i = 0;
        for (Map.Entry<String, Integer> item : items.entrySet()) {
            String selector = "#ItemList[" + i + "]";
            commandBuilder.append("#ItemList", "Pages/ItemRow.ui");
            commandBuilder.set(selector + " #Icon.ItemId", item.getKey());

            // Translated display name, with raw ID fallback for custom items
            Item asset = Item.getAssetMap().getAsset(item.getKey());
            if (asset != null) {
                commandBuilder.set(selector + " #Name.TextSpans", asset.getTranslationMessage());
            } else {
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
        if (!cachedContents.containsKey(itemId)) return;

        selectedItemId = itemId;
        UICommandBuilder update = new UICommandBuilder();
        Item asset = Item.getAssetMap().getAsset(itemId);
        if (asset != null) {
            update.set("#SelectionInfo.TextSpans", asset.getTranslationMessage());
        } else {
            update.set("#SelectionInfo.Text", itemId);
        }
        update.set("#MaxQuantityLabel.Text", "/ " + computeMax(itemId));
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
                        .addField(new KeyedCodec<>("@KeepOneToggled", Codec.BOOLEAN),
                                (d, v) -> d.keepOneToggled = v, d -> d.keepOneToggled)
                        .addField(new KeyedCodec<>("Selected", Codec.STRING),
                                (d, v) -> d.selected = v, d -> d.selected)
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

    /** Computes the collectable max for an item, honoring the keep-one state. */
    private int computeMax(@Nonnull String itemId) {
        Integer available = cachedContents.get(itemId);
        if (available == null) return 0;
        return keepOneState
                ? Math.max(0, available - chestCountsByItem.getOrDefault(itemId, 0))
                : available;
    }

    private void rebuildCategoryCache() {
        TreeMap<String, TreeMap<String, Integer>> grouped = new TreeMap<>();
        for (Map.Entry<String, Integer> e : cachedContents.entrySet()) {
            grouped.computeIfAbsent(lookupCategory(e.getKey()), k -> new TreeMap<>())
                    .put(e.getKey(), e.getValue());
        }
        byCategory = grouped.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()))
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, java.util.LinkedHashMap::new));
    }

    private LocalizableString categoryLabel(String category) {
        // "Blocks.Rocks" -> "rocks" -> "ui.itemcategory.rocks"
        String suffix = category.contains(".")
                ? category.substring(category.lastIndexOf('.') + 1)
                : category;
        return LocalizableString.fromMessageId("server.ui.itemcategory." + suffix.toLowerCase());
    }


}