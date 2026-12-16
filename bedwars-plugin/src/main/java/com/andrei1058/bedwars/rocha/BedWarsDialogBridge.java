package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.arena.shop.IContentTier;
import com.andrei1058.bedwars.api.configuration.ConfigPath;
import com.andrei1058.bedwars.api.events.player.PlayerJoinArenaEvent;
import com.andrei1058.bedwars.api.events.shop.ShopOpenEvent;
import com.andrei1058.bedwars.api.language.Language;
import com.andrei1058.bedwars.api.language.Messages;
import com.andrei1058.bedwars.shop.ShopCache;
import com.andrei1058.bedwars.shop.ShopManager;
import com.andrei1058.bedwars.shop.quickbuy.PlayerQuickBuyCache;
import com.andrei1058.bedwars.shop.quickbuy.QuickBuyElement;
import com.andrei1058.bedwars.shop.main.CategoryContent;
import com.andrei1058.bedwars.shop.main.ShopCategory;
import com.andrei1058.bedwars.upgrades.UpgradesManager;
import com.andrei1058.bedwars.upgrades.menu.MenuBaseTrap;
import com.andrei1058.bedwars.upgrades.menu.MenuUpgrade;
import com.andrei1058.bedwars.upgrades.menu.UpgradeTier;
import com.andrei1058.bedwars.api.upgrades.MenuContent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;

final class BedWarsDialogBridge implements Listener, AutoCloseable {
    static final String NAMESPACE = "bedwarsandminigames";
    static final String PLAY_DIALOG = NAMESPACE + ":jogar";
    static final String UPGRADES_DIALOG = NAMESPACE + ":melhorias-time";
    static final String SHOP_DIALOG = NAMESPACE + ":loja-aldeao";
    private static final int SHOP_PAGE_SIZE = 14;
    private static final Pattern DRAWN_ROW = Pattern.compile(
            "^(modes|arenas|shop_categories|shop_items|upgrades|traps)_(\\d{1,2})(?:_([a-z0-9_]+))?$");

    private final JavaPlugin plugin;
    private Object api;
    private ClassLoader engineLoader;
    private BukkitTask connectionTask;
    private boolean missingAssetsLogged;
    private final Set<UUID> previewPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PreviewContext> previewContexts = new ConcurrentHashMap<>();
    private final Map<UUID, ShopCache> previewShopCaches = new ConcurrentHashMap<>();

    BedWarsDialogBridge(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    private static final class TrapEntry {
        private final MenuBaseTrap trap;
        private final int slot;

        private TrapEntry(MenuBaseTrap trap, int slot) {
            this.trap = trap;
            this.slot = slot;
        }
    }

    private static final class PreviewContext {
        private final IArena arena;
        private final ITeam team;

        private PreviewContext(IArena arena, ITeam team) {
            this.arena = arena;
            this.team = team;
        }
    }

    void enable() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        connect();
        if (api == null) {
            connectionTask = Bukkit.getScheduler().runTaskTimer(plugin, this::connect, 20L, 20L);
        }
    }

    private static boolean dialogEnabled(String key) {
        return BedWars.config.getYml().getBoolean("minigames.dialogs." + key + ".enabled", true);
    }

    boolean openPlay(Player player) {
        return dialogEnabled("play") && open(player, PLAY_DIALOG, Map.of());
    }

    private boolean openPlay(Player player, Object clickContext) {
        return dialogEnabled("play") && open(player, PLAY_DIALOG, Map.of(), clickContext);
    }

    boolean openTestPlay(Player player) {
        if (!dialogEnabled("play")) return false;
        clearPreview(player.getUniqueId());
        return openPlay(player);
    }

    boolean openTestShop(Player player) {
        if (!dialogEnabled("shop") || ShopManager.shop == null || !hasDialog(SHOP_DIALOG)) return false;
        ShopCategory category = firstShopCategory();
        if (category == null) return false;

        UUID playerId = player.getUniqueId();
        clearPreview(playerId);
        if (ShopCache.getShopCache(playerId) == null) {
            ShopCache cache = new ShopCache(playerId);
            previewShopCaches.put(playerId, cache);
        }

        List<Map<String, String>> items = shopItemRows(player, category.getName(), null);
        Map<String, String> values = new LinkedHashMap<>();
        values.put("category", category.getName());
        values.put("shop_page", "0");
        if (!items.isEmpty()) values.put("selected_item", items.get(0).get("id"));
        previewPlayers.add(playerId);
        boolean opened = open(player, SHOP_DIALOG, values);
        if (!opened) clearPreview(playerId);
        return opened;
    }

    boolean openTestUpgrades(Player player) {
        if (!dialogEnabled("upgrades") || !hasDialog(UPGRADES_DIALOG)) return false;
        UUID playerId = player.getUniqueId();
        clearPreview(playerId);
        IArena arena = BedWars.getAPI().getArenaUtil().getArenas().stream()
                .filter(candidate -> !candidate.getTeams().isEmpty())
                .sorted(Comparator.comparing(IArena::getArenaName, String.CASE_INSENSITIVE_ORDER))
                .findFirst().orElse(null);
        if (arena == null) return false;

        previewContexts.put(playerId, new PreviewContext(arena, arena.getTeams().get(0)));
        previewPlayers.add(playerId);
        boolean opened = open(player, UPGRADES_DIALOG, Map.of());
        if (!opened) clearPreview(playerId);
        return opened;
    }

    boolean openUpgrades(Player player) {
        return openUpgrades(player, null);
    }

    private boolean openUpgrades(Player player, Object clickContext) {
        if (!dialogEnabled("upgrades")) return false;
        if (previewPlayers.contains(player.getUniqueId())
                && previewContexts.containsKey(player.getUniqueId())) {
            return open(player, UPGRADES_DIALOG, Map.of(), clickContext);
        }
        IArena arena = ArenaLookup.arena(player);
        ITeam team = arena == null ? null : arena.getTeam(player);
        return team != null && arena.isPlayer(player) && arena.getStatus() == GameState.playing
                && open(player, UPGRADES_DIALOG, Map.of(), clickContext);
    }

    boolean openShop(Player player) {
        return openShop(player, null);
    }

