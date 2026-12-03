package me.raph.anticheat.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the items shown in menus: a name, lore lines, an optional glint, and nothing else in the tooltip.
 * Text is never italic unless asked for.
 */
public final class Icon {

    /**
     * Accent colour of the menus.
     */
    public static final TextColor ACCENT = TextColor.color(0x4FD1C5);
    public static final TextColor LABEL = NamedTextColor.GRAY;
    public static final TextColor MUTED = NamedTextColor.DARK_GRAY;
    public static final TextColor ON = NamedTextColor.GREEN;
    public static final TextColor OFF = NamedTextColor.RED;

    private final Material material;
    private final List<Component> lore = new ArrayList<>();
    private Component name = Component.empty();
    private boolean glow;
    private int amount = 1;
    private boolean hideTooltip;
    private @Nullable OfflinePlayer owner;

    private Icon(Material material) {
        this.material = material;
    }

    public static Icon of(Material material) {
        return new Icon(material);
    }

    /**
     * A background pane with no tooltip at all.
     */
    public static ItemStack filler(Material pane) {
        Icon icon = new Icon(pane);
        icon.hideTooltip = true;
        return icon.build();
    }

    private static Component plain(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public Icon name(String text, TextColor color) {
        return name(Component.text(text, color));
    }

    public Icon name(Component name) {
        this.name = name;
        return this;
    }

    public Icon lore(String text, TextColor color) {
        return lore(Component.text(text, color));
    }

    public Icon lore(Component line) {
        lore.add(line);
        return this;
    }

    /**
     * A {@code label: value} line, label in gray and value in {@code color}.
     */
    public Icon stat(String label, String value, TextColor color) {
        return lore(Component.text(label + ": ", LABEL).append(Component.text(value, color)));
    }

    /**
     * A line saying what a click does, for example {@code "Left-click", "to enable"}.
     */
    public Icon action(String click, String what) {
        return lore(Component.text("▸ ", ACCENT).append(Component.text(click, NamedTextColor.YELLOW))
                                               .append(Component.text(" " + what, LABEL)));
    }

    public Icon blank() {
        return lore(Component.empty());
    }

    public Icon glow(boolean glow) {
        this.glow = glow;
        return this;
    }

    /**
     * Stack size, clamped to 1..64. Useful to show a small number at a glance.
     */
    public Icon amount(int amount) {
        this.amount = Math.clamp(amount, 1, 64);
        return this;
    }

    /**
     * The head of {@code player}, when the material is {@link Material#PLAYER_HEAD}.
     */
    public Icon head(OfflinePlayer player) {
        this.owner = player;
        return this;
    }

    public ItemStack build() {
        ItemStack item = ItemStack.of(material, amount);
        item.editMeta(meta -> {
            if (hideTooltip) {
                meta.setHideTooltip(true);
                return;
            }
            meta.displayName(plain(name));
            if (!lore.isEmpty()) {
                meta.lore(lore.stream().map(Icon::plain).toList());
            }
            if (glow) {
                meta.setEnchantmentGlintOverride(true);
            }
            meta.addItemFlags(ItemFlag.values());
            if (owner != null && meta instanceof SkullMeta skull) {
                skull.setOwningPlayer(owner);
            }
        });
        return item;
    }
}
