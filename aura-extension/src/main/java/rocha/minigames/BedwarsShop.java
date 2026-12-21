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
import java.util.UUID;

/**
 * BedWars item shop + team upgrades with Java/Bedrock parity: same
 * catalog, same order, same prices. Java gets a ChestGUI, Bedrock a
 * SimpleForm (ChestGUI fallback without Floodgate, which Geyser
 * still renders). Prices follow the master shop defaults; payment
 * is exact-count from the match inventory only, checked before any
 * item is granted, so a failed purchase changes nothing and a
 * successful one cannot duplicate (menu clicks/drags cancelled,
 * menu bound to its owner).
 */
final class BedwarsShop implements Listener {
    enum Kind {
        WOOL, CLAY, GLASS, WOOD, END_STONE, OBSIDIAN, LADDER,
        STONE_SWORD, IRON_SWORD, DIAMOND_SWORD, KNOCKBACK_STICK,
        CHAINMAIL_ARMOR, IRON_ARMOR, DIAMOND_ARMOR,
        SHEARS, PICKAXE, AXE, BOW, ARROWS,
        GOLDEN_APPLE, ENDER_PEARL, TNT, FIREBALL, WATER_BUCKET,
        SPEED_POTION, JUMP_POTION, INVISIBILITY_POTION,
        MAGIC_MILK, SPONGE, TRACKER
    }

    record ShopItem(Kind kind, String nameKey, int price,
                    MatchRules.Currency currency, Material icon) {}

    enum Upgrade { SHARPNESS, PROTECTION, HASTE, FORGE, HEAL_POOL,
            TRAP }

    record UpgradeDef(Upgrade upgrade, String nameKey, Material icon,
                      int[] diamondCosts) {
        int maxLevel() { return diamondCosts.length; }
        int cost(int currentLevel) {
            return currentLevel >= diamondCosts.length ? -1
                    : diamondCosts[currentLevel];
        }
    }

    /** Engine side of a purchase: tiers, team upgrades, granting. */
    interface Host {
        boolean canShop(Player player);
        Material teamWool(Player player);
        boolean canReceive(Player player, ShopItem item);
        void grant(Player player, ShopItem item);
        int upgradeLevel(Player player, Upgrade upgrade);
        void grantUpgrade(Player player, Upgrade upgrade);
    }