    private boolean openShop(Player player, Object clickContext) {
        if (!dialogEnabled("shop")) return false;
        IArena arena = ArenaLookup.arena(player);
        if (arena == null || !arena.isPlayer(player) || arena.getStatus() != GameState.playing
                || ShopCache.getShopCache(player.getUniqueId()) == null) {
            return false;
        }
        ShopCategory category = firstShopCategory();
        if (category == null) return false;
        List<Map<String, String>> items = shopItemRows(player, category.getName(), null);
        Map<String, String> values = new LinkedHashMap<>();
        values.put("category", category.getName());
        values.put("shop_page", "0");
        if (!items.isEmpty()) values.put("selected_item", items.get(0).get("id"));
        return open(player, SHOP_DIALOG, values, clickContext);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShopOpen(ShopOpenEvent event) {
        if (event.isCancelled()) return;
        if (openShop(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoinArena(PlayerJoinArenaEvent event) {
        clearPreview(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        clearPreview(event.getPlayer().getUniqueId());
    }

    private void connect() {
        if (api != null) return;
        try {
            if (!findDialogEngineApi()) return;
            registerExtensionApi();
            boolean installed = (Boolean) invokeApi("installDrawn",
                    new Class<?>[]{Plugin.class, String.class}, plugin, NAMESPACE);
            Set<?> ids = (Set<?>) invokeApi("ids", new Class<?>[0]);
            if (installed) {
                plugin.getLogger().info("Dialog Engine recebeu os recursos Studio do BedWars.");
            }
            if (!ids.contains(PLAY_DIALOG) || !ids.contains(UPGRADES_DIALOG) || !ids.contains(SHOP_DIALOG)) {
                if (!missingAssetsLogged) {
                    plugin.getLogger().warning("Export Studio do Super BedWars ausente/incompleto em "
                            + "drawn/" + NAMESPACE + "; usando os menus BedWars existentes ate o export ser instalado.");
                    missingAssetsLogged = true;
                }
            }
            if (connectionTask != null) {
                connectionTask.cancel();
                connectionTask = null;
            }
            plugin.getLogger().info("Bridge BedWars conectado a API publica do Dialog Engine.");
        } catch (ReflectiveOperationException | ClassCastException ex) {
            invokeActionApi("unregister", new Class<?>[]{Plugin.class}, plugin);
            api = null;
            engineLoader = null;
            plugin.getLogger().log(Level.WARNING, "Falha ao conectar a API do Dialog Engine; "
                    + "os menus BedWars existentes permanecem ativos.", ex);
        }
    }

    private boolean findDialogEngineApi() throws ReflectiveOperationException {
        Plugin standaloneEngine = Bukkit.getPluginManager().getPlugin("DialogEngine");
        if (standaloneEngine != null && standaloneEngine.isEnabled()) {
            engineLoader = standaloneEngine.getClass().getClassLoader();
            Class<?> entry = engineLoader.loadClass("ai.resourcepack.dialogs.api.DialogEngine");
            api = entry.getMethod("api").invoke(null);
            return true;
        }

        Plugin auraEssentials = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        if (auraEssentials == null || !auraEssentials.isEnabled()) return false;
        // Aura loads extensions in isolated class loaders, so obtain the live
        // DialogEngine API through the loaded extension rather than Aura's loader.
        Object extensionManager = auraEssentials.getClass().getMethod("getExtensionManager").invoke(auraEssentials);
        if (extensionManager == null
                || !Boolean.TRUE.equals(extensionManager.getClass()
                .getMethod("isExtensionLoaded", String.class).invoke(extensionManager, "dialogengine"))) {
            return false;
        }

        Field loadedExtensionsField = extensionManager.getClass().getDeclaredField("loadedExtensions");
        loadedExtensionsField.setAccessible(true);
        Map<?, ?> loadedExtensions = (Map<?, ?>) loadedExtensionsField.get(extensionManager);
        Object extension = loadedExtensions.get("dialogengine");
        if (extension == null) return false;

        Method classLoaderAccessor = extension.getClass().getDeclaredMethod("classLoader");
        classLoaderAccessor.setAccessible(true);
        engineLoader = (ClassLoader) classLoaderAccessor.invoke(extension);
        if (engineLoader == null) return false;

        Class<?> entry = engineLoader.loadClass("ai.resourcepack.dialogs.api.DialogEngine");
        if (!Boolean.TRUE.equals(entry.getMethod("isEnabled").invoke(null))) return false;
        api = entry.getMethod("api").invoke(null);
        return api != null;
    }

    private void registerExtensionApi() throws ReflectiveOperationException {
        Class<?> actionHandler = engineLoader.loadClass("ai.resourcepack.dialogs.api.ActionHandler");
        Class<?> placeholderResolver = engineLoader.loadClass("ai.resourcepack.dialogs.api.PlaceholderResolver");
        Class<?> listProvider = engineLoader.loadClass("ai.resourcepack.dialogs.api.ListProvider");
        Class<?> dialogContainer = engineLoader.loadClass("ai.resourcepack.dialogs.api.DialogContainer");

        registerAction(actionHandler, "bedwarsandminigames:open", this::runOpenAction);
        registerAction(actionHandler, "bedwarsandminigames:join", this::runJoinAction);
        registerAction(actionHandler, "bedwarsandminigames:shop_category", this::runShopCategoryAction);
        registerAction(actionHandler, "bedwarsandminigames:shop_select", this::runShopSelectAction);
        registerAction(actionHandler, "bedwarsandminigames:shop_page", this::runShopPageAction);
        registerAction(actionHandler, "bedwarsandminigames:shop_buy", this::runShopBuyAction);
        registerAction(actionHandler, "bedwarsandminigames:upgrade_buy", this::runUpgradeAction);
        registerAction(actionHandler, "bedwarsandminigames:trap_buy", this::runTrapAction);
        registerAction(actionHandler, "bedwarsandminigames:refresh",
                (player, argument, clickContext) -> refresh(player, clickContext));
        registerAction(actionHandler, "bedwarsandminigames:close", this::closeDialog);

        Object resolver = Proxy.newProxyInstance(engineLoader, new Class<?>[]{placeholderResolver},
                (proxy, method, args) -> {
                    if (method.getName().equals("resolve") && args != null && args.length == 3) {
                        return placeholder((Player) args[0], String.valueOf(args[2]), args[1]);
                    }
                    return objectMethod(proxy, method, args);
                });
        invokeApi("registerPlaceholders", new Class<?>[]{Plugin.class, String.class, placeholderResolver},
                plugin, "bwm_", resolver);

        for (String name : List.of("bedwars_modes", "bedwars_arenas", "bedwars_shop_categories",
                "bedwars_shop_items", "bedwars_upgrades", "bedwars_traps")) {
            Object provider = Proxy.newProxyInstance(engineLoader, new Class<?>[]{listProvider},
                    (proxy, method, args) -> {
                        if (method.getName().equals("rows") && args != null && args.length == 2) {
                            return rows(name, (Player) args[0], args[1]);
                        }
                        return objectMethod(proxy, method, args);
                    });
            invokeApi("registerList", new Class<?>[]{Plugin.class, String.class, listProvider},
                    plugin, name, provider);
        }

        Object shopContainer = createContainer(dialogContainer, this::shopInventory);
        Object shopTabsContainer = createContainer(dialogContainer, this::shopTabsInventory);
        Object selectedShopContainer = createContainer(dialogContainer, this::selectedShopInventory);
        Object upgradesContainer = createContainer(dialogContainer, this::upgradesInventory);
        Object trapsContainer = createContainer(dialogContainer, this::trapsInventory);
        invokeApi("registerContainer", new Class<?>[]{Plugin.class, String.class, dialogContainer},
                plugin, "bedwars_shop", shopContainer);
        invokeApi("registerContainer", new Class<?>[]{Plugin.class, String.class, dialogContainer},
                plugin, "bedwars_shop_tabs", shopTabsContainer);
        invokeApi("registerContainer", new Class<?>[]{Plugin.class, String.class, dialogContainer},
                plugin, "bedwars_shop_selected", selectedShopContainer);
        invokeApi("registerContainer", new Class<?>[]{Plugin.class, String.class, dialogContainer},
                plugin, "bedwars_upgrades", upgradesContainer);
        invokeApi("registerContainer", new Class<?>[]{Plugin.class, String.class, dialogContainer},
                plugin, "bedwars_traps", trapsContainer);
    }

    private void registerAction(Class<?> handlerType, String tag, PlayerAction action)
            throws ReflectiveOperationException {
        Object handler = Proxy.newProxyInstance(engineLoader, new Class<?>[]{handlerType},
                (proxy, method, args) -> {
                    if (method.getName().equals("run") && args != null && args.length == 2) {
                        Object clickContext = args[0];
                        Player player = clickViewer(clickContext);
                        action.run(player, String.valueOf(args[1]).trim(), clickContext);
                        return null;
                    }
                    return objectMethod(proxy, method, args);
                });
        invokeApi("registerAction", new Class<?>[]{Plugin.class, String.class, handlerType},
                plugin, tag, handler);
    }

    private Object createContainer(Class<?> type, PlayerInventoryFactory factory) {
        return Proxy.newProxyInstance(engineLoader, new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("inventory") && args != null && args.length == 1) {
                return factory.create((Player) args[0]);
            }
            if ((method.getName().equals("mayTake") || method.getName().equals("mayPlace"))
                    && args != null) {
                return false;
            }
            return objectMethod(proxy, method, args);
        });
    }

    private void runOpenAction(Player player, String argument, Object clickContext) {
        String screen = argument.toLowerCase(Locale.ROOT);
        boolean opened;
        if (screen.equals("jogar") || screen.equals("play")) {
            opened = openPlay(player, clickContext);
        } else if (screen.equals("melhorias-time") || screen.equals("upgrades")) {
            opened = openUpgrades(player, clickContext);
        } else if (screen.equals("loja-aldeao") || screen.equals("shop")) {
            opened = openShop(player, clickContext);
        } else {
            opened = false;
        }
        if (!opened && !isKnownScreen(screen)) {
            plugin.getLogger().warning("Acao de tela desconhecida no Dialog Engine: " + argument);
        }
    }

    private void runJoinAction(Player player, String argument, Object clickContext) {
        String mode = argument.toLowerCase(Locale.ROOT);
        String group;
        if (mode.equals("solo")) {
            group = "Solo";
        } else if (mode.equals("duo") || mode.equals("duplas") || mode.equals("doubles")) {
            group = "Doubles";
        } else if (mode.equals("trio") || mode.equals("trios")) {
            group = "Trios";
        } else {
            group = null;
        }
        if (group == null) {
            plugin.getLogger().warning("Modo BedWars desconhecido no Dialog Engine: " + argument);
            return;
        }
        if (!BedWars.getAPI().getArenaUtil().joinRandomFromGroup(player, group)) {
            player.sendMessage("§cNao ha arenas " + group + " disponiveis para entrar agora.");
            refresh(player, clickContext);
            return;
        }
        closeDialog(player, clickContext);
    }

    private void runShopCategoryAction(Player player, String argument, Object clickContext) {
        String category = argument;
        if (argument.startsWith("slot:")) {
            int slot = parseSlot(argument.substring("slot:".length()));
            List<Map<String, String>> categories =
                    shopCategoryRows(player, currentDialogValue(player, "category"));
            if (slot < 0 || slot >= 8 || slot >= categories.size()) {
                plugin.getLogger().warning("Aba fora da grade da loja no Dialog Engine: " + argument);
                return;
            }
            category = categories.get(slot).get("key");
        }
        ShopCategory shopCategory = findCategory(category);
        if (!category.equalsIgnoreCase("quick-buy") && shopCategory == null) {
            plugin.getLogger().warning("Categoria BedWars inexistente no Dialog Engine: " + argument);
            return;
        }
        showShopCategory(player,
                category.equalsIgnoreCase("quick-buy") ? "quick-buy" : shopCategory.getName(), clickContext);
    }

    private void runShopSelectAction(Player player, String argument, Object clickContext) {
        if (argument.isBlank()) return;
        String category = currentDialogValue(player, "category");
        List<Map<String, String>> visibleItems = visibleShopRows(shopItemRows(player, category, null),
                currentShopPage(player));
        String itemId = argument;
        if (argument.startsWith("slot:")) {
            int slot = parseSlot(argument.substring("slot:".length()));
            if (slot < 0 || slot >= SHOP_PAGE_SIZE) {
                plugin.getLogger().warning("Slot fora da pagina atual da loja no Dialog Engine: " + argument);
                return;
            }
            if (slot >= visibleItems.size()) return;
            itemId = visibleItems.get(slot).get("id");
        }
        boolean available = false;
        for (Map<String, String> row : visibleItems) {
            if (itemId.equals(row.get("id"))) {
                available = true;
                break;
            }
        }
        if (!available) {
            plugin.getLogger().warning("Item fora da pagina atual da loja no Dialog Engine: " + itemId);
            return;
        }
        if (setClickValue(player, clickContext, "selected_item", itemId)) refresh(player, clickContext);
    }

    private void runShopPageAction(Player player, String argument, Object clickContext) {
        if (!argument.equalsIgnoreCase("next") && !argument.equalsIgnoreCase("prev")) {
            plugin.getLogger().warning("Pagina invalida na loja Dialog Engine: " + argument);
            return;
        }
        String category = currentDialogValue(player, "category");
        List<Map<String, String>> items = shopItemRows(player, category, null);
        int pageCount = Math.max(1, (items.size() + SHOP_PAGE_SIZE - 1) / SHOP_PAGE_SIZE);
        int page = currentShopPage(player) + (argument.equalsIgnoreCase("next") ? 1 : -1);
        if (page < 0 || page >= pageCount) return;
        List<Map<String, String>> pageItems = visibleShopRows(items, page);
        if (!setClickValue(player, clickContext, "shop_page", Integer.toString(page))) return;
        if (!setClickValue(player, clickContext, "selected_item",
                pageItems.isEmpty() ? null : pageItems.get(0).get("id"))) return;
        refresh(player, clickContext);
    }

    private void runShopBuyAction(Player player, String argument, Object clickContext) {
        if (previewPlayers.contains(player.getUniqueId())) {
            player.sendMessage("§eA compra fica desativada no modo de teste.");
            return;
        }
        String[] parts = argument.split("\\s+");
        if (parts.length < 2 || parts[0].isBlank()) {
            player.sendMessage("§cSelecione um item disponível antes de comprar.");
            return;
        }
        IArena arena = ArenaLookup.arena(player);
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        CategoryContent content = ShopCategory.getCategoryContent(parts[0], ShopManager.shop);
        if (arena == null || !arena.isPlayer(player) || cache == null || content == null) {
            player.sendMessage("§cA compra da loja nao esta disponivel neste momento.");
            return;
        }
        int amount = 1;
        if (parts.length > 1) {
            String quantity = parts[1].toLowerCase(Locale.ROOT);
            if (quantity.equals("max") || quantity.equals("máx")) {
                IContentTier tier = content.getNextTier(cache);
                int price = tier.getPrice();
                amount = price <= 0 ? 1 : Math.max(1,
                        Math.min(64, CategoryContent.calculateMoney(player, tier.getCurrency()) / price));
            } else {
                if (quantity.endsWith("x")) quantity = quantity.substring(0, quantity.length() - 1);
                try {
                    amount = Integer.parseInt(quantity);
                } catch (NumberFormatException ex) {
                    plugin.getLogger().warning("Quantidade invalida na acao da loja Dialog Engine: " + argument);
                    return;
                }
            }
        }
        if (amount < 1) {
            plugin.getLogger().warning("Quantidade invalida na acao da loja Dialog Engine: " + argument);
            return;
        }
        content.executeFromDialog(player, cache, amount);
        refresh(player, clickContext);
    }

    private void showShopCategory(Player player, String category, Object clickContext) {
        List<Map<String, String>> items = shopItemRows(player, category, null);
        if (!setClickValue(player, clickContext, "category", category)
                || !setClickValue(player, clickContext, "shop_page", "0")
                || !setClickValue(player, clickContext, "selected_item",
                items.isEmpty() ? null : items.get(0).get("id"))) {
            return;
        }
        refresh(player, clickContext);
    }

    private boolean setClickValue(Player player, Object clickContext, String key, String value) {
        if (clickContext == null) return setDialogValue(player, key, value);
        try {
            invokeClickContext(clickContext, "set", new Class<?>[]{String.class, String.class}, key, value);
            return true;
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao atualizar " + key + " no clique do Dialog Engine.", ex);
            return false;
        }
    }

    private boolean setDialogValue(Player player, String key, String value) {
        try {
            boolean updated = Boolean.TRUE.equals(invokeApi("set",
                    new Class<?>[]{Player.class, String.class, String.class}, player, key, value));
            if (!updated) plugin.getLogger().warning("Dialog Engine recusou a atualizacao de " + key + ".");
            return updated;
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao atualizar " + key + " no Dialog Engine.", ex);
            return false;
        }
    }

    private void runUpgradeAction(Player player, String argument, Object clickContext) {
        if (previewPlayers.contains(player.getUniqueId())) {
            player.sendMessage("§eAs melhorias ficam desativadas no modo de teste.");
            return;
        }
        MenuUpgrade upgrade = findUpgrade(player, argument);
        ITeam team = getPlayingTeam(player);
        if (upgrade == null || team == null) {
            player.sendMessage("§cMelhoria de equipe indisponivel.");
            return;
        }
        upgrade.purchaseFromDialog(player, team);
        refresh(player, clickContext);
    }

    private void runTrapAction(Player player, String argument, Object clickContext) {
        if (previewPlayers.contains(player.getUniqueId())) {
            player.sendMessage("§eAs armadilhas ficam desativadas no modo de teste.");
            return;
        }
        MenuBaseTrap trap = findTrap(player, argument);
        ITeam team = getPlayingTeam(player);
        if (trap == null || team == null) {
            player.sendMessage("§cArmadilha de equipe indisponivel.");
            return;
        }
        trap.purchaseFromDialog(player, team);
        refresh(player, clickContext);
    }

    private void refresh(Player player) {
        invokeActionApi("refresh", new Class<?>[]{Player.class}, player);
    }

    private void refresh(Player player, Object clickContext) {
        if (clickContext == null) {
            refresh(player);
            return;
        }
        try {
            invokeClickContext(clickContext, "refresh", new Class<?>[0]);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao atualizar o dialogo a partir do clique.", ex);
            refresh(player);
        }
    }

    private void closeDialog(Player player, String ignored, Object clickContext) {
        closeDialog(player, clickContext);
    }

    private void closeDialog(Player player, Object clickContext) {
        if (clickContext == null) {
            closeDialog(player);
            return;
        }
        clearPreview(player.getUniqueId());
        try {
            invokeClickContext(clickContext, "close", new Class<?>[0]);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao fechar o dialogo a partir do clique.", ex);
            invokeActionApi("close", new Class<?>[]{Player.class}, player);
        }
    }

    private void closeDialog(Player player) {
        clearPreview(player.getUniqueId());
        invokeActionApi("close", new Class<?>[]{Player.class}, player);
    }

    private boolean open(Player player, String id, Map<String, String> values) {
        return open(player, id, values, null);
    }

    private boolean open(Player player, String id, Map<String, String> values, Object clickContext) {
        if (api == null || player == null || !player.isOnline() || !hasDialog(id)) return false;
        if (BedrockFormsManager.isBedrockPlayer(player)) return false;
        if (clickContext != null) {
            try {
                invokeClickContext(clickContext, "open",
                        new Class<?>[]{String.class, Map.class}, id, values);
                return true;
            } catch (ReflectiveOperationException ex) {
                plugin.getLogger().log(Level.WARNING, "Falha ao abrir dialogo " + id + " a partir do clique.", ex);
                return false;
            }
        }
        try {
            boolean opened = (Boolean) invokeApi("open",
                    new Class<?>[]{Player.class, String.class, Map.class}, player, id, values);
            return opened;
        } catch (ReflectiveOperationException | ClassCastException | SecurityException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao abrir dialogo " + id + " para "
                    + player.getName() + ".", ex);
            return false;
        }
    }

    private boolean hasDialog(String id) {
        try {
            return ((Set<?>) invokeApi("ids", new Class<?>[0])).contains(id);
        } catch (ReflectiveOperationException | ClassCastException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao consultar os dialogos registrados.", ex);
            return false;
        }
    }

    private String placeholder(Player player, String key, Object context) {
        if (player == null) return null;
        String normalized = key.toLowerCase(Locale.ROOT);
        Matcher rowMatch = DRAWN_ROW.matcher(normalized);
        if (rowMatch.matches()) {
            return drawnRowValue(player, context, rowMatch.group(1),
                    Integer.parseInt(rowMatch.group(2)), rowMatch.group(3));
        }
        if (normalized.startsWith("shop_selected_")) {
            return selectedShopValue(player, context, normalized.substring("shop_selected_".length()));
        }
        if (normalized.equals("shop_category_label")) return shopCategoryLabel(player, context);
        if (normalized.equals("shop_page")) return Integer.toString(shopPage(context) + 1);
        if (normalized.equals("shop_pages")) {
            int count = shopItemRows(player, contextString(context, "category"), context).size();
            return Integer.toString(Math.max(1, (count + SHOP_PAGE_SIZE - 1) / SHOP_PAGE_SIZE));
        }
        if (normalized.equals("online")) return Integer.toString(serverOnlineCount());
        if (normalized.equals("iron")) return Integer.toString(countItems(player, Material.IRON_INGOT));
        if (normalized.equals("gold")) return Integer.toString(countItems(player, Material.GOLD_INGOT));
        if (normalized.equals("diamond")) return Integer.toString(countItems(player, Material.DIAMOND));
        if (normalized.equals("emerald")) return Integer.toString(countItems(player, Material.EMERALD));
        return modePlaceholder(normalized);
    }

    private String selectedShopValue(Player player, Object context, String field) {
        String category = contextString(context, "category");
        List<Map<String, String>> items = visibleShopRows(shopItemRows(player, category, context), shopPage(context));
        String selectedId = contextString(context, "selected_item");
        Map<String, String> selected = items.stream()
                .filter(row -> selectedId.equals(row.get("id")))
                .findFirst().orElse(items.isEmpty() ? null : items.get(0));
        if (selected == null) {
            if (field.equals("label")) return "Nenhum item disponível";
            if (field.equals("icon") || field.equals("currency_icon")) return "item:air";
            if (field.equals("amount") || field.equals("price")) return "0";
            return "";
        }
        if (field.equals("label")) return selected.getOrDefault("label", "");
        if (field.equals("icon")) return selected.getOrDefault("icon", "item:air");
        if (field.equals("amount")) return selected.getOrDefault("amount", "1");
        if (field.equals("price")) return selected.getOrDefault("price", "0");
        if (field.equals("currency")) return selected.getOrDefault("currency", "");
        if (field.equals("currency_label")) return currencyLabel(selected.getOrDefault("currency", ""));
        if (field.equals("currency_icon")) return selected.getOrDefault("currency_icon", "item:air");
        if (field.equals("id")) return selected.getOrDefault("id", "");
        return "";
    }

    private String shopCategoryLabel(Player player, Object context) {
        String category = contextString(context, "category");
        for (Map<String, String> row : shopCategoryRows(player, category)) {
            if (category.equalsIgnoreCase(row.getOrDefault("key", ""))) return row.getOrDefault("label", category);
        }
        return category;
    }

    private String currencyLabel(String currency) {
        String normalized = currency.toUpperCase(Locale.ROOT);
        if (normalized.equals("IRON_INGOT")) return "ferros";
        if (normalized.equals("GOLD_INGOT")) return "ouro";
        if (normalized.equals("DIAMOND")) return "diamantes";
        if (normalized.equals("EMERALD")) return "esmeraldas";
        return currency.toLowerCase(Locale.ROOT);
    }

    private String itemIcon(String material) {
        return "item:" + (material == null ? "air" : material.toLowerCase(Locale.ROOT));
    }

    private int shopPage(Object context) {
        return parsePage(contextString(context, "shop_page"));
    }

    private int currentShopPage(Player player) {
        return parsePage(currentDialogValue(player, "shop_page"));
    }

    private int parsePage(String value) {
        try {
            return Math.max(0, Integer.parseInt(value));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private List<Map<String, String>> visibleShopRows(List<Map<String, String>> items, int page) {
        int from = Math.min(items.size(), Math.max(0, page) * SHOP_PAGE_SIZE);
        int to = Math.min(items.size(), from + SHOP_PAGE_SIZE);
        return items.subList(from, to);
    }

    private String drawnRowValue(Player player, Object context, String rowName, int index, String field) {
        String listName;
        if (rowName.equals("modes")) {
            listName = "bedwars_modes";
        } else if (rowName.equals("arenas")) {
            listName = "bedwars_arenas";
        } else if (rowName.equals("shop_categories")) {
            listName = "bedwars_shop_categories";
        } else if (rowName.equals("shop_items")) {
            listName = "bedwars_shop_items";
        } else if (rowName.equals("upgrades")) {
            listName = "bedwars_upgrades";
        } else {
            listName = "bedwars_traps";
        }
        List<Map<String, String>> data = rows(listName, player, context);
        if (rowName.equals("shop_items")) data = visibleShopRows(data, shopPage(context));
        if (index < 1 || index > data.size()) return "";
        Map<String, String> row = data.get(index - 1);
        if (field == null || field.isBlank()) {
            return row.getOrDefault("value", row.getOrDefault("key", ""));
        }
        return row.getOrDefault(field, "");
    }

    private String modePlaceholder(String key) {
        for (Mode mode : Mode.values()) {
            ModeStats stats = modeStats(mode.group);
            String prefix = mode.key + "_";
            if (key.equals(prefix + "playing")) return Integer.toString(stats.playingPlayers);
            if (key.equals(prefix + "queued")) return Integer.toString(stats.queuedPlayers);
            if (key.equals(prefix + "arenas")) return Integer.toString(stats.arenas.size());
            if (key.equals(prefix + "maps")) return stats.mapNames;
        }
        return null;
    }

    private List<Map<String, String>> rows(String listName, Player player, Object context) {
        String category = contextString(context, "category");
        if ("bedwars_modes".equals(listName)) {
            List<Map<String, String>> result = new ArrayList<>();
            for (Mode mode : Mode.values()) {
                ModeStats stats = modeStats(mode.group);
                Map<String, String> row = new LinkedHashMap<>();
                row.put("key", mode.key);
                row.put("mode", mode.key);
                row.put("group", mode.group);
                row.put("label", mode.label);
                row.put("playing", Integer.toString(stats.playingPlayers));
                row.put("queued", Integer.toString(stats.queuedPlayers));
                row.put("arenas", Integer.toString(stats.arenas.size()));
                row.put("maps", stats.mapNames);
                result.add(escapeValues(row));
            }
            return result;
        }
        if ("bedwars_arenas".equals(listName)) return arenaRows();
        if ("bedwars_shop_categories".equals(listName)) return shopCategoryRows(player, category);
        if ("bedwars_shop_items".equals(listName)) {
            return shopItemRows(player, category, context);
        }
        if ("bedwars_upgrades".equals(listName)) return upgradeRows(player);
        return "bedwars_traps".equals(listName) ? trapRows(player) : List.of();
    }

    private List<Map<String, String>> arenaRows() {
        List<IArena> arenas = new ArrayList<>(BedWars.getAPI().getArenaUtil().getArenas());
        arenas.sort(Comparator.comparing(IArena::getGroup, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(IArena::getArenaName, String.CASE_INSENSITIVE_ORDER));
        List<Map<String, String>> result = new ArrayList<>();
        for (IArena arena : arenas) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", arena.getArenaName());
            row.put("name", arena.getArenaName());
            row.put("label", arena.getDisplayName());
            row.put("group", arena.getGroup());
            row.put("status", arena.getStatus().name());
            row.put("players", Integer.toString(arena.getPlayers().size()));
            row.put("max", Integer.toString(arena.getMaxPlayers()));
            result.add(escapeValues(row));
        }
        return result;
    }

    private String shopItemLabel(ItemStack item, String fallback) {
        ItemMeta meta = item.getItemMeta();
        String label = meta != null && meta.hasDisplayName() ? meta.getDisplayName() : fallback;
        label = label.replaceAll("(?iu)\\s+(?:permanentes?|permanent(?:ly)?)\\b", "");
        if (item.getType().name().contains("POTION")) {
            label = label.replaceAll("(?iu)\\s*\\((\\d+)\\s*(?:segundos?|seconds?)\\)", " $1s")
                    .replaceAll("\\s*\\(([^()]*)\\)", " $1");
        }
        return label.replaceAll("\\s{2,}", " ").trim();
    }

    private List<Map<String, String>> shopCategoryRows(Player player, String selectedCategory) {
        List<Map<String, String>> result = new ArrayList<>();
        if (ShopManager.shop == null) return result;
        Map<String, String> quickBuy = new LinkedHashMap<>();
        quickBuy.put("key", "quick-buy");
        quickBuy.put("name", "quick-buy");
        quickBuy.put("label", Language.getMsg(player, Messages.SHOP_QUICK_BUY_NAME));
        quickBuy.put("material", ShopManager.shop.getQuickBuyButton().getItemStack(player).getType().name());
        quickBuy.put("icon", itemIcon(quickBuy.get("material")));
        quickBuy.put("selected_icon", selectedCategory.equalsIgnoreCase("quick-buy") ? "ui:check" : "item:air");
        result.add(escapeValues(quickBuy));
        List<ShopCategory> categories = new ArrayList<>(ShopManager.shop.getCategoryList());
        categories.sort(Comparator.comparingInt(ShopCategory::getSlot));
        for (ShopCategory category : categories) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", category.getName());
            row.put("name", category.getName());
            row.put("label", Language.getMsg(player, Messages.SHOP_CATEGORY_ITEM_NAME
                    .replace("%category%", category.getName())));
            row.put("material", category.getItemStack(player).getType().name());
            row.put("icon", itemIcon(row.get("material")));
            row.put("selected_icon", selectedCategory.equalsIgnoreCase(category.getName()) ? "ui:check" : "item:air");
            result.add(escapeValues(row));
        }
        return result;
    }

    private List<Map<String, String>> shopItemRows(Player player, String categoryName, Object context) {
        List<Map<String, String>> result = new ArrayList<>();
        String selectedItem = contextString(context, "selected_item");
        if ("quick-buy".equalsIgnoreCase(categoryName)) {
            return quickBuyItemRows(player, selectedItem);
        }
        ShopCategory category = findCategory(categoryName);
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        if (category == null || cache == null) return result;
        List<CategoryContent> contents = new ArrayList<>(category.getCategoryContentList());
        contents.sort(Comparator.comparingInt(CategoryContent::getSlot));
        for (CategoryContent content : contents) {
            IContentTier tier = content.getNextTier(cache);
            ItemStack item = content.getItemStack(player, cache);
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", content.getIdentifier());
            row.put("id", content.getIdentifier());
            row.put("label", shopItemLabel(item, content.getIdentifier()));
            row.put("material", item.getType().name());
            row.put("amount", Integer.toString(item.getAmount()));
            row.put("price", Integer.toString(tier.getPrice()));
            row.put("currency", tier.getCurrency().name());
            row.put("currency_label", currencyLabel(tier.getCurrency().name()));
            row.put("currency_icon", itemIcon(tier.getCurrency().name()));
            row.put("slot", Integer.toString(content.getSlot()));
            row.put("icon", itemIcon(item.getType().name()));
            row.put("selected_icon", content.getIdentifier().equals(selectedItem) ? "ui:check" : "item:air");
            result.add(escapeValues(row));
        }
        return result;
    }

    private List<Map<String, String>> quickBuyItemRows(Player player, String selectedItem) {
        List<Map<String, String>> result = new ArrayList<>();
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        if (cache == null) return result;
        List<QuickBuyElement> elements = quickBuyElements(player);
        elements.sort(Comparator.comparingInt(QuickBuyElement::getSlot));
        for (QuickBuyElement element : elements) {
            CategoryContent content = element.getCategoryContent();
            if (content == null) continue;
            IContentTier tier = content.getNextTier(cache);
            ItemStack item = content.getItemStack(player, cache);
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", content.getIdentifier());
            row.put("id", content.getIdentifier());
            row.put("label", shopItemLabel(item, content.getIdentifier()));
            row.put("material", item.getType().name());
            row.put("amount", Integer.toString(item.getAmount()));
            row.put("price", Integer.toString(tier.getPrice()));
            row.put("currency", tier.getCurrency().name());
            row.put("currency_label", currencyLabel(tier.getCurrency().name()));
            row.put("currency_icon", itemIcon(tier.getCurrency().name()));
            row.put("slot", Integer.toString(element.getSlot()));
            row.put("icon", itemIcon(item.getType().name()));
            row.put("selected_icon", content.getIdentifier().equals(selectedItem) ? "ui:check" : "item:air");
            result.add(escapeValues(row));
        }
        return result;
    }

    private List<QuickBuyElement> quickBuyElements(Player player) {
        PlayerQuickBuyCache quickBuy = PlayerQuickBuyCache.getQuickBuyCache(player.getUniqueId());
        if (previewPlayers.contains(player.getUniqueId())
                && (quickBuy == null || quickBuy.getElements().isEmpty())) {
            List<QuickBuyElement> defaults = new ArrayList<>();
            ConfigurationSection section = BedWars.shop.getYml()
                    .getConfigurationSection(ConfigPath.SHOP_QUICK_DEFAULTS_PATH);
            if (section == null) return defaults;

            for (String key : section.getKeys(false)) {
                String path = section.getString(key + ".path");
                int slot = section.getInt(key + ".slot", -1);
                if (path == null || !isQuickBuySlot(slot)
                        || defaults.stream().anyMatch(element -> element.getSlot() == slot)) {
                    continue;
                }
                QuickBuyElement element = new QuickBuyElement(path, slot);
                if (element.isLoaded()) defaults.add(element);
            }
            return defaults;
        }

        return quickBuy == null ? new ArrayList<>() : new ArrayList<>(quickBuy.getElements());
    }

    private boolean isQuickBuySlot(int slot) {
        for (int quickSlot : PlayerQuickBuyCache.quickSlots) {
            if (quickSlot == slot) return true;
        }
        return false;
    }

    private List<Map<String, String>> upgradeRows(Player player) {
        List<Map<String, String>> result = new ArrayList<>();
        IArena arena = dialogArena(player);
        ITeam team = dialogTeam(player, arena);
        if (team == null || !hasDialogArenaPlayer(player, arena)) return result;
        Map<Integer, MenuContent> menuContents = UpgradesManager.getMenuForArena(arena).getMenuContentBySlot();
        List<Map.Entry<Integer, MenuContent>> entries = new ArrayList<>(menuContents.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Integer, MenuContent> menuEntry : entries) {
            MenuContent content = menuEntry.getValue();
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", content.getName());
            row.put("id", content.getName());
            row.put("slot", Integer.toString(menuEntry.getKey()));
            if (content instanceof MenuUpgrade) {
                MenuUpgrade upgrade = (MenuUpgrade) content;
                UpgradeTier tier = upgrade.getNextTier(team);
                row.put("kind", "upgrade");
                row.put("label", Language.getMsg(player, Messages.UPGRADES_UPGRADE_TIER_ITEM_NAME
                        .replace("{name}", upgrade.getName().replace("upgrade-", ""))
                        .replace("{tier}", tier == null ? "max" : tier.getName())));
                row.put("cost", tier == null ? "0" : Integer.toString(tier.getCost()));
                row.put("currency", tier == null ? "" : tier.getCurrency().name());
                row.put("maxed", Boolean.toString(tier == null));
            } else {
                continue;
            }
            result.add(escapeValues(row));
        }
        return result;
    }

    private List<Map<String, String>> trapRows(Player player) {
        List<Map<String, String>> result = new ArrayList<>();
        IArena arena = dialogArena(player);
        ITeam team = dialogTeam(player, arena);
        if (team == null || !hasDialogArenaPlayer(player, arena)) return result;
        for (TrapEntry entry : configuredTraps()) {
            MenuBaseTrap trap = entry.trap;
            Map<String, String> row = new LinkedHashMap<>();
            row.put("key", trap.getName());
            row.put("id", trap.getName());
            row.put("kind", "trap");
            row.put("label", Language.getMsg(player, trap.getNameMsgPath()).replace("{color}", ""));
            row.put("slot", Integer.toString(entry.slot));
            row.put("cost", Integer.toString(trap.getCost(team)));
            row.put("currency", trap.getCurrency(team).name());
            row.put("queued", Integer.toString(team.getActiveTraps().size()));
            row.put("queue_limit", Integer.toString(trap.getQueueLimit(team)));
            row.put("maxed", Boolean.toString(trap.getQueueLimit(team) <= team.getActiveTraps().size()));
            result.add(escapeValues(row));
        }
        return result;
    }

    private List<TrapEntry> configuredTraps() {
        List<TrapEntry> result = new ArrayList<>();
        for (String component : UpgradesManager.getConfiguration().getYml()
                .getStringList("category-traps.category-content")) {
            String[] parts = component.split(",");
            if (parts.length == 0) continue;
            MenuContent content = UpgradesManager.getMenuContent(parts[0]);
            if (!(content instanceof MenuBaseTrap)) continue;
            int slot = parts.length > 1 ? parseSlot(parts[1]) : -1;
            result.add(new TrapEntry((MenuBaseTrap) content, slot));
        }
        return result;
    }

    private int parseSlot(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private Inventory shopInventory(Player player) {
        if (ShopCache.getShopCache(player.getUniqueId()) == null) return null;
        String category = currentDialogValue(player, "category");
        List<Map<String, String>> items = visibleShopRows(
                shopItemRows(player, category, null), currentShopPage(player));
        Inventory inventory = Bukkit.createInventory(null, 18, "BedWars Shop Items");
        String selectedId = currentDialogValue(player, "selected_item");
        for (int slot = 0; slot < items.size(); slot++) {
            Map<String, String> row = items.get(slot);
            ItemStack item = shopItemStack(player, category, row.get("id"));
            if (item != null && row.get("id").equals(selectedId)) item = selectedShopStack(item);
            if (item != null) inventory.setItem(slot, item);
        }
        return inventory;
    }

    private Inventory shopTabsInventory(Player player) {
        if (ShopManager.shop == null) return null;
        Inventory inventory = Bukkit.createInventory(null, 9, "BedWars Shop Categories");
        String selectedCategory = currentDialogValue(player, "category");
        List<Map<String, String>> categories = shopCategoryRows(player, selectedCategory);
        for (int slot = 0; slot < Math.min(8, categories.size()); slot++) {
            Map<String, String> row = categories.get(slot);
            String key = row.get("key");
            ItemStack item;
            if ("quick-buy".equalsIgnoreCase(key)) {
                item = ShopManager.shop.getQuickBuyButton().getItemStack(player);
            } else {
                ShopCategory category = findCategory(key);
                item = category == null ? null : category.getItemStack(player);
            }
            if (item != null && key.equalsIgnoreCase(selectedCategory)) item = selectedShopStack(item);
            if (item != null) inventory.setItem(slot, item);
        }
        return inventory;
    }

    private Inventory selectedShopInventory(Player player) {
        if (ShopCache.getShopCache(player.getUniqueId()) == null) return null;
        String category = currentDialogValue(player, "category");
        List<Map<String, String>> items = visibleShopRows(
                shopItemRows(player, category, null), currentShopPage(player));
        String selectedId = currentDialogValue(player, "selected_item");
        Map<String, String> selected = items.stream()
                .filter(row -> selectedId.equals(row.get("id")))
                .findFirst().orElse(items.isEmpty() ? null : items.get(0));
        Inventory inventory = Bukkit.createInventory(null, 9, "Selected BedWars Shop Item");
        if (selected != null) {
            ItemStack item = shopItemStack(player, category, selected.get("id"));
            if (item != null) inventory.setItem(0, selectedShopStack(item));
        }
        return inventory;
    }

    private ItemStack shopItemStack(Player player, String categoryName, String itemId) {
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        if (cache == null || itemId == null) return null;
        if ("quick-buy".equalsIgnoreCase(categoryName)) {
            for (QuickBuyElement element : quickBuyElements(player)) {
                CategoryContent content = element.getCategoryContent();
                if (content != null && itemId.equals(content.getIdentifier())) return content.getItemStack(player, cache);
            }
            return null;
        }
        ShopCategory category = findCategory(categoryName);
        if (category == null) return null;
        for (CategoryContent content : category.getCategoryContentList()) {
            if (itemId.equals(content.getIdentifier())) return content.getItemStack(player, cache);
        }
        return null;
    }

    private ItemStack selectedShopStack(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) return stack;
        ItemStack selected = stack.clone();
        selected.addUnsafeEnchantment(Enchantment.DURABILITY, 1);
        ItemMeta meta = selected.getItemMeta();
        if (meta != null) {
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            selected.setItemMeta(meta);
        }
        return selected;
    }

    private Inventory trapsInventory(Player player) {
        IArena arena = dialogArena(player);
        ITeam team = dialogTeam(player, arena);
        if (team == null || !hasDialogArenaPlayer(player, arena)) return null;
        Inventory inventory = Bukkit.createInventory(null, 45, "BedWars Team Traps");
        for (TrapEntry entry : configuredTraps()) {
            if (entry.slot >= 0 && entry.slot < inventory.getSize()) {
                inventory.setItem(entry.slot, entry.trap.getDisplayItem(player, team));
            }
        }
        return inventory;
    }

    private Inventory upgradesInventory(Player player) {
        IArena arena = dialogArena(player);
        ITeam team = dialogTeam(player, arena);
        if (team == null || !hasDialogArenaPlayer(player, arena)) return null;
        Inventory inventory = Bukkit.createInventory(null, 54, "BedWars Team Upgrades");
        for (Map.Entry<Integer, MenuContent> entry
                : UpgradesManager.getMenuForArena(arena).getMenuContentBySlot().entrySet()) {
            if (entry.getKey() < inventory.getSize()) {
                inventory.setItem(entry.getKey(), entry.getValue().getDisplayItem(player, team));
            }
        }
        return inventory;
    }

    private String currentDialogValue(Player player, String key) {
        try {
            Object values = invokeApi("values", new Class<?>[]{Player.class}, player);
            if (!(values instanceof Map<?, ?>)) return "";
            Object value = ((Map<?, ?>) values).get(key);
            return value == null ? "" : String.valueOf(value);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao ler valores do dialogo atual.", ex);
            return "";
        }
    }

    private Map<String, String> escapeValues(Map<String, String> values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            result.put(entry.getKey(), escape(entry.getValue()));
        }
        return result;
    }

    private String escape(String value) {
        try {
            return (String) invokeApi("escape", new Class<?>[]{String.class}, value == null ? "" : value);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao escapar texto para o Dialog Engine.", ex);
            return value == null ? "" : value;
        }
    }

    private ModeStats modeStats(String group) {
        List<IArena> arenas = BedWars.getAPI().getArenaUtil().getArenas().stream()
                .filter(arena -> arena.getGroup().equalsIgnoreCase(group))
                .sorted(Comparator.comparing(IArena::getArenaName, String.CASE_INSENSITIVE_ORDER))
                .collect(Collectors.toList());
        int playing = 0;
        int queued = 0;
        for (IArena arena : arenas) {
            int players = (int) arena.getPlayers().stream().filter(arena::isPlayer).count();
            if (arena.getStatus() == GameState.playing) {
                playing += players;
            } else if (arena.getStatus() == GameState.waiting || arena.getStatus() == GameState.starting) {
                queued += players;
            }
        }
        String maps = arenas.stream().map(IArena::getDisplayName).reduce((a, b) -> a + ", " + b).orElse("—");
        return new ModeStats(arenas, playing, queued, maps);
    }

    private int serverOnlineCount() {
        return Bukkit.getOnlinePlayers().size();
    }

    private int countItems(Player player, Material material) {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == material) count += item.getAmount();
        }
        return count;
    }

