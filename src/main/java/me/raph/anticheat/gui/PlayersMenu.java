package me.raph.anticheat.gui;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.data.PlayerData;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Every tracked player, highest total VL first, with their ping and worst checks. Click one to inspect them.
 */
final class PlayersMenu extends PagedMenu<PlayerData> {

    private static final int TOP_CHECKS = 3;

    PlayersMenu(GuiManager gui, Player viewer) {
        super(gui, viewer, "Players");
    }

    static double totalVl(PlayerData data) {
        double total = 0.0;
        for (Check check : data.checks()) {
            total += check.vl();
        }
        return total;
    }

    static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public boolean live() {
        return true;
    }

    @Override
    protected List<PlayerData> entries() {
        return gui.players().all().stream()
                  .filter(data -> !data.isRemoved())
                  .sorted(Comparator.comparingDouble(PlayersMenu::totalVl).reversed()
                                    .thenComparing(PlayerData::name, String.CASE_INSENSITIVE_ORDER))
                  .toList();
    }

    @Override
    protected Icon icon(PlayerData data) {
        double total = totalVl(data);
        Icon icon = Icon.of(Material.PLAYER_HEAD).head(data.player())
                        .name(data.name(), total > 0.0 ? NamedTextColor.GOLD : NamedTextColor.WHITE)
                        .stat("Ping", data.latency().pingMillis() + " ms", NamedTextColor.WHITE)
                        .stat("Total VL", format(total), total > 0.0 ? NamedTextColor.GOLD : Icon.ON);
        List<Check> worst = data.checks().stream()
                                .filter(check -> check.vl() > 0.0)
                                .sorted(Comparator.comparingDouble(Check::vl).reversed())
                                .limit(TOP_CHECKS)
                                .toList();
        for (Check check : worst) {
            icon.lore("  " + check.id() + " " + format(check.vl()), NamedTextColor.GOLD);
        }
        if (data.isBypassing()) {
            icon.lore("Bypass on: never punished", NamedTextColor.AQUA);
        }
        return icon.blank().action("Click", "to inspect");
    }

    @Override
    protected void onClick(PlayerData data, ClickType click) {
        clickSound();
        open(new PlayerMenu(gui, viewer, data.uuid()));
    }

    @Override
    protected Icon empty() {
        return Icon.of(Material.BARRIER).name("Nobody is tracked", Icon.OFF);
    }

    @Override
    protected void describe(Icon info, List<PlayerData> entries) {
        long flagged = entries.stream().filter(data -> totalVl(data) > 0.0).count();
        info.stat("Tracked", String.valueOf(entries.size()), NamedTextColor.WHITE)
            .stat("With VL", String.valueOf(flagged), flagged == 0 ? Icon.ON : NamedTextColor.GOLD);
    }

    @Override
    protected Menu parent() {
        return new MainMenu(gui, viewer);
    }

    @Override
    protected String parentName() {
        return "the control panel";
    }
}
