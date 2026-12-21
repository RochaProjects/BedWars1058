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
                         List<String> lore, String action,
                         String bedrockIcon, String subtitle) {
        Entry(int slot, Material icon, String title,
              List<String> lore, String action) {
            this(slot, icon, title, lore, action, "", "");
        }
        Entry withForm(String bedrockIcon, String subtitle) {
            return new Entry(slot, icon, title, lore, action,
                    bedrockIcon, subtitle);
        }
    }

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
                        "bedwars").withForm(
                                "textures/items/bed_red.png",
                                lang.tr("menu.bedwars-subtitle")),
                new Entry(13, Material.DIAMOND_SWORD,
                        lang.tr("menu.duel"),
                        lore("menu.duel-lore", "players",
                                service.duelPlayerCount()),
                        "duel").withForm(
                                "textures/items/diamond_sword.png",
                                lang.tr("menu.duel-subtitle")),
                new Entry(15, Material.IRON_SWORD,
                        lang.tr("menu.ffa"),
                        lore("menu.ffa-lore", "players",
                                ffaPlayers()),
                        "ffa").withForm(
                                "textures/items/iron_sword.png",
                                lang.tr("menu.ffa-subtitle")),
                new Entry(22, Material.OAK_DOOR,
                        lang.tr("menu.leave"),
                        lore("menu.leave-lore"), "leave")
                        .withForm("textures/items/door_wood.png",
                                lang.tr("menu.leave-subtitle")));
        show(player, "menu.title", "menu.content", entries);
    }

    public void openBedwars(Player player) {
        List<Entry> entries = new ArrayList<>();
        entries.add(groupEntry(10, "solo", "menu.solo"));
        entries.add(groupEntry(13, "doubles", "menu.duplas"));
        entries.add(groupEntry(16, "trios", "menu.trios"));
        entries.add(new Entry(22, Material.OAK_SIGN,
                lang.tr("menu.maps"), lore("menu.maps-lore"), "maps")
                .withForm("textures/items/sign.png",
                        lang.tr("menu.maps-subtitle")));
        entries.add(new Entry(18, Material.ARROW,
                lang.tr("menu.back"), List.of(), "main"));
        entries.add(new Entry(26, Material.OAK_DOOR,
                lang.tr("menu.leave"), List.of(), "leave"));
        show(player, "menu.bedwars-title", "menu.bedwars-content",
                entries);
    }

    private Entry groupEntry(int slot, String group, String titleKey) {
        int maps = service.bedwarsGroupMaps(group);
        int queue = service.bedwarsGroupQueue(group);
        int players = service.bedwarsGroupPlayers(group);
        return new Entry(slot, Material.RED_BED, lang.tr(titleKey),
                lore("menu.group-lore",
                        "maps", Integer.toString(maps),
                        "queue", Integer.toString(queue),
                        "players", Integer.toString(players)),
                "bw:" + group).withForm(
                        "textures/items/bed_red.png",
                        MinigamesLang.plain(lang.tr(
                                "menu.group-lore",
                                "maps", Integer.toString(maps),
                                "queue", Integer.toString(queue),
                                "players",
                                Integer.toString(players))));
    }

    private void openMaps(Player player) {
        openMaps(player, 0);
    }

    /** Archive map picker: 7 per page, slots 10-16, oak sign. */
    private void openMaps(Player player, int page) {
        List<ArenaDef> arenas = service.bedwarsArenas();
        int pages = Math.max(1, (arenas.size() + 6) / 7);
        int safe = Math.max(0, Math.min(page, pages - 1));
        List<Entry> entries = new ArrayList<>();
        int from = safe * 7;
        int to = Math.min(arenas.size(), from + 7);
        for (int i = from; i < to; i++) {
            ArenaDef def = arenas.get(i);
            String status = MinigamesLang.plain(lang.tr(
                    "menu.status-" + service.bedwarsArenaStatus(
                            def.id())));
            String[] tokens = {
                    "group", groupLabel(def.group()),
                    "queue", Integer.toString(
                            service.bedwarsArenaQueue(def.id())),
                    "players", Integer.toString(
                            service.bedwars()
                                    .arenaPlayerCount(def.id())),
                    "status", status};
            entries.add(new Entry(10 + (i - from), Material.OAK_SIGN,
                    "§c" + def.displayName(),
                    lore("menu.map-lore", tokens),
                    "bwmap:" + def.id()).withForm(
                            "textures/items/sign.png",
                            MinigamesLang.plain(lang.tr(
                                    "menu.map-lore", tokens))));
        }
        if (entries.isEmpty())
            entries.add(new Entry(13, Material.BARRIER,
                    lang.tr("bedwars.arena-unavailable"),
                    List.of(), "bedwars"));
        entries.add(new Entry(18, Material.ARROW,
                lang.tr("menu.back"), List.of(), "bedwars")
                .withForm("textures/ui/arrow_left.png", ""));
        if (safe > 0)
            entries.add(new Entry(19, Material.ARROW,
                    lang.tr("menu.previous"), List.of(),
                    "maps:" + (safe - 1))
                    .withForm("textures/ui/arrow_left.png", ""));
        if (safe + 1 < pages)
            entries.add(new Entry(25, Material.ARROW,
                    lang.tr("menu.next"), List.of(),
                    "maps:" + (safe + 1))
                    .withForm("textures/items/arrow.png", ""));
        entries.add(new Entry(26, Material.OAK_DOOR,
                lang.tr("menu.leave"), List.of(), "leave")
                .withForm("textures/items/door_wood.png",
                        lang.tr("menu.leave-subtitle")));
        show(player, lang.tr("menu.maps-title", "page",
                        Integer.toString(safe + 1), "pages",
                        Integer.toString(pages)),
                lang.tr("menu.maps-content"), entries, true);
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
        int[] slots = {10, 13, 16, 22, 24};
        int i = 0;
        for (var mode : service.config().ffaModes()) {
            if (i >= slots.length) break;
            int queue = duel
                    ? service.duelQueueCount(mode.id()) : 0;
            int players = duel
                    ? service.duelPlayingCount(mode.id())
                    : service.ffaPlayerCount(mode.id());
            String[] tokens = {"queue", Integer.toString(queue),
                    "players", Integer.toString(players)};
            String loreKey = duel ? "menu.duel-mode-lore"
                    : "menu.mode-lore";
            entries.add(new Entry(slots[i++], icon(mode.icon()),
                    mode.display(), lore(loreKey, tokens),
                    (duel ? "duelmode:" : "ffa:") + mode.id())
                    .withForm(BedwarsShop.bedrockIcon(
                                    icon(mode.icon()),
                                    "textures/items/iron_sword.png"),
                            MinigamesLang.plain(
                                    lang.tr(loreKey, tokens))));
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
            if (!line.isBlank() && lines.size() < 5) lines.add(line);
        return lines;
    }

    private List<String> lore(String key, String token, int value) {
        return lore(key, token, Integer.toString(value));
    }

    // ---- rendering: same entries, chest or Bedrock form ----

    private void show(Player player, String titleKey,
                      String contentKey, List<Entry> entries) {
        show(player, lang.tr(titleKey), lang.tr(contentKey),
                entries, false);
    }

    private void show(Player player, String title, String content,
                      List<Entry> entries, boolean rawTitle) {
        if (context.isBedrockPlayer(player)) {
            List<String> buttons = new ArrayList<>();
            List<String> icons = new ArrayList<>();
            for (Entry entry : entries) {
                String label = MinigamesLang.plain(entry.title());
                String subtitle = MinigamesLang.plain(
                        entry.subtitle());
                if (!subtitle.isBlank())
                    label += "\n" + subtitle;
                buttons.add(label);
                icons.add(entry.bedrockIcon().isBlank()
                        ? BedwarsShop.bedrockIcon(entry.icon(),
                                "textures/items/iron_sword.png")
                        : entry.bedrockIcon());
            }
            if (forms.openSimpleForm(player,
                    MinigamesLang.plain(title),
                    MinigamesLang.plain(content),
                    buttons, icons,
                    index -> runOnPlayerThread(player, () -> {
                        if (index >= 0 && index < entries.size())
                            act(player, entries.get(index).action());
                    })))
                return;
        }
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, 27,
                title);
        holder.inventory = inventory;
        // Archive Java menus have no filler panes.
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
        else if (action.startsWith("maps:"))
            openMaps(player, Integer.parseInt(action.substring(5)));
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
