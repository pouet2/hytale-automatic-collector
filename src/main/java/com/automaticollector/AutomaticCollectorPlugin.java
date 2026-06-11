package com.automaticollector;
import com.automaticollector.collector.CollectorBlockEntity;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import java.util.logging.Level;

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
        getLogger().at(Level.INFO).log("AutomaticCollector : setup !");
    }

    @Override
    protected void start() {
        getLogger().at(Level.INFO).log("AutomaticCollector : démarré !");
    }

    @Override
    protected void shutdown() {
        getLogger().at(Level.INFO).log("AutomaticCollector : arrêté !");
    }
}