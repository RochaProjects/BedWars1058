package rocha.minigames;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Original BedWars1058 shop/upgrades layout restored from the
 * existing project (shop.yml + upgrades2.yml + ShopIndex/
 * ShopCategory/UpgradesIndex behaviour): quick-buy index, seven
 * categories in slots 1-7, separator row 9-17 with the selected
 * category marked green, contents in their configured slots,
 * shift-click quick-buy add/remove, upgrades in slots 10-16,
 * separator 18-26, trap queue 30-32 and the trap submenu.
 * Bedrock mirrors the Rocha BedrockFormsManager from the sent
 * archive: category form, then item form with icons/prices, and
 * the upgrades/traps forms in slot order. Payment is exact-count
 * from the match inventory, checked before granting.
 */
final class BedwarsShop implements Listener {
    enum Kind {
        WOOL, CLAY, GLASS, END_STONE, LADDER, WOOD, OBSIDIAN,
        STONE_SWORD, IRON_SWORD, DIAMOND_SWORD, KNOCKBACK_STICK,
        CHAINMAIL_ARMOR, IRON_ARMOR, DIAMOND_ARMOR,
        SHEARS, PICKAXE, AXE,
        ARROWS, BOW, BOW2, BOW3,
        SPEED_POTION, JUMP_POTION, INVISIBILITY_POTION,
        GOLDEN_APPLE, BEDBUG, DREAM_DEFENDER, FIREBALL, TNT,
        ENDER_PEARL, WATER_BUCKET, BRIDGE_EGG, MAGIC_MILK, SPONGE,
        TOWER, TRACKER
    }

    record Category(String id, String nameKey, int slot,
                    Material icon, String bedrockIcon) {}

    record ShopItem(Kind kind, String id, String category,
                    String nameKey, int slot, int price,
                    MatchRules.Currency currency, Material icon,
                    int amount) {
        ShopItem withPrice(int newPrice,
                           MatchRules.Currency newCurrency) {
            return new ShopItem(kind, id, category, nameKey, slot,
                    newPrice, newCurrency, icon, amount);
        }
    }

    enum Upgrade { SHARPNESS, PROTECTION, HASTE, FORGE, HEAL_POOL,
            DRAGON }

    record UpgradeDef(Upgrade upgrade, String nameKey, Material icon,
                      int slot, int[] diamondCosts) {
        int maxLevel() { return diamondCosts.length; }
        int cost(int currentLevel) {
            return currentLevel >= diamondCosts.length ? -1
                    : diamondCosts[currentLevel];
        }
    }

    enum Trap {
        BLINDNESS("base-trap-1", "upgrade.trap-blindness",
                Material.TRIPWIRE_HOOK, 10),
        COUNTER("base-trap-2", "upgrade.trap-counter",
                Material.FEATHER, 11),
        ALARM("base-trap-3", "upgrade.trap-alarm",
                Material.REDSTONE_TORCH, 12),
        MINER_FATIGUE("base-trap-4", "upgrade.trap-fatigue",
                Material.IRON_PICKAXE, 13);
        final String id;
        final String nameKey;
        final Material icon;
        final int slot;
        Trap(String id, String nameKey, Material icon, int slot) {
            this.id = id;
            this.nameKey = nameKey;
            this.icon = icon;
            this.slot = slot;
        }
        static Trap byId(String id) {
            for (Trap trap : values())
                if (trap.id.equals(id)) return trap;
            return null;
        }
    }

    interface Host {
        boolean canShop(Player player);
        Material teamWool(Player player);
        boolean canReceive(Player player, ShopItem item);
        void grant(Player player, ShopItem item);
        int upgradeLevel(Player player, Upgrade upgrade);
        void grantUpgrade(Player player, Upgrade upgrade);
        int toolTier(Player player, boolean pickaxe);
        Map<Integer, String> quickBuy(Player player);
        void setQuickBuy(Player player, int slot, String itemId);
        List<Trap> trapQueue(Player player);
        int trapPrice(Player player);
        int trapLimit();
        boolean grantTrap(Player player, Trap trap);
    }

    static final List<Category> CATEGORIES = List.of(
            new Category("blocks", "shop.category-blocks", 1,
                    Material.ORANGE_TERRACOTTA,
                    "textures/blocks/wool_colored_white.png"),
            new Category("melee", "shop.category-melee", 2,
                    Material.GOLDEN_SWORD,
                    "textures/items/diamond_sword.png"),
            new Category("armor", "shop.category-armor", 3,
                    Material.CHAINMAIL_BOOTS,
                    "textures/items/iron_chestplate.png"),
            new Category("tools", "shop.category-tools", 4,
                    Material.STONE_PICKAXE,
                    "textures/items/iron_pickaxe.png"),
            new Category("ranged", "shop.category-ranged", 5,
                    Material.BOW, "textures/items/bow_standby.png"),
            new Category("potions", "shop.category-potions", 6,
                    Material.BREWING_STAND,
                    "textures/items/potion_bottle_heal.png"),
            new Category("utility", "shop.category-utility", 7,
                    Material.TNT, "textures/items/ender_pearl.png"));

    private static ShopItem item(Kind kind, String id, String category,
                                 int slot, int price,
                                 MatchRules.Currency currency,
                                 Material icon, int amount) {
        return new ShopItem(kind, id, category,
                "shop." + id, slot, price, currency, icon, amount);
    }

