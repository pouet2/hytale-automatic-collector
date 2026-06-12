package com.automaticollector;

import com.automaticollector.collector.CollectorBlockEntity;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;

import java.util.logging.Level;

/**
 * Entry point of the Automatic Collector plugin.
 *
 * Registers the collector block interaction system. The collector block lets
 * players search and retrieve items from all nearby chests through a custom
 * UI, mirroring the chest discovery behavior of vanilla crafting benches.
 */
public class AutomaticCollectorPlugin extends JavaPlugin {

    private static AutomaticCollectorPlugin instance;

    public AutomaticCollectorPlugin(JavaPluginInit init) {
        super(init);
        instance = this;
    }

    public static AutomaticCollectorPlugin getInstance() {
        return instance;
    }

    @Override
    protected void setup() {
        getEntityStoreRegistry().registerSystem(new CollectorBlockEntity());
        getLogger().at(Level.INFO).log("AutomaticCollector enabled");
    }

    @Override
    protected void shutdown() {
        getLogger().at(Level.INFO).log("AutomaticCollector disabled");
    }
}