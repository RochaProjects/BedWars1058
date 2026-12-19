package rocha.minigames;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import rocha.aura.api.extension.ExtensionContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Old Rocha menu structure, restored: main (BedWars / Duelo 1v1 /
 * FFA / Sair), BedWars (Solo / Duplas / Trios / Mapas / Voltar /
 * Sair), FFA modes and duel modes, same slots and icons as the old
 * profile. Java chest and Bedrock form share order and actions;
 * lore is short with real counts (maps/queue/playing), never raw
 * ids or invented numbers.
 */
public final class MinigamesMenu implements Listener {

    private record Entry(int slot, Material icon, String title,
                         List<String> lore, String action) {}

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final MinigameService service;
    private final BedrockForms forms;

    public MinigamesMenu(ExtensionContext context, MinigamesLang lang,
                         MinigameService service, BedrockForms forms) {
        this.context = context;
        this.lang = lang;
        this.service = service;
        this.forms = forms;
    }

    private static final class Holder implements InventoryHolder {
        private Inventory inventory;
        private final Map<Integer, String> actions =
                new LinkedHashMap<>();
        @Override public Inventory getInventory() { return inventory; }
    }

    // ---- screens (old slots/icons) ----

    public void open(Player player) {
        List<Entry> entries = List.of(
                new Entry(11, Material.RED_BED,
                        lang.tr("menu.bedwars"),
                        lore("menu.bedwars-lore", "players",
                                service.bedwarsPlayerCount()),
                        "bedwars"),
                new Entry(13, Material.DIAMOND_SWORD,
                        lang.tr("menu.duel"),
                        lore("menu.duel-lore", "players",
                                service.duelPlayerCount()),
                        "duel"),
                new Entry(15, Material.IRON_SWORD,
                        lang.tr("menu.ffa"),
                        lore("menu.ffa-lore", "players",
                                ffaPlayers()),
                        "ffa"),
                new Entry(22, Material.OAK_DOOR,
                        lang.tr("menu.leave"),
                        lore("menu.leave-lore"), "leave"));
        show(player, "menu.title", "menu.content", entries);
    }

    public void openBedwars(Player player) {
        List<Entry> entries = new ArrayList<>();
        entries.add(groupEntry(10, "solo", "menu.solo"));
        entries.add(groupEntry(13, "doubles", "menu.duplas"));
        entries.add(groupEntry(16, "trios", "menu.trios"));
        entries.add(new Entry(22, Material.OAK_SIGN,
                lang.tr("menu.maps"), lore("menu.maps-lore"), "maps"));
        entries.add(new Entry(18, Material.ARROW,
                lang.tr("menu.back"), List.of(), "main"));
        entries.add(new Entry(26, Material.OAK_DOOR,
                lang.tr("menu.leave"), List.of(), "leave"));
        show(player, "menu.bedwars-title", "menu.bedwars-content",
                entries);
    }

    private Entry groupEntry(int slot, String group, String titleKey) {
        return new Entry(slot, Material.RED_BED, lang.tr(titleKey),
                lore("menu.group-lore",
                        "maps", Integer.toString(
                                service.bedwarsGroupMaps(group)),
                        "players", Integer.toString(
                                service.bedwarsGroupPlayers(group))),
                "bw:" + group);
    }

    private void openMaps(Player player) {
        List<Entry> entries = new ArrayList<>();
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22,
                23, 24, 25};
        int i = 0;
        for (ArenaDef def : service.bedwarsArenas()) {
            if (i >= slots.length) break;
            entries.add(new Entry(slots[i++], Material.RED_BED,
                    def.displayName(),
                    lore("menu.map-lore",
                            "group", groupLabel(def.group()),
                            "players", Integer.toString(
                                    service.bedwars()
                                            .arenaPlayerCount(def.id()))),
                    "bwmap:" + def.id()));
        }
        if (entries.isEmpty())
            entries.add(new Entry(13, Material.BARRIER,
                    lang.tr("bedwars.arena-unavailable"),
                    List.of(), "bedwars"));
        entries.add(new Entry(18, Material.ARROW,
                lang.tr("menu.back"), List.of(), "bedwars"));
        entries.add(new Entry(26, Material.OAK_DOOR,
                lang.tr("menu.leave"), List.of(), "leave"));
        show(player, "menu.maps-title", "menu.maps-content", entries);
    }

    public void openFfa(Player player) {
        show(player, "menu.ffa-title", "menu.ffa-content",
                modeEntries(false));
    }

    public void openDuelModes(Player player) {
        show(player, "menu.duel-title", "menu.duel-content",
                modeEntries(true));
    }

    /** Old FFA/duel mode screens: modes at 10/13/16, back, leave. */
    private List<Entry> modeEntries(boolean duel) {
        List<Entry> entries = new ArrayList<>();
        int[] slots = {10, 13, 16, 11, 14, 15};
        int i = 0;
        for (var mode : service.config().ffaModes()) {
            if (i >= slots.length) break;
            int players = duel
                    ? service.duelQueueCount(mode.id())
                    : service.ffaPlayerCount(mode.id());
            entries.add(new Entry(slots[i++], icon(mode.icon()),
                    mode.display(),
                    lore(duel ? "menu.duel-mode-lore"
                                    : "menu.mode-lore",
                            "players", Integer.toString(players)),
                    (duel ? "duelmode:" : "ffa:") + mode.id()));
        }
        if (entries.isEmpty())
            entries.add(new Entry(13, Material.BARRIER,
                    lang.tr("ffa.arena-unavailable", "mode", "FFA"),
                    List.of(), "main"));
        entries.add(new Entry(18, Material.ARROW,
                lang.tr("menu.back"), List.of(), "main"));
        entries.add(new Entry(26, Material.OAK_DOOR,
                lang.tr("menu.leave"), List.of(), "leave"));
        return entries;
    }

    private int ffaPlayers() {
        int count = 0;
        for (var mode : service.config().ffaModes())
            count += service.ffaPlayerCount(mode.id());
        return count;
    }

    private String groupLabel(String group) {
        return switch (BedwarsEngine.groupKey(group)) {
            case "solo" -> MinigamesLang.plain(lang.tr("menu.solo"));
            case "doubles" ->
                    MinigamesLang.plain(lang.tr("menu.duplas"));
            case "trios" -> MinigamesLang.plain(lang.tr("menu.trios"));
            default -> group;
        };
    }

    private Material icon(String name) {
        Material material = Material.matchMaterial(
                name == null ? "" : name);
        return material == null ? Material.IRON_SWORD : material;
    }

    private List<String> lore(String key, String... tokens) {
        List<String> lines = new ArrayList<>();
        for (String line : lang.tr(key, tokens).split("\n"))
            if (!line.isBlank() && lines.size() < 2) lines.add(line);
        return lines;
    }

    private List<String> lore(String key, String token, int value) {
        return lore(key, token, Integer.toString(value));
    }

    // ---- rendering: same entries, chest or Bedrock form ----

    private void show(Player player, String titleKey,
                      String contentKey, List<Entry> entries) {
        if (context.isBedrockPlayer(player)) {
            List<String> buttons = new ArrayList<>();
            for (Entry entry : entries)
                buttons.add(MinigamesLang.plain(entry.title()));
            buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
            if (forms.openSimpleForm(player,
                    MinigamesLang.plain(lang.tr(titleKey)),
                    MinigamesLang.plain(lang.tr(contentKey)),
                    buttons, index -> runOnPlayerThread(player, () -> {
                        if (index >= 0 && index < entries.size())
                            act(player, entries.get(index).action());
                    })))
                return;
        }
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, 27,
                lang.tr(titleKey));
        holder.inventory = inventory;
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ",
                List.of());
        for (int slot = 0; slot < inventory.getSize(); slot++)
            inventory.setItem(slot, filler);
        for (Entry entry : entries) {
            inventory.setItem(entry.slot(),
                    item(entry.icon(), entry.title(), entry.lore()));
            holder.actions.put(entry.slot(), entry.action());
        }
        player.openInventory(inventory);
    }

    private ItemStack item(Material material, String name,
                           List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void act(Player player, String action) {
        if (action.startsWith("bwmap:"))
            service.enterBedwars(player, action.substring(6));
        else if (action.startsWith("bw:"))
            service.enterBedwars(player, action.substring(3));
        else if (action.startsWith("ffa:"))
            service.enterFfa(player, action.substring(4));
        else if (action.startsWith("duelmode:"))
            service.duel().openSelector(player, action.substring(9));
        else switch (action) {
            case "main" -> open(player);
            case "bedwars" -> openBedwars(player);
            case "maps" -> openMaps(player);
            case "ffa" -> openFfa(player);
            case "duel" -> openDuelModes(player);
            case "leave" -> service.leaveToSurvival(player);
            default -> player.closeInventory();
        }
    }

    private void runOnPlayerThread(Player player, Runnable task) {
        try {
            player.getScheduler().run(context.plugin(),
                    scheduled -> task.run(), null);
        } catch (Throwable ignored) {
            Bukkit.getScheduler().runTask(context.plugin(), task);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder holder))
            return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        String action = holder.actions.get(event.getRawSlot());
        if (action == null) return;
        player.closeInventory();
        act(player, action);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
