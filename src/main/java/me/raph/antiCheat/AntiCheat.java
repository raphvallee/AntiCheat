package me.raph.antiCheat;

import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class AntiCheat extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().log(Level.ALL, "Hi");
    }

    @Override
    public void onDisable() {
        getLogger().log(Level.ALL, "Bye");
    }
}