    static final List<ShopItem> CATALOG = List.of(
            item(Kind.WOOL, "wool", "blocks", 19, 4,
                    MatchRules.Currency.IRON, Material.WHITE_WOOL, 16),
            item(Kind.CLAY, "clay", "blocks", 20, 12,
                    MatchRules.Currency.IRON,
                    Material.ORANGE_TERRACOTTA, 16),
            item(Kind.GLASS, "glass", "blocks", 21, 12,
                    MatchRules.Currency.IRON, Material.GLASS, 4),
            item(Kind.END_STONE, "end-stone", "blocks", 22, 24,
                    MatchRules.Currency.IRON, Material.END_STONE, 16),
            item(Kind.LADDER, "ladder", "blocks", 23, 4,
                    MatchRules.Currency.IRON, Material.LADDER, 16),
            item(Kind.WOOD, "wood", "blocks", 24, 4,
                    MatchRules.Currency.GOLD, Material.OAK_WOOD, 16),
            item(Kind.OBSIDIAN, "obsidian", "blocks", 25, 4,
                    MatchRules.Currency.EMERALD, Material.OBSIDIAN, 4),
            item(Kind.STONE_SWORD, "stone-sword", "melee", 19, 10,
                    MatchRules.Currency.IRON, Material.STONE_SWORD, 1),
            item(Kind.IRON_SWORD, "iron-sword", "melee", 20, 7,
                    MatchRules.Currency.GOLD, Material.IRON_SWORD, 1),
            item(Kind.DIAMOND_SWORD, "diamond-sword", "melee", 21, 4,
                    MatchRules.Currency.EMERALD,
                    Material.DIAMOND_SWORD, 1),
            item(Kind.KNOCKBACK_STICK, "knockback-stick", "melee", 22,
                    10, MatchRules.Currency.GOLD, Material.STICK, 1),
            item(Kind.CHAINMAIL_ARMOR, "chainmail-armor", "armor", 19,
                    40, MatchRules.Currency.IRON,
                    Material.CHAINMAIL_BOOTS, 1),
            item(Kind.IRON_ARMOR, "iron-armor", "armor", 20, 12,
                    MatchRules.Currency.GOLD, Material.IRON_BOOTS, 1),
            item(Kind.DIAMOND_ARMOR, "diamond-armor", "armor", 21, 6,
                    MatchRules.Currency.EMERALD,
                    Material.DIAMOND_BOOTS, 1),
            item(Kind.SHEARS, "shears", "tools", 19, 20,
                    MatchRules.Currency.IRON, Material.SHEARS, 1),
            item(Kind.PICKAXE, "pickaxe", "tools", 20, 10,
                    MatchRules.Currency.IRON,
                    Material.WOODEN_PICKAXE, 1),
            item(Kind.AXE, "axe", "tools", 21, 10,
                    MatchRules.Currency.IRON, Material.WOODEN_AXE, 1),
            item(Kind.ARROWS, "arrows", "ranged", 19, 2,
                    MatchRules.Currency.GOLD, Material.ARROW, 8),
            item(Kind.BOW, "bow", "ranged", 20, 12,
                    MatchRules.Currency.GOLD, Material.BOW, 1),
            item(Kind.BOW2, "bow2", "ranged", 21, 24,
                    MatchRules.Currency.GOLD, Material.BOW, 1),
            item(Kind.BOW3, "bow3", "ranged", 22, 6,
                    MatchRules.Currency.EMERALD, Material.BOW, 1),
            item(Kind.SPEED_POTION, "speed-potion", "potions", 19, 1,
                    MatchRules.Currency.EMERALD, Material.POTION, 1),
            item(Kind.JUMP_POTION, "jump-potion", "potions", 20, 1,
                    MatchRules.Currency.EMERALD, Material.POTION, 1),
            item(Kind.INVISIBILITY_POTION, "invisibility-potion",
                    "potions", 21, 2, MatchRules.Currency.EMERALD,
                    Material.POTION, 1),
            item(Kind.GOLDEN_APPLE, "golden-apple", "utility", 19, 3,
                    MatchRules.Currency.GOLD, Material.GOLDEN_APPLE, 1),
            item(Kind.BEDBUG, "bedbug", "utility", 20, 40,
                    MatchRules.Currency.IRON, Material.SNOWBALL, 1),
            item(Kind.DREAM_DEFENDER, "dream-defender", "utility", 21,
                    120, MatchRules.Currency.IRON,
                    Material.IRON_GOLEM_SPAWN_EGG, 1),
            item(Kind.FIREBALL, "fireball", "utility", 22, 40,
                    MatchRules.Currency.IRON, Material.FIRE_CHARGE, 1),
            item(Kind.TNT, "tnt", "utility", 23, 4,
                    MatchRules.Currency.GOLD, Material.TNT, 1),
            item(Kind.ENDER_PEARL, "ender-pearl", "utility", 24, 4,
                    MatchRules.Currency.EMERALD,
                    Material.ENDER_PEARL, 1),
            item(Kind.WATER_BUCKET, "water-bucket", "utility", 25, 4,
                    MatchRules.Currency.GOLD,
                    Material.WATER_BUCKET, 1),
            item(Kind.BRIDGE_EGG, "bridge-egg", "utility", 28, 3,
                    MatchRules.Currency.EMERALD, Material.EGG, 1),
            item(Kind.MAGIC_MILK, "magic-milk", "utility", 29, 4,
                    MatchRules.Currency.GOLD, Material.MILK_BUCKET, 1),
            item(Kind.SPONGE, "sponge", "utility", 30, 3,
                    MatchRules.Currency.GOLD, Material.SPONGE, 1),
            item(Kind.TOWER, "tower", "utility", 31, 24,
                    MatchRules.Currency.IRON, Material.CHEST, 1),
            // Tracker compass: bought, never starting kit. It is
            // the one addition to the original utility category
            // (slot 32, after the original contents), kept from
            // the owner's earlier correction.
            item(Kind.TRACKER, "tracker", "utility", 32, 2,
                    MatchRules.Currency.EMERALD, Material.COMPASS, 1));