    static final List<ShopItem> CATALOG = List.of(
            new ShopItem(Kind.WOOL, "shop.wool", 4,
                    MatchRules.Currency.IRON, Material.WHITE_WOOL),
            new ShopItem(Kind.CLAY, "shop.clay", 12,
                    MatchRules.Currency.IRON,
                    Material.ORANGE_TERRACOTTA),
            new ShopItem(Kind.GLASS, "shop.glass", 12,
                    MatchRules.Currency.IRON, Material.GLASS),
            new ShopItem(Kind.WOOD, "shop.wood", 4,
                    MatchRules.Currency.GOLD, Material.OAK_WOOD),
            new ShopItem(Kind.END_STONE, "shop.end-stone", 24,
                    MatchRules.Currency.IRON, Material.END_STONE),
            new ShopItem(Kind.OBSIDIAN, "shop.obsidian", 4,
                    MatchRules.Currency.EMERALD, Material.OBSIDIAN),
            new ShopItem(Kind.LADDER, "shop.ladder", 4,
                    MatchRules.Currency.IRON, Material.LADDER),
            new ShopItem(Kind.STONE_SWORD, "shop.stone-sword", 10,
                    MatchRules.Currency.IRON, Material.STONE_SWORD),
            new ShopItem(Kind.IRON_SWORD, "shop.iron-sword", 7,
                    MatchRules.Currency.GOLD, Material.IRON_SWORD),
            new ShopItem(Kind.DIAMOND_SWORD, "shop.diamond-sword", 4,
                    MatchRules.Currency.EMERALD,
                    Material.DIAMOND_SWORD),
            new ShopItem(Kind.KNOCKBACK_STICK, "shop.knockback-stick",
                    10, MatchRules.Currency.GOLD, Material.STICK),
            new ShopItem(Kind.CHAINMAIL_ARMOR, "shop.chainmail-armor",
                    40, MatchRules.Currency.IRON,
                    Material.CHAINMAIL_CHESTPLATE),
            new ShopItem(Kind.IRON_ARMOR, "shop.iron-armor", 12,
                    MatchRules.Currency.GOLD,
                    Material.IRON_CHESTPLATE),
            new ShopItem(Kind.DIAMOND_ARMOR, "shop.diamond-armor", 6,
                    MatchRules.Currency.EMERALD,
                    Material.DIAMOND_CHESTPLATE),
            new ShopItem(Kind.SHEARS, "shop.shears", 20,
                    MatchRules.Currency.IRON, Material.SHEARS),
            new ShopItem(Kind.PICKAXE, "shop.pickaxe", 10,
                    MatchRules.Currency.IRON, Material.WOODEN_PICKAXE),
            new ShopItem(Kind.AXE, "shop.axe", 10,
                    MatchRules.Currency.IRON, Material.WOODEN_AXE),
            new ShopItem(Kind.BOW, "shop.bow", 12,
                    MatchRules.Currency.GOLD, Material.BOW),
            new ShopItem(Kind.ARROWS, "shop.arrows", 2,
                    MatchRules.Currency.GOLD, Material.ARROW),
            new ShopItem(Kind.GOLDEN_APPLE, "shop.golden-apple", 3,
                    MatchRules.Currency.GOLD, Material.GOLDEN_APPLE),
            new ShopItem(Kind.ENDER_PEARL, "shop.ender-pearl", 4,
                    MatchRules.Currency.EMERALD, Material.ENDER_PEARL),
            new ShopItem(Kind.TNT, "shop.tnt", 4,
                    MatchRules.Currency.GOLD, Material.TNT),
            new ShopItem(Kind.FIREBALL, "shop.fireball", 40,
                    MatchRules.Currency.IRON, Material.FIRE_CHARGE),
            new ShopItem(Kind.WATER_BUCKET, "shop.water-bucket", 4,
                    MatchRules.Currency.GOLD, Material.WATER_BUCKET),
            new ShopItem(Kind.SPEED_POTION, "shop.speed-potion", 1,
                    MatchRules.Currency.EMERALD, Material.POTION),
            new ShopItem(Kind.JUMP_POTION, "shop.jump-potion", 1,
                    MatchRules.Currency.EMERALD, Material.POTION),
            new ShopItem(Kind.INVISIBILITY_POTION,
                    "shop.invisibility-potion", 2,
                    MatchRules.Currency.EMERALD, Material.POTION),
            new ShopItem(Kind.MAGIC_MILK, "shop.magic-milk", 4,
                    MatchRules.Currency.GOLD, Material.MILK_BUCKET),
            new ShopItem(Kind.SPONGE, "shop.sponge", 3,
                    MatchRules.Currency.GOLD, Material.SPONGE),
            // Tracker compass is bought, never a starting item (the
            // master start kit is wooden sword + leather armor and
            // its shop.yml has no tracker; an owner shop.yml entry
            // utility-category...tracker overrides this price).
            new ShopItem(Kind.TRACKER, "shop.tracker", 2,
                    MatchRules.Currency.EMERALD, Material.COMPASS));

    static final List<UpgradeDef> UPGRADES = List.of(
            new UpgradeDef(Upgrade.SHARPNESS, "upgrade.sharpness",
                    Material.IRON_SWORD, new int[] {2, 4}),
            new UpgradeDef(Upgrade.PROTECTION, "upgrade.protection",
                    Material.IRON_CHESTPLATE, new int[] {2, 4, 8, 16}),
            new UpgradeDef(Upgrade.HASTE, "upgrade.haste",
                    Material.GOLDEN_PICKAXE, new int[] {2, 4}),
            new UpgradeDef(Upgrade.FORGE, "upgrade.forge",
                    Material.FURNACE, new int[] {2, 4, 6, 8}),
            new UpgradeDef(Upgrade.HEAL_POOL, "upgrade.heal-pool",
                    Material.BEACON, new int[] {1}),
            new UpgradeDef(Upgrade.TRAP, "upgrade.trap",
                    Material.TRIPWIRE_HOOK, new int[] {1}));

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final BedrockForms forms;
    private final Host host;
    private final List<ShopItem> catalog;
    private final List<UpgradeDef> upgrades;

    BedwarsShop(ExtensionContext context, MinigamesLang lang,
                BedrockForms forms, Host host,
                MinigamesConfig config) {
        this.context = context;
        this.lang = lang;
        this.forms = forms;
        this.host = host;
        // Owner prices from the old shop.yml/upgrades2.yml (legacy
        // file wins over seeded default) override the catalog.
        this.catalog = CATALOG.stream().map(item -> {
            var price = config.shopPrices().get(item.kind().name());
            return price == null ? item : new ShopItem(item.kind(),
                    item.nameKey(), price.cost(), price.currency(),
                    item.icon());
        }).toList();
        this.upgrades = UPGRADES.stream().map(def -> {
            int[] costs = config.upgradeCosts()
                    .get(def.upgrade().name());
            return costs == null ? def : new UpgradeDef(
                    def.upgrade(), def.nameKey(), def.icon(), costs);
        }).toList();
    }