    private MenuUpgrade findUpgrade(Player player, String name) {
        IArena arena = dialogArena(player);
        if (arena == null) return null;
        for (MenuContent content : UpgradesManager.getMenuForArena(arena).getMenuContentBySlot().values()) {
            if (content instanceof MenuUpgrade && content.getName().equalsIgnoreCase(name)) {
                return (MenuUpgrade) content;
            }
        }
        return null;
    }

    private MenuBaseTrap findTrap(Player player, String name) {
        for (TrapEntry entry : configuredTraps()) {
            if (entry.trap.getName().equalsIgnoreCase(name)) return entry.trap;
        }
        return null;
    }

    private ITeam getPlayingTeam(Player player) {
        IArena arena = dialogArena(player);
        return hasDialogArenaPlayer(player, arena) ? dialogTeam(player, arena) : null;
    }

    private IArena dialogArena(Player player) {
        PreviewContext preview = previewContexts.get(player.getUniqueId());
        return preview == null ? ArenaLookup.arena(player) : preview.arena;
    }

    private ITeam dialogTeam(Player player, IArena arena) {
        PreviewContext preview = previewContexts.get(player.getUniqueId());
        if (preview != null) return preview.team;
        return arena == null || !arena.isPlayer(player) ? null : arena.getTeam(player);
    }