    static final List<UpgradeDef> UPGRADES = List.of(
            new UpgradeDef(Upgrade.SHARPNESS, "upgrade.sharpness",
                    Material.IRON_SWORD, 10, new int[] {2, 4}),
            new UpgradeDef(Upgrade.PROTECTION, "upgrade.protection",
                    Material.IRON_CHESTPLATE, 11,
                    new int[] {2, 4, 8, 16}),
            new UpgradeDef(Upgrade.HASTE, "upgrade.haste",
                    Material.GOLDEN_PICKAXE, 12, new int[] {2, 4}),
            new UpgradeDef(Upgrade.FORGE, "upgrade.forge",
                    Material.FURNACE, 13, new int[] {2, 4, 6, 8}),
            new UpgradeDef(Upgrade.HEAL_POOL, "upgrade.heal-pool",
                    Material.BEACON, 14, new int[] {1}),
            new UpgradeDef(Upgrade.DRAGON, "upgrade.dragon",
                    Material.DRAGON_EGG, 15, new int[] {5}));

    static final int[] QUICK_SLOTS = {19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    /** shop.yml quick-buy defaults, slot -> content id. */
    static final Map<Integer, String> QUICK_DEFAULTS =
            new LinkedHashMap<>(Map.ofEntries(
                    Map.entry(19, "wool"),
                    Map.entry(20, "stone-sword"),
                    Map.entry(21, "chainmail-armor"),
                    Map.entry(23, "bow"),
                    Map.entry(24, "speed-potion"),
                    Map.entry(25, "tnt"),
                    Map.entry(28, "wood"),
                    Map.entry(29, "iron-sword"),
                    Map.entry(30, "iron-armor"),
                    Map.entry(31, "shears"),
                    Map.entry(32, "arrows"),
                    Map.entry(33, "jump-potion"),
                    Map.entry(34, "water-bucket")));

    // Tool tier prices/icons from shop.yml content-tiers.
    private static final int[][] PICK_PRICES = {{10, 0}, {10, 0},
            {3, 1}, {6, 1}};
    private static final int[][] AXE_PRICES = {{10, 0}, {10, 0},
            {3, 1}, {6, 1}};
    private static final Material[] PICK_ICONS = {
            Material.WOODEN_PICKAXE, Material.IRON_PICKAXE,
            Material.GOLDEN_PICKAXE, Material.DIAMOND_PICKAXE};
    private static final Material[] AXE_ICONS = {
            Material.WOODEN_AXE, Material.IRON_AXE,
            Material.GOLDEN_AXE, Material.DIAMOND_AXE};

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final BedrockForms forms;
    private final Host host;
    private final List<ShopItem> catalog;
    private final List<UpgradeDef> upgrades;
    private final Map<String, LegacyDefaults.Price> prices;

    BedwarsShop(ExtensionContext context, MinigamesLang lang,
                BedrockForms forms, Host host,
                MinigamesConfig config) {
        this.context = context;
        this.lang = lang;
        this.forms = forms;
        this.host = host;
        this.prices = config.shopPrices();
        this.catalog = CATALOG.stream().map(item -> {
            var price = prices.get(item.kind().name());
            return price == null ? item
                    : item.withPrice(price.cost(), price.currency());
        }).toList();
        this.upgrades = UPGRADES.stream().map(def -> {
            int[] costs = config.upgradeCosts()
                    .get(def.upgrade().name());
            return costs == null ? def : new UpgradeDef(
                    def.upgrade(), def.nameKey(), def.icon(),
                    def.slot(), costs);
        }).toList();
    }

    List<ShopItem> catalog() { return catalog; }
    List<UpgradeDef> upgrades() { return upgrades; }

    ShopItem byId(String id) {
        for (ShopItem item : catalog)
            if (item.id().equals(id)) return item;
        return null;
    }

    List<ShopItem> categoryItems(String category) {
        return catalog.stream()
                .filter(item -> item.category().equals(category))
                .toList();
    }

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
                .toLowerCase(Locale.ROOT));
    }

    /** Display/price of an item for this player (tool tiers). */
    ShopItem displayItem(Player player, ShopItem item) {
        if (item.kind() != Kind.PICKAXE && item.kind() != Kind.AXE)
            return item;
        boolean pickaxe = item.kind() == Kind.PICKAXE;
        int current = host.toolTier(player, pickaxe);
        int tier = Math.max(1, Math.min(4, current + 1));
        var owner = prices.get(item.kind().name() + "_" + tier);
        int[][] table = pickaxe ? PICK_PRICES : AXE_PRICES;
        int price = owner != null ? owner.cost()
                : tier == 1 ? item.price() : table[tier - 1][0];
        MatchRules.Currency currency = owner != null
                ? owner.currency()
                : tier == 1 ? item.currency()
                : table[tier - 1][1] == 0
                        ? MatchRules.Currency.IRON
                        : MatchRules.Currency.GOLD;
        Material icon = (pickaxe ? PICK_ICONS : AXE_ICONS)[tier - 1];
        return new ShopItem(item.kind(), item.id(), item.category(),
                item.nameKey(), item.slot(), price, currency, icon,
                item.amount());
    }

    boolean toolMaxed(Player player, ShopItem item) {
        if (item.kind() == Kind.PICKAXE)
            return host.toolTier(player, true) >= 4;
        if (item.kind() == Kind.AXE)
            return host.toolTier(player, false) >= 4;
        return false;
    }

    String itemName(Player player, ShopItem item) {
        if (item.kind() == Kind.PICKAXE || item.kind() == Kind.AXE) {
            boolean pickaxe = item.kind() == Kind.PICKAXE;
            int tier = Math.max(1, Math.min(4,
                    host.toolTier(player, pickaxe) + 1));
            return lang.tr(item.nameKey(), "tier", roman(tier));
        }
        return lang.tr(item.nameKey());
    }

    static String roman(int tier) {
        return switch (tier) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            default -> "IV";
        };
    }

    // ---- payment ----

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
            if (take >= stack.getAmount())
                inventory.setItem(slot, null);
            else stack.setAmount(stack.getAmount() - take);
        }
    }

    // ---- menus ----

    enum Screen { QUICK, CATEGORY, QUICK_ADD, UPGRADES, TRAPS }

    static final class Holder implements InventoryHolder {
        private final UUID owner;
        private final Screen screen;
        private final String category;
        private final String pendingItem;
        private Inventory inventory;

        Holder(UUID owner, Screen screen, String category,
               String pendingItem) {
            this.owner = owner;
            this.screen = screen;
            this.category = category;
            this.pendingItem = pendingItem;
        }

        Holder(UUID owner, boolean upgrades) {
            this(owner, upgrades ? Screen.UPGRADES : Screen.QUICK,
                    null, null);
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    static boolean isMenuHolder(InventoryHolder holder) {
        return holder instanceof Holder;
    }

    void openShop(Player player) {
        if (!host.canShop(player)) {
            player.sendMessage(lang.tr("bedwars.shop-unavailable"));
            return;
        }
        if (context.isBedrockPlayer(player)
                && openShopCategoriesForm(player, 0))
            return;
        openShopChest(player, Screen.QUICK, null, null);
    }

    void openUpgrades(Player player) {
        if (!host.canShop(player)) {
            player.sendMessage(lang.tr("bedwars.shop-unavailable"));
            return;
        }
        if (context.isBedrockPlayer(player)
                && openUpgradesForm(player))
            return;
        openUpgradesChest(player, false);
    }

    private String priceLine(int price,
                             MatchRules.Currency currency) {
        return lang.tr("shop.price", "price",
                Integer.toString(price), "currency",
                currencyName(currency));
    }

    private String currencyLine(Player player) {
        return lang.tr("shop.currency-line",
                "iron", Integer.toString(countCurrency(player,
                        Material.IRON_INGOT)),
                "gold", Integer.toString(countCurrency(player,
                        Material.GOLD_INGOT)),
                "diamond", Integer.toString(countCurrency(player,
                        Material.DIAMOND)),
                "emerald", Integer.toString(countCurrency(player,
                        Material.EMERALD)));
    }

    // ---- Java chest: original slots ----

    private void openShopChest(Player player, Screen screen,
                               String category, String pendingItem) {
        Holder holder = new Holder(player.getUniqueId(), screen,
                category, pendingItem);
        String title = screen == Screen.QUICK_ADD
                ? lang.tr("shop.quick-add-title")
                : screen == Screen.QUICK
                        ? lang.tr("shop.quick-title")
                        : lang.tr(categoryNameKey(category));
        Inventory inventory = Bukkit.createInventory(holder, 54,
                title);
        holder.inventory = inventory;
        inventory.setItem(0, display(Material.NETHER_STAR,
                lang.tr("shop.quick-buy"), List.of()));
        for (Category cat : CATEGORIES)
            inventory.setItem(cat.slot(), display(cat.icon(),
                    lang.tr(cat.nameKey()),
                    List.of(lang.tr("shop.category-click"))));
        int selected = screen == Screen.CATEGORY
                ? categorySlot(category) : 0;
        for (int slot = 9; slot <= 17; slot++)
            inventory.setItem(slot, display(
                    slot == selected + 9
                            ? Material.GREEN_STAINED_GLASS_PANE
                            : Material.GRAY_STAINED_GLASS_PANE,
                    lang.tr("shop.separator"),
                    List.of(lang.tr("shop.separator-lore"))));
        if (screen == Screen.CATEGORY) {
            for (ShopItem item : categoryItems(category))
                inventory.setItem(item.slot(),
                        shopDisplay(player, item, false));
        } else {
            Map<Integer, String> quick = host.quickBuy(player);
            for (int slot : QUICK_SLOTS) {
                ShopItem item = byId(quick.get(slot));
                if (item == null)
                    inventory.setItem(slot, display(
                            Material.RED_STAINED_GLASS_PANE,
                            lang.tr("shop.quick-empty"),
                            List.of(lang.tr("shop.quick-empty-1"),
                                    lang.tr("shop.quick-empty-2"),
                                    lang.tr("shop.quick-empty-3"))));
                else inventory.setItem(slot,
                        shopDisplay(player, item, true));
            }
        }
        player.openInventory(inventory);
    }

    private String categoryNameKey(String category) {
        for (Category cat : CATEGORIES)
            if (cat.id().equals(category)) return cat.nameKey();
        return "shop.quick-title";
    }

    private int categorySlot(String category) {
        for (Category cat : CATEGORIES)
            if (cat.id().equals(category)) return cat.slot();
        return 0;
    }

    private ItemStack shopDisplay(Player player, ShopItem raw,
                                  boolean inQuick) {
        ShopItem item = displayItem(player, raw);
        Material icon = item.kind() == Kind.WOOL
                ? host.teamWool(player) : item.icon();
        List<String> lore = new ArrayList<>();
        lore.add(priceLine(item.price(), item.currency()));
        if (item.kind() == Kind.PICKAXE || item.kind() == Kind.AXE) {
            boolean pickaxe = item.kind() == Kind.PICKAXE;
            int tier = Math.max(1, Math.min(4,
                    host.toolTier(player, pickaxe) + 1));
            lore.add(lang.tr("shop.tier", "tier", roman(tier)));
        }
        String desc = lang.tr("shop.desc-" + item.id());
        if (!desc.equals("shop.desc-" + item.id())) {
            lore.add("");
            for (String line : desc.split("\\n")) lore.add(line);
        }
        lore.add("");
        lore.add(lang.tr(inQuick ? "shop.quick-remove"
                : "shop.quick-add"));
        boolean afford = countCurrency(player,
                currencyMaterial(item.currency())) >= item.price();
        lore.add(toolMaxed(player, raw)
                ? lang.tr("shop.maxed")
                : afford ? lang.tr("shop.click-buy")
                        : lang.tr("shop.cant-afford", "currency",
                                currencyName(item.currency())));
        String color = toolMaxed(player, raw) ? "&a"
                : afford ? "&a" : "&c";
        return display(icon, MinigamesLang.color(color)
                + MinigamesLang.plain(itemName(player, raw)), lore,
                item.amount());
    }

    private void openUpgradesChest(Player player, boolean traps) {
        Holder holder = new Holder(player.getUniqueId(),
                traps ? Screen.TRAPS : Screen.UPGRADES, null, null);
        Inventory inventory = Bukkit.createInventory(holder, 54,
                lang.tr(traps ? "upgrade.traps-title"
                        : "upgrade.title"));
        holder.inventory = inventory;
        if (!traps) {
            for (UpgradeDef def : upgrades)
                inventory.setItem(def.slot(),
                        upgradeDisplay(player, def));
            inventory.setItem(16, display(Material.LEATHER,
                    lang.tr("upgrade.traps"),
                    List.of(lang.tr("upgrade.traps-lore-1"),
                            lang.tr("upgrade.traps-lore-2"), "",
                            lang.tr("shop.category-click"))));
            for (int slot = 18; slot <= 26; slot++)
                inventory.setItem(slot, display(
                        Material.GRAY_STAINED_GLASS_PANE,
                        lang.tr("upgrade.separator"),
                        List.of(lang.tr(
                                "upgrade.separator-lore"))));
            List<Trap> queue = host.trapQueue(player);
            for (int i = 0; i < 3; i++) {
                Trap trap = i < queue.size() ? queue.get(i) : null;
                inventory.setItem(30 + i, display(
                        Material.GRAY_STAINED_GLASS,
                        lang.tr("upgrade.trap-slot",
                                "index", Integer.toString(i + 1),
                                "name", trap == null
                                        ? MinigamesLang.plain(lang.tr(
                                                "upgrade.no-trap"))
                                        : MinigamesLang.plain(lang.tr(
                                                trap.nameKey))),
                        List.of(lang.tr(
                                "upgrade.trap-slot-lore-" + (i + 1))),
                        i + 1));
            }
        } else {
            for (Trap trap : Trap.values())
                inventory.setItem(trap.slot,
                        trapDisplay(player, trap));
            inventory.setItem(31, display(Material.ARROW,
                    lang.tr("menu.back"),
                    List.of(lang.tr("upgrade.back-lore"))));
        }
        player.openInventory(inventory);
    }

    private ItemStack upgradeDisplay(Player player, UpgradeDef def) {
        int level = host.upgradeLevel(player, def.upgrade());
        int cost = def.cost(level);
        List<String> lore = new ArrayList<>();
        String desc = lang.tr("upgrade.desc-"
                + def.upgrade().name().toLowerCase(Locale.ROOT)
                        .replace('_', '-'));
        if (!desc.startsWith("upgrade.desc-"))
            for (String line : desc.split("\\n")) lore.add(line);
        for (int tier = 1; tier <= def.maxLevel(); tier++)
            lore.add(lang.tr(tier <= level
                    ? "upgrade.tier-unlocked" : "upgrade.tier-locked",
                    "tier", roman(tier)));
        lore.add("");
        if (cost < 0) lore.add(lang.tr("upgrade.max"));
        else {
            lore.add(priceLine(cost, MatchRules.Currency.DIAMOND));
            boolean afford = countCurrency(player, Material.DIAMOND)
                    >= cost;
            lore.add(afford ? lang.tr("shop.click-buy")
                    : lang.tr("shop.cant-afford", "currency",
                            currencyName(
                                    MatchRules.Currency.DIAMOND)));
        }
        String color = cost < 0 ? "&a"
                : countCurrency(player, Material.DIAMOND) >= cost
                        ? "&e" : "&c";
        int amount = Math.max(1, Math.min(def.maxLevel(),
                level + 1));
        return display(def.icon(), MinigamesLang.color(color)
                + MinigamesLang.plain(lang.tr(def.nameKey(),
                        "tier", roman(amount))), lore, amount);
    }

    private ItemStack trapDisplay(Player player, Trap trap) {
        int price = host.trapPrice(player);
        List<String> lore = new ArrayList<>();
        String desc = lang.tr("upgrade.desc-" + trap.id);
        if (!desc.startsWith("upgrade.desc-"))
            for (String line : desc.split("\\n")) lore.add(line);
        lore.add(priceLine(price, MatchRules.Currency.DIAMOND));
        boolean full = host.trapQueue(player).size()
                >= host.trapLimit();
        boolean afford = countCurrency(player, Material.DIAMOND)
                >= price;
        lore.add(full ? lang.tr("upgrade.trap-queue-full")
                : afford ? lang.tr("shop.click-buy")
                        : lang.tr("shop.cant-afford", "currency",
                                currencyName(
                                        MatchRules.Currency.DIAMOND)));
        String color = full ? "&c" : afford ? "&e" : "&c";
        return display(trap.icon, MinigamesLang.color(color)
                + MinigamesLang.plain(lang.tr(trap.nameKey)), lore);
    }

    private ItemStack display(Material material, String name,
                              List<String> lore) {
        return display(material, name, lore, 1);
    }

    private ItemStack display(Material material, String name,
                              List<String> lore, int amount) {
        ItemStack stack = new ItemStack(material,
                Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(wrapLore(lore));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    // ---- tooltip width ----

    /** Short lore lines: the shop/upgrades tooltip was as wide
     *  as its longest description/action line. Every lore line
     *  is wrapped to this visible width (color codes do not
     *  count) in display(), so shop, upgrades, traps,
     *  categories and separators all stay narrow. */
    static final int LORE_WIDTH = 30;

    static List<String> wrapLore(List<String> lore) {
        List<String> out = new ArrayList<>();
        if (lore != null)
            for (String line : lore) out.addAll(wrapLine(line));
        return out;
    }

    /**
     * Word-wraps one lore line to {@link #LORE_WIDTH} visible
     * characters, carrying the active § formatting onto
     * continuation lines. Blank lines and short lines pass
     * through unchanged; a single word longer than the width
     * is kept whole rather than cut mid-word.
     */
    static List<String> wrapLine(String line) {
        if (line == null || line.isBlank()
                || visibleLength(line) <= LORE_WIDTH)
            return List.of(line == null ? "" : line);
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentVisible = 0;
        for (String word : line.split(" ")) {
            int wordVisible = visibleLength(word);
            if (currentVisible > 0
                    && currentVisible + 1 + wordVisible
                            > LORE_WIDTH) {
                out.add(current.toString());
                current = new StringBuilder(
                        activeFormat(out.get(out.size() - 1)));
                currentVisible = 0;
            }
            if (currentVisible > 0) {
                current.append(' ');
                currentVisible++;
            }
            current.append(word);
            currentVisible += wordVisible;
        }
        if (currentVisible > 0 || out.isEmpty())
            out.add(current.toString());
        return out;
    }

    /** Visible length: § color/format codes do not count. */
    static int visibleLength(String text) {
        int length = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '§' && i + 1 < text.length())
                i++;
            else
                length++;
        }
        return length;
    }

    /** § formatting still active at the end of a line. */
    private static String activeFormat(String line) {
        String color = "";
        StringBuilder formats = new StringBuilder();
        for (int i = 0; i + 1 < line.length(); i++) {
            if (line.charAt(i) != '§') continue;
            char code = Character.toLowerCase(line.charAt(++i));
            if ((code >= '0' && code <= '9')
                    || (code >= 'a' && code <= 'f')) {
                color = "§" + code;
                formats.setLength(0);
            } else if (code == 'r') {
                color = "";
                formats.setLength(0);
            } else if (code >= 'k' && code <= 'o') {
                formats.append('§').append(code);
            }
        }
        return color + formats;
    }

    // ---- Bedrock forms: archive layout/icons ----

    private static final int FORM_PAGE_SIZE = 10;

    private boolean openShopCategoriesForm(Player player, int page) {
        int pages = Math.max(1, (CATEGORIES.size()
                + FORM_PAGE_SIZE - 1) / FORM_PAGE_SIZE);
        int safe = Math.max(0, Math.min(page, pages - 1));
        List<String> buttons = new ArrayList<>();
        List<String> icons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (Category cat : CATEGORIES) {
            buttons.add(MinigamesLang.plain(lang.tr(cat.nameKey())));
            icons.add(cat.bedrockIcon());
            actions.add(() -> openShopCategoryForm(player, cat, 0));
        }
        if (pages > 1 && safe > 0) {
            buttons.add(MinigamesLang.plain(lang.tr("menu.previous")));
            icons.add("textures/ui/arrow_left.png");
            actions.add(() -> openShopCategoriesForm(player, safe - 1));
        }
        if (pages > 1 && safe + 1 < pages) {
            buttons.add(MinigamesLang.plain(lang.tr("menu.next")));
            icons.add("textures/items/arrow.png");
            actions.add(() -> openShopCategoriesForm(player, safe + 1));
        }
        String content = currencyLine(player) + "\n"
                + MinigamesLang.plain(lang.tr("shop.choose-category"))
                + (pages > 1 ? "\n" + MinigamesLang.plain(lang.tr(
                        "menu.page", "page",
                        Integer.toString(safe + 1), "pages",
                        Integer.toString(pages))) : "");
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("shop.bedrock-title")),
                MinigamesLang.plain(content), buttons, icons,
                index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < actions.size())
                        actions.get(index).run();
                }));
    }

    private boolean openShopCategoryForm(Player player,
                                         Category category, int page) {
        List<ShopItem> items = categoryItems(category.id());
        int pages = Math.max(1, (items.size() + FORM_PAGE_SIZE - 1)
                / FORM_PAGE_SIZE);
        int safe = Math.max(0, Math.min(page, pages - 1));
        int from = safe * FORM_PAGE_SIZE;
        int to = Math.min(items.size(), from + FORM_PAGE_SIZE);
        List<String> buttons = new ArrayList<>();
        List<String> icons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (int i = from; i < to; i++) {
            ShopItem raw = items.get(i);
            ShopItem item = displayItem(player, raw);
            String label = MinigamesLang.plain(itemName(player, raw))
                    + "\n" + item.price() + " "
                    + currencyName(item.currency())
                    + (toolMaxed(player, raw) ? "\n"
                            + MinigamesLang.plain(
                                    lang.tr("shop.maxed")) : "");
            buttons.add(label);
            icons.add(bedrockIcon(item.icon(),
                    category.bedrockIcon()));
            actions.add(() -> {
                buy(player, raw);
                if (host.canShop(player))
                    openShopCategoryForm(player, category, safe);
            });
        }
        buttons.add(MinigamesLang.plain(lang.tr("shop.categories")));
        icons.add("textures/ui/arrow_left.png");
        actions.add(() -> openShopCategoriesForm(player, 0));
        if (pages > 1 && safe > 0) {
            buttons.add(MinigamesLang.plain(lang.tr("menu.previous")));
            icons.add("textures/ui/arrow_left.png");
            actions.add(() -> openShopCategoryForm(player, category,
                    safe - 1));
        }
        if (pages > 1 && safe + 1 < pages) {
            buttons.add(MinigamesLang.plain(lang.tr("menu.next")));
            icons.add("textures/items/arrow.png");
            actions.add(() -> openShopCategoryForm(player, category,
                    safe + 1));
        }
        String content = currencyLine(player) + "\n"
                + MinigamesLang.plain(lang.tr("shop.touch-buy"))
                + (pages > 1 ? "\n" + MinigamesLang.plain(lang.tr(
                        "menu.page", "page",
                        Integer.toString(safe + 1), "pages",
                        Integer.toString(pages))) : "");
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("shop.bedrock-category",
                        "category", MinigamesLang.plain(
                                lang.tr(category.nameKey())))),
                MinigamesLang.plain(content), buttons, icons,
                index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < actions.size())
                        actions.get(index).run();
                }));
    }

    private boolean openUpgradesForm(Player player) {
        List<String> buttons = new ArrayList<>();
        List<String> icons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (UpgradeDef def : upgrades) {
            buttons.add(upgradeFormLabel(player, def));
            icons.add(bedrockIcon(def.icon(),
                    "textures/items/diamond.png"));
            actions.add(() -> {
                buyUpgrade(player, def);
                if (host.canShop(player)) openUpgradesForm(player);
            });
        }
        buttons.add(MinigamesLang.plain(lang.tr("upgrade.traps"))
                + "\n" + String.join("\n", wrapLine(
                        MinigamesLang.plain(lang.tr(
                                "upgrade.traps-lore-1")) + " "
                        + MinigamesLang.plain(lang.tr(
                                "upgrade.traps-lore-2")))));
        icons.add("textures/items/leather.png");
        actions.add(() -> openTrapsForm(player));
        String content = lang.tr("upgrade.currency-line",
                "diamond", Integer.toString(countCurrency(player,
                        Material.DIAMOND)),
                "emerald", Integer.toString(countCurrency(player,
                        Material.EMERALD)));
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("upgrade.bedrock-title")),
                MinigamesLang.plain(content), buttons, icons,
                index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < actions.size())
                        actions.get(index).run();
                }));
    }

    private String upgradeFormLabel(Player player, UpgradeDef def) {
        int level = host.upgradeLevel(player, def.upgrade());
        int cost = def.cost(level);
        StringBuilder label = new StringBuilder(MinigamesLang.plain(
                lang.tr(def.nameKey(), "tier",
                        roman(Math.max(1, Math.min(def.maxLevel(),
                                level + 1))))));
        String desc = lang.tr("upgrade.desc-"
                + def.upgrade().name().toLowerCase(Locale.ROOT)
                        .replace('_', '-'));
        if (!desc.startsWith("upgrade.desc-"))
            for (String line : desc.split("\\n"))
                for (String wrapped : wrapLine(
                        MinigamesLang.plain(line)))
                    label.append("\n").append(wrapped);
        label.append("\n").append(MinigamesLang.plain(lang.tr(
                "upgrade.level", "level", Integer.toString(level),
                "max", Integer.toString(def.maxLevel()))));
        label.append("\n").append(cost < 0
                ? MinigamesLang.plain(lang.tr("upgrade.max"))
                : MinigamesLang.plain(priceLine(cost,
                        MatchRules.Currency.DIAMOND)));
        return label.toString();
    }

    private boolean openTrapsForm(Player player) {
        List<String> buttons = new ArrayList<>();
        List<String> icons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (Trap trap : Trap.values()) {
            StringBuilder label = new StringBuilder(
                    MinigamesLang.plain(lang.tr(trap.nameKey)));
            String desc = lang.tr("upgrade.desc-" + trap.id);
            if (!desc.startsWith("upgrade.desc-"))
                for (String line : desc.split("\\n"))
                    for (String wrapped : wrapLine(
                            MinigamesLang.plain(line)))
                        label.append("\n").append(wrapped);
            label.append("\n").append(MinigamesLang.plain(priceLine(
                    host.trapPrice(player),
                    MatchRules.Currency.DIAMOND)));
            buttons.add(label.toString());
            icons.add(bedrockIcon(trap.icon,
                    "textures/items/diamond.png"));
            actions.add(() -> {
                buyTrap(player, trap);
                if (host.canShop(player)) openTrapsForm(player);
            });
        }
        buttons.add(MinigamesLang.plain(lang.tr("menu.back")));
        icons.add("textures/ui/arrow_left.png");
        actions.add(() -> openUpgradesForm(player));
        return forms.openSimpleForm(player,
                MinigamesLang.plain(lang.tr("upgrade.bedrock-traps",
                        "category", MinigamesLang.plain(
                                lang.tr("upgrade.traps")))),
                MinigamesLang.plain(lang.tr("shop.touch-buy")),
                buttons, icons,
                index -> runOnPlayerThread(player, () -> {
                    if (index >= 0 && index < actions.size())
                        actions.get(index).run();
                }));
    }

    /** Archive materialIcon table, trimmed to shop materials. */
    static String bedrockIcon(Material material, String fallback) {
        if (material == null) return fallback;
        String id = material.name().toLowerCase(Locale.ROOT);
        if (id.endsWith("_wool"))
            return "textures/blocks/wool_colored_"
                    + id.replace("_wool", "")
                            .replace("light_gray", "silver") + ".png";
        if (id.endsWith("_terracotta"))
            return "textures/blocks/hardened_clay_stained_"
                    + id.replace("_terracotta", "")
                            .replace("light_gray", "silver") + ".png";
        for (String suffix : List.of("_sword", "_pickaxe", "_axe",
                "_helmet", "_chestplate", "_leggings", "_boots"))
            if (id.endsWith(suffix))
                return "textures/items/" + id
                        .replace("golden_", "gold_")
                        .replace("wooden_", "wood_") + ".png";
        if (id.endsWith("_spawn_egg"))
            return "textures/items/spawn_eggs/spawn_egg_"
                    + id.replace("_spawn_egg", "") + ".png";
        return switch (material) {
            case ARROW -> "textures/items/arrow.png";
            case BOW -> "textures/items/bow_standby.png";
            case CHEST -> "textures/blocks/chest_front.png";
            case COMPASS -> "textures/items/compass_item.png";
            case EGG -> "textures/items/egg.png";
            case ENDER_PEARL -> "textures/items/ender_pearl.png";
            case FEATHER -> "textures/items/feather.png";
            case FIRE_CHARGE -> "textures/items/fireball.png";
            case FURNACE -> "textures/blocks/furnace_front_off.png";
            case GLASS -> "textures/blocks/glass.png";
            case GOLDEN_APPLE -> "textures/items/apple_golden.png";
            case LADDER -> "textures/blocks/ladder.png";
            case LEATHER -> "textures/items/leather.png";
            case MILK_BUCKET -> "textures/items/bucket_milk.png";
            case OBSIDIAN -> "textures/blocks/obsidian.png";
            case END_STONE -> "textures/blocks/end_stone.png";
            case OAK_WOOD -> "textures/blocks/log_oak.png";
            case POTION -> "textures/items/potion_bottle_heal.png";
            case REDSTONE_TORCH ->
                    "textures/blocks/redstone_torch_on.png";
            case SHEARS -> "textures/items/shears.png";
            case SNOWBALL -> "textures/items/snowball.png";
            case SPONGE -> "textures/blocks/sponge.png";
            case STICK -> "textures/items/stick.png";
            case TNT -> "textures/blocks/tnt_side.png";
            case TRIPWIRE_HOOK -> "textures/items/tripwire_hook.png";
            case WATER_BUCKET -> "textures/items/bucket_water.png";
            case BEACON -> "textures/blocks/beacon.png";
            case DRAGON_EGG -> "textures/blocks/dragon_egg.png";
            default -> material.isBlock()
                    ? "textures/blocks/wool_colored_white.png"
                    : fallback;
        };
    }

    // ---- purchase ----

    void buy(Player player, ShopItem raw) {
        if (!host.canShop(player)) return;
        ShopItem item = displayItem(player, raw);
        Material currency = currencyMaterial(item.currency());
        int held = countCurrency(player, currency);
        if (!MatchRules.canPay(held, item.price())) {
            player.sendMessage(lang.tr("shop.not-enough",
                    "amount", Integer.toString(item.price() - held),
                    "price", Integer.toString(item.price()),
                    "currency", currencyName(item.currency())));
            return;
        }
        if (!host.canReceive(player, raw)) return;
        takeCurrency(player, currency, item.price());
        host.grant(player, raw);
        player.sendMessage(lang.tr("shop.bought", "item",
                MinigamesLang.plain(itemName(player, raw))));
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
                    "amount", Integer.toString(cost - held),
                    "price", Integer.toString(cost), "currency",
                    currencyName(MatchRules.Currency.DIAMOND)));
            return;
        }
        takeCurrency(player, Material.DIAMOND, cost);
        host.grantUpgrade(player, def.upgrade());
    }

    void buyTrap(Player player, Trap trap) {
        if (!host.canShop(player)) return;
        if (host.trapQueue(player).size() >= host.trapLimit()) {
            player.sendMessage(lang.tr("upgrade.trap-queue-full"));
            return;
        }
        int cost = host.trapPrice(player);
        int held = countCurrency(player, Material.DIAMOND);
        if (!MatchRules.canPay(held, cost)) {
            player.sendMessage(lang.tr("shop.not-enough",
                    "amount", Integer.toString(cost - held),
                    "price", Integer.toString(cost), "currency",
                    currencyName(MatchRules.Currency.DIAMOND)));
            return;
        }
        takeCurrency(player, Material.DIAMOND, cost);
        if (!host.grantTrap(player, trap)) {
            // Refund exact diamonds if the queue filled meanwhile.
            player.getInventory().addItem(
                    new ItemStack(Material.DIAMOND, cost));
            player.sendMessage(lang.tr("upgrade.trap-queue-full"));
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder()
                instanceof Holder holder))
            return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!holder.owner.equals(player.getUniqueId())) return;
        int slot = event.getRawSlot();
        boolean shift = event.getClick() == ClickType.SHIFT_LEFT
                || event.getClick() == ClickType.SHIFT_RIGHT;
        switch (holder.screen) {
            case QUICK, CATEGORY, QUICK_ADD -> {
                if (slot == 0) {
                    openShopChest(player, Screen.QUICK, null, null);
                    return;
                }
                for (Category cat : CATEGORIES)
                    if (slot == cat.slot()) {
                        openShopChest(player, Screen.CATEGORY,
                                cat.id(), null);
                        return;
                    }
                if (holder.screen == Screen.CATEGORY) {
                    for (ShopItem item
                            : categoryItems(holder.category))
                        if (slot == item.slot()) {
                            if (shift) openShopChest(player,
                                    Screen.QUICK_ADD, null, item.id());
                            else {
                                buy(player, item);
                                if (host.canShop(player))
                                    openShopChest(player,
                                            Screen.CATEGORY,
                                            holder.category, null);
                            }
                            return;
                        }
                } else {
                    for (int quickSlot : QUICK_SLOTS)
                        if (slot == quickSlot) {
                            if (holder.screen == Screen.QUICK_ADD) {
                                host.setQuickBuy(player, slot,
                                        holder.pendingItem);
                                openShopChest(player, Screen.QUICK,
                                        null, null);
                                return;
                            }
                            ShopItem item = byId(host.quickBuy(player)
                                    .get(slot));
                            if (item == null) return;
                            if (shift) {
                                host.setQuickBuy(player, slot, null);
                                openShopChest(player, Screen.QUICK,
                                        null, null);
                            } else {
                                buy(player, item);
                                if (host.canShop(player))
                                    openShopChest(player,
                                            Screen.QUICK, null, null);
                            }
                            return;
                        }
                }
            }
            case UPGRADES -> {
                if (slot == 16) {
                    openUpgradesChest(player, true);
                    return;
                }
                for (UpgradeDef def : upgrades)
                    if (slot == def.slot()) {
                        buyUpgrade(player, def);
                        if (host.canShop(player))
                            openUpgradesChest(player, false);
                        return;
                    }
            }
            case TRAPS -> {
                if (slot == 31) {
                    openUpgradesChest(player, false);
                    return;
                }
                for (Trap trap : Trap.values())
                    if (slot == trap.slot) {
                        buyTrap(player, trap);
                        if (host.canShop(player))
                            openUpgradesChest(player, true);
                        return;
                    }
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
