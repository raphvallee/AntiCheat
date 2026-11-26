package me.raph.antiCheat;

import org.bukkit.plugin.java.JavaPlugin;

public final class AntiCheat extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("Hi");
    }

    @Override
    public void onDisable() {
        getLogger().info("Bye");
    }
}