    private boolean hasDialogArenaPlayer(Player player, IArena arena) {
        if (arena == null) return false;
        PreviewContext preview = previewContexts.get(player.getUniqueId());
        return preview != null && preview.arena == arena || arena.isPlayer(player);
    }

    private void clearPreview(UUID playerId) {
        previewPlayers.remove(playerId);
        previewContexts.remove(playerId);
        ShopCache cache = previewShopCaches.remove(playerId);
        if (cache != null && ShopCache.getShopCache(playerId) == cache) {
            cache.destroy();
        }
    }

    private ShopCategory findCategory(String name) {
        if (ShopManager.shop == null || name == null) return null;
        return ShopManager.shop.getCategoryList().stream()
                .filter(category -> category.getName().equalsIgnoreCase(name))
                .findFirst().orElse(null);
    }

    private ShopCategory firstShopCategory() {
        return ShopManager.shop == null || ShopManager.shop.getCategoryList().isEmpty()
                ? null : ShopManager.shop.getCategoryList().get(0);
    }

    private String contextString(Object context, String key) {
        if (context == null) return "";
        try {
            Class<?> contextType = engineLoader.loadClass("ai.resourcepack.dialogs.api.DialogContext");
            Object value = contextType.getMethod("get", String.class).invoke(context, key);
            return value == null ? "" : String.valueOf(value);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao ler o contexto do Dialog Engine.", ex);
            return "";
        }
    }

