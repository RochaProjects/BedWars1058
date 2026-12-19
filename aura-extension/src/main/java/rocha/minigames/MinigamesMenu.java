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
import java.util.List;

/**
 * Mode selector with Java/Bedrock parity: same options, same order,
 * same actions. Java gets a ChestGUI; Bedrock gets a SimpleForm when
 * Floodgate is on this backend and the same ChestGUI otherwise
 * (Geyser renders it). Card text stays short (title + up to 2 lore
 * lines of real data, never raw ids).
 */
public final class MinigamesMenu implements Listener {
    enum Action { MACE, BEDWARS, DUEL, LOBBY, LEAVE, STATS, CLOSE }

    private record Entry(Action action, Material icon, String titleKey,
                         String loreKey) {}

    private static final List<Entry> ENTRIES = List.of(
            new Entry(Action.MACE, Material.MACE, "menu.mace",
                    "menu.mace-lore"),
            new Entry(Action.BEDWARS, Material.RED_BED, "menu.bedwars",
                    "menu.bedwars-lore"),
            new Entry(Action.DUEL, Material.IRON_SWORD, "menu.duel",
                    "menu.duel-lore"),
            new Entry(Action.LOBBY, Material.COMPASS, "menu.lobby",
                    "menu.lobby-lore"),
            new Entry(Action.STATS, Material.PLAYER_HEAD, "menu.stats",
                    "menu.stats-lore"),
            new Entry(Action.LEAVE, Material.OAK_DOOR, "menu.leave",
                    "menu.leave-lore"));

    private static final int[] SLOTS = {10, 12, 14, 16, 21, 23};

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
        @Override public Inventory getInventory() { return inventory; }
    }

    public void open(Player player) {
        if (context.isBedrockPlayer(player) && openForm(player)) return;
        openChest(player);
    }

    private String[] tokens(Player player) {
        var stats = service.stats(player.getUniqueId());
        return new String[] {
                "level", Integer.toString(stats.level()),
                "kills", Integer.toString(stats.kills()),
                "deaths", Integer.toString(stats.deaths()),
                "players", Integer.toString(service.macePlayerCount()),
                "bedwarsplayers", Integer.toString(
                        service.bedwarsPlayerCount()),
                "duelplayers", Integer.toString(
                        service.duelPlayerCount())};
    }

    private boolean openForm(Player player) {
        String[] tokens = tokens(player);
        List<String> buttons = new ArrayList<>();
        for (Entry entry : ENTRIES)
            buttons.add(MinigamesLang.plain(
                    lang.tr(entry.titleKey(), tokens)));
        buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("menu.title")),
                MinigamesLang.plain(lang.tr("menu.content", tokens)),
                buttons, index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < ENTRIES.size())
                        act(player, ENTRIES.get(index).action());
                }));
    }

    private void openChest(Player player) {
        String[] tokens = tokens(player);
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, 27,
                lang.tr("menu.title"));
        holder.inventory = inventory;
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ",
                List.of());
        for (int slot = 0; slot < inventory.getSize(); slot++)
            inventory.setItem(slot, filler);
        for (int i = 0; i < ENTRIES.size(); i++) {
            Entry entry = ENTRIES.get(i);
            List<String> lore = new ArrayList<>();
            for (String line : lang.tr(entry.loreKey(), tokens)
                    .split("\n"))
                if (lore.size() < 2) lore.add(line);
            inventory.setItem(SLOTS[i], item(entry.icon(),
                    lang.tr(entry.titleKey(), tokens), lore));
        }
        inventory.setItem(26, item(Material.BARRIER,
                lang.tr("menu.close"), List.of()));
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

    private void act(Player player, Action action) {
        switch (action) {
            case MACE -> service.enterMace(player);
            case BEDWARS -> service.enterBedwars(player, null);
            case DUEL -> service.enterDuel(player);
            case LOBBY -> service.enterLobby(player);
            case LEAVE -> service.leaveToSurvival(player);
            case STATS -> service.sendStats(player);
            case CLOSE -> player.closeInventory();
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
        if (!(event.getInventory().getHolder() instanceof Holder))
            return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        if (slot == 26) {
            player.closeInventory();
            return;
        }
        for (int i = 0; i < SLOTS.length; i++) {
            if (SLOTS[i] == slot) {
                player.closeInventory();
                act(player, ENTRIES.get(i).action());
                return;
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