    List<ShopItem> catalog() { return catalog; }
    List<UpgradeDef> upgrades() { return upgrades; }

    static Material currencyMaterial(MatchRules.Currency currency) {
        return switch (currency) {
            case IRON -> Material.IRON_INGOT;
            case GOLD -> Material.GOLD_INGOT;
            case DIAMOND -> Material.DIAMOND;
            case EMERALD -> Material.EMERALD;
        };
    }

    String currencyName(MatchRules.Currency currency) {
        return lang.tr("shop.currency-" + currency.name()
                .toLowerCase(java.util.Locale.ROOT));
    }

    // ---- payment (exact count, main inventory only) ----

    static int countCurrency(Player player, Material material) {
        int count = 0;
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < 36 && slot < contents.length; slot++) {
            ItemStack stack = contents[slot];
            if (stack != null && stack.getType() == material)
                count += stack.getAmount();
        }
        return count;
    }

    /** Takes exactly {@code amount}; caller checked canPay first. */
    static void takeCurrency(Player player, Material material,
                             int amount) {
        int left = amount;
        var inventory = player.getInventory();
        for (int slot = 0; slot < 36 && left > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.getType() != material)
                continue;
            int take = Math.min(left, stack.getAmount());
            left -= take;
            if (take >= stack.getAmount()) inventory.setItem(slot, null);
            else stack.setAmount(stack.getAmount() - take);
        }
    }

    // ---- menus ----

    static final class Holder implements InventoryHolder {
        private final UUID owner;
        private final boolean upgrades;
        private Inventory inventory;

        Holder(UUID owner, boolean upgrades) {
            this.owner = owner;
            this.upgrades = upgrades;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    /**
     * True for this shop's own Java menus. The engine's
     * InventoryOpen guard must let these through: without it the
     * guard cancelled the shop/upgrades chest for Java players
     * while the Bedrock form (no inventory) opened fine.
     */
    static boolean isMenuHolder(InventoryHolder holder) {
        return holder instanceof Holder;
    }

    void openShop(Player player) {
        if (!host.canShop(player)) {
            player.sendMessage(lang.tr("bedwars.shop-unavailable"));
            return;
        }
        if (context.isBedrockPlayer(player) && openShopForm(player))
            return;
        openShopChest(player);
    }

    void openUpgrades(Player player) {
        if (!host.canShop(player)) {
            player.sendMessage(lang.tr("bedwars.shop-unavailable"));
            return;
        }
        if (context.isBedrockPlayer(player)
                && openUpgradesForm(player))
            return;
        openUpgradesChest(player);
    }

    private String priceLine(int price, MatchRules.Currency currency) {
        return lang.tr("shop.price", "price", Integer.toString(price),
                "currency", currencyName(currency));
    }

    private boolean openShopForm(Player player) {
        List<String> buttons = new ArrayList<>();
        for (ShopItem item : catalog)
            buttons.add(MinigamesLang.plain(lang.tr(item.nameKey()))
                    + " - " + MinigamesLang.plain(
                            priceLine(item.price(), item.currency())));
        buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("shop.title")),
                MinigamesLang.plain(lang.tr("shop.content")),
                buttons, index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < catalog.size()) {
                        buy(player, catalog.get(index));
                        if (host.canShop(player)) openShop(player);
                    }
                }));
    }

    private boolean openUpgradesForm(Player player) {
        List<String> buttons = new ArrayList<>();
        for (UpgradeDef def : upgrades) {
            int level = host.upgradeLevel(player, def.upgrade());
            int cost = def.cost(level);
            buttons.add(MinigamesLang.plain(lang.tr(def.nameKey()))
                    + " " + level + "/" + def.maxLevel()
                    + (cost < 0 ? " - " + MinigamesLang.plain(
                            lang.tr("upgrade.max"))
                            : " - " + MinigamesLang.plain(priceLine(
                                    cost, MatchRules.Currency
                                            .DIAMOND))));
        }
        buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("upgrade.title")),
                MinigamesLang.plain(lang.tr("upgrade.content")),
                buttons, index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < upgrades.size()) {
                        buyUpgrade(player, upgrades.get(index));
                        if (host.canShop(player)) openUpgrades(player);
                    }
                }));
    }

    private void openShopChest(Player player) {
        Holder holder = new Holder(player.getUniqueId(), false);
        Inventory inventory = Bukkit.createInventory(holder, 54,
                lang.tr("shop.title"));
        holder.inventory = inventory;
        for (int i = 0; i < catalog.size(); i++) {
            ShopItem item = catalog.get(i);
            Material icon = item.kind() == Kind.WOOL
                    ? host.teamWool(player) : item.icon();
            inventory.setItem(i, display(icon, lang.tr(item.nameKey()),
                    List.of(priceLine(item.price(), item.currency()),
                            lang.tr("shop.click-buy"))));
        }
        inventory.setItem(53, display(Material.BARRIER,
                lang.tr("menu.close"), List.of()));
        player.openInventory(inventory);
    }

    private void openUpgradesChest(Player player) {
        Holder holder = new Holder(player.getUniqueId(), true);
        Inventory inventory = Bukkit.createInventory(holder, 27,
                lang.tr("upgrade.title"));
        holder.inventory = inventory;
        for (int i = 0; i < upgrades.size(); i++) {
            UpgradeDef def = upgrades.get(i);
            int level = host.upgradeLevel(player, def.upgrade());
            int cost = def.cost(level);
            List<String> lore = new ArrayList<>();
            lore.add(lang.tr("upgrade.level", "level",
                    Integer.toString(level), "max",
                    Integer.toString(def.maxLevel())));
            lore.add(cost < 0 ? lang.tr("upgrade.max")
                    : priceLine(cost, MatchRules.Currency.DIAMOND));
            inventory.setItem(10 + i, display(def.icon(),
                    lang.tr(def.nameKey()), lore));
        }
        inventory.setItem(26, display(Material.BARRIER,
                lang.tr("menu.close"), List.of()));
        player.openInventory(inventory);
    }

    private ItemStack display(Material material, String name,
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

    // ---- purchase ----

    void buy(Player player, ShopItem item) {
        if (!host.canShop(player)) return;
        Material currency = currencyMaterial(item.currency());
        int held = countCurrency(player, currency);
        if (!MatchRules.canPay(held, item.price())) {
            player.sendMessage(lang.tr("shop.not-enough",
                    "price", Integer.toString(item.price()),
                    "currency", currencyName(item.currency())));
            return;
        }
        // Host explains refusals (full inventory, tier owned).
        if (!host.canReceive(player, item)) return;
        takeCurrency(player, currency, item.price());
        host.grant(player, item);
        player.sendMessage(lang.tr("shop.bought",
                "item", MinigamesLang.plain(lang.tr(item.nameKey()))));
    }

    void buyUpgrade(Player player, UpgradeDef def) {
        if (!host.canShop(player)) return;
        int level = host.upgradeLevel(player, def.upgrade());
        int cost = def.cost(level);
        if (cost < 0) {
            player.sendMessage(lang.tr("upgrade.max"));
            return;
        }
        int held = countCurrency(player, Material.DIAMOND);
        if (!MatchRules.canPay(held, cost)) {
            player.sendMessage(lang.tr("shop.not-enough",
                    "price", Integer.toString(cost),
                    "currency",
                    currencyName(MatchRules.Currency.DIAMOND)));
            return;
        }
        takeCurrency(player, Material.DIAMOND, cost);
        host.grantUpgrade(player, def.upgrade());
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder holder))
            return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!holder.owner.equals(player.getUniqueId())) return;
        int slot = event.getRawSlot();
        if (holder.upgrades) {
            if (slot == 26) {
                player.closeInventory();
                return;
            }
            int index = slot - 10;
            if (index >= 0 && index < upgrades.size()) {
                buyUpgrade(player, upgrades.get(index));
                if (host.canShop(player)) openUpgradesChest(player);
            }
        } else {
            if (slot == 53) {
                player.closeInventory();
                return;
            }
            if (slot >= 0 && slot < catalog.size()) {
                buy(player, catalog.get(slot));
                // Refresh prices/wool in place; menu stays open.
                if (host.canShop(player)
                        && player.getOpenInventory().getTopInventory()
                                .getHolder() instanceof Holder)
                    openShopChest(player);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }

    private void runOnPlayerThread(Player player, Runnable task) {
        try {
            player.getScheduler().run(context.plugin(),
                    scheduled -> task.run(), null);
        } catch (Throwable ignored) {
            Bukkit.getScheduler().runTask(context.plugin(), task);
        }
    }
}