    private Player clickViewer(Object click) throws ReflectiveOperationException {
        Class<?> clickContext = engineLoader.loadClass("ai.resourcepack.dialogs.api.ClickContext");
        return (Player) clickContext.getMethod("viewer").invoke(click);
    }

    private Object invokeApi(String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        Class<?> contract = engineLoader.loadClass("ai.resourcepack.dialogs.api.DialogEngineAPI");
        Method method = contract.getMethod(name, signature);
        return method.invoke(api, args);
    }

    private Object invokeClickContext(Object clickContext, String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        Class<?> contract = engineLoader.loadClass("ai.resourcepack.dialogs.api.ClickContext");
        Method method = contract.getMethod(name, signature);
        return method.invoke(clickContext, args);
    }

    private void invokeActionApi(String name, Class<?>[] signature, Object... args) {
        if (api == null) return;
        try {
            invokeApi(name, signature, args);
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().log(Level.WARNING, "Falha ao executar " + name + " no Dialog Engine.", ex);
        }
    }

    private boolean isKnownScreen(String screen) {
        return Set.of("jogar", "play", "melhorias-time", "upgrades", "loja-aldeao", "shop").contains(screen);
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args) {
        if (method.getName().equals("toString")) {
            return proxy.getClass().getInterfaces()[0].getSimpleName() + " proxy";
        }
        if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
        if (method.getName().equals("equals")) return proxy == (args == null ? null : args[0]);
        return null;
    }

