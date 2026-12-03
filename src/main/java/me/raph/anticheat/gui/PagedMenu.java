package me.raph.anticheat.gui;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.List;

/**
 * A six row menu showing a list of entries in its inner 7 x 4 area, one page at a time.
 *
 * <pre>
 * row 0   header ({@link #drawHeader()})
 * row 1-4 entries, columns 1 to 7
 * row 5   back 45, previous page 48, page info 49, next page 50, extra buttons ({@link #drawFooter()})
 * </pre>
 */
public abstract class PagedMenu<T> extends Menu {

    protected static final int ROWS = 6;
    protected static final int FOOTER = (ROWS - 1) * 9;
    private static final int[] CONTENT = contentSlots();

    private int page;

    protected PagedMenu(GuiManager gui, Player viewer, String title) {
        super(gui, viewer, ROWS, title);
    }

    private static int[] contentSlots() {
        List<Integer> slots = new ArrayList<>();
        for (int row = 1; row < ROWS - 1; row++) {
            for (int column = 1; column < 8; column++) {
                slots.add(row * 9 + column);
            }
        }
        return slots.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Every entry, in display order. Read on each redraw.
     */
    protected abstract List<T> entries();

    protected abstract Icon icon(T entry);

    protected abstract void onClick(T entry, ClickType click);

    /**
     * Shown alone in the middle when there is no entry.
     */
    protected abstract Icon empty();

    /**
     * Row 0. Slots left empty become border panes.
     */
    protected void drawHeader() {
    }

    /**
     * Free slots of the last row: 46, 47, 51, 52, 53. Slots left empty become border panes.
     */
    protected void drawFooter() {
    }

    /**
     * Lore of the page info item in the middle of the last row.
     */
    protected void describe(Icon info, List<T> entries) {
    }

    /**
     * The menu the back arrow returns to.
     */
    protected abstract Menu parent();

    protected abstract String parentName();

    @Override
    protected final void draw() {
        drawHeader();
        List<T> entries = entries();
        int pages = Math.max(1, (entries.size() + CONTENT.length - 1) / CONTENT.length);
        page = Math.clamp(page, 0, pages - 1);

        int from = page * CONTENT.length;
        for (int i = 0; i < CONTENT.length && from + i < entries.size(); i++) {
            T entry = entries.get(from + i);
            set(CONTENT[i], icon(entry), click -> onClick(entry, click));
        }
        if (entries.isEmpty()) {
            set(22, empty());
        }

        back(FOOTER, this::parent, parentName());
        if (page > 0) {
            set(FOOTER + 3, Icon.of(Material.SPECTRAL_ARROW).name("Previous page", Icon.ACCENT), click -> {
                page--;
                clickSound();
            });
        }
        Icon info = Icon.of(Material.BOOK).name("Page " + (page + 1) + " of " + pages, Icon.ACCENT);
        describe(info, entries);
        set(FOOTER + 4, info);
        if (page < pages - 1) {
            set(FOOTER + 5, Icon.of(Material.SPECTRAL_ARROW).name("Next page", Icon.ACCENT), click -> {
                page++;
                clickSound();
            });
        }
        drawFooter();
        border(Material.BLACK_STAINED_GLASS_PANE);
    }
}