    @Override
    public void close() {
        if (connectionTask != null) {
            connectionTask.cancel();
            connectionTask = null;
        }
        if (api != null) {
            invokeActionApi("unregister", new Class<?>[]{Plugin.class}, plugin);
            api = null;
            engineLoader = null;
        }
        for (UUID playerId : Set.copyOf(previewPlayers)) clearPreview(playerId);
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    private enum Mode {
        SOLO("solo", "Solo", "Solo"),
        DOUBLES("duplas", "Doubles", "Duplas"),
        TRIOS("trios", "Trios", "Trios");

        private final String key;
        private final String group;
        private final String label;

        Mode(String key, String group, String label) {
            this.key = key;
            this.group = group;
            this.label = label;
        }
    }

    private static final class ModeStats {
        private final List<IArena> arenas;
        private final int playingPlayers;
        private final int queuedPlayers;
        private final String mapNames;

        private ModeStats(List<IArena> arenas, int playingPlayers, int queuedPlayers, String mapNames) {
            this.arenas = arenas;
            this.playingPlayers = playingPlayers;
            this.queuedPlayers = queuedPlayers;
            this.mapNames = mapNames;
        }
    }

    @FunctionalInterface
    private interface PlayerAction {
        void run(Player player, String argument, Object clickContext) throws ReflectiveOperationException;
    }

    @FunctionalInterface
    private interface PlayerInventoryFactory {
        Inventory create(Player player);
    }

    private static final class ArenaLookup {
        private static IArena arena(Player player) {
            return com.andrei1058.bedwars.arena.Arena.getArenaByPlayer(player);
        }
    }
}
