package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.arena.shop.IContentTier;
import com.andrei1058.bedwars.api.events.shop.ShopOpenEvent;
import com.andrei1058.bedwars.api.language.Language;
import com.andrei1058.bedwars.api.upgrades.MenuContent;
import com.andrei1058.bedwars.api.upgrades.UpgradesIndex;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.arena.ArenaGUI;
import com.andrei1058.bedwars.shop.ShopCache;
import com.andrei1058.bedwars.shop.ShopManager;
import com.andrei1058.bedwars.shop.main.CategoryContent;
import com.andrei1058.bedwars.shop.main.ShopCategory;
import com.andrei1058.bedwars.shop.main.ShopIndex;
import com.andrei1058.bedwars.stats.PlayerStats;
import com.andrei1058.bedwars.upgrades.UpgradesManager;
import com.andrei1058.bedwars.upgrades.menu.MenuCategory;
import com.andrei1058.bedwars.upgrades.menu.MenuSeparator;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.floodgate.api.FloodgateApi;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Formularios Bedrock (Floodgate/Cumulus) para os menus do RochaMinigames,
 * loja do aldeao, upgrades, seletor de arenas e estatisticas. Jogadores Java
 * continuam nos menus chest/dialogs existentes.
 */
public final class BedrockFormsManager implements Listener {
    private static final String ICON_BACK = "textures/ui/arrow_left.png";
    private static final String ICON_NEXT = "textures/items/arrow.png";
    private static final String ICON_SHOP = "textures/items/chest_minecart.png";
    private static final String ICON_BED = "textures/items/bed_red.png";
    private static final String ICON_SWORD = "textures/items/diamond_sword.png";
    private static final String ICON_STATS = "textures/ui/icon_book_writable.png";
    private static final String ICON_UPGRADES = "textures/items/diamond.png";
    private static final String ICON_DOOR = "textures/blocks/door_wood_lower.png";

    private final Plugin plugin;
    private final RochaMinigamesModule module;

    public BedrockFormsManager(Plugin plugin, RochaMinigamesModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    public void enable() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void close() {
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    public boolean isEnabledFor(Player player) {
        if (player == null) return false;
        if (!BedWars.config.getYml().getBoolean("minigames.bedrock-forms.enabled", true)) return false;
        return isBedrockPlayer(player);
    }

    public static boolean isBedrockPlayer(Player player) {
        if (player == null) return false;
        try {
            if (FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId())) return true;
        } catch (Throwable ignored) {
        }
        String name = player.getName();
        return name != null && (name.startsWith(".") || name.startsWith("_"));
    }

    private boolean feature(String key) {
        return BedWars.config.getYml().getBoolean("minigames.bedrock-forms." + key + ".enabled", true);
    }

    private void send(Player player, SimpleForm.Builder builder, List<Runnable> actions) {
        builder.validResultHandler((form, response) -> {
            int index = response.clickedButtonId();
            if (index < 0 || index >= actions.size()) return;
            Runnable action = actions.get(index);
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(player.getUniqueId());
                if (online != null) action.run();
            });
        });
        try {
            FloodgateApi.getInstance().sendForm(player.getUniqueId(), builder.build());
        } catch (Throwable ex) {
            plugin.getLogger().warning("Falha ao enviar formulario Bedrock para " + player.getName() + ": " + ex.getMessage());
        }
    }

    private void button(SimpleForm.Builder builder, List<Runnable> actions, String label, String icon, Runnable action) {
        builder.button(label, icon == null ? null : FormImage.of(FormImage.Type.PATH, icon));
        actions.add(action);
    }

    // ==================== Menus do lobby / modos ====================

    public void openMainMenu(Player player) {
        if (!isEnabledFor(player)) return;
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Minigames")
                .content("§7Escolha um modo de jogo.");
        List<Runnable> actions = new ArrayList<>();
        button(builder, actions, "§cBedWars\n§7Solo, Duplas, Trios e mapas", ICON_BED, () -> openBedWarsMenu(player));
        button(builder, actions, "§bDuelo 1v1\n§7Fila de duelo por modo", ICON_SWORD, () -> openDuelModesSafe(player));
        button(builder, actions, "§6FFA\n§7Mace PvP, NoDebuff e Axe PvP", ICON_SWORD, () -> openFfaModesSafe(player));
        button(builder, actions, "§cSair do Minigames\n§7Retorna ao lobby e restaura seus itens", ICON_DOOR, () -> leaveMinigames(player));
        send(player, builder, actions);
    }

    public void openBedWarsMenu(Player player) {
        if (!isEnabledFor(player)) return;
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("BedWars")
                .content("§7Filas e mapas do BedWars.");
        List<Runnable> actions = new ArrayList<>();
        button(builder, actions, bedWarsGroupLabel(player, "Solo"), ICON_BED, () -> module.joinRandomBedWarsGroup(player, "Solo"));
        button(builder, actions, bedWarsGroupLabel(player, "Duplas"), ICON_BED, () -> module.joinRandomBedWarsGroup(player, "Duplas"));
        button(builder, actions, bedWarsGroupLabel(player, "Trios"), ICON_BED, () -> module.joinRandomBedWarsGroup(player, "Trios"));
        button(builder, actions, "§cTodos os Mapas\n§7Escolha um mapa especifico", ICON_BED,
                () -> openMapPicker(player, true, null,
                        new ArrayList<>(module.bedWarsMaps.values()), "BedWars - Mapas"));
        button(builder, actions, "§7Voltar", ICON_BACK, () -> openMainMenu(player));
        send(player, builder, actions);
    }

    private String bedWarsGroupLabel(Player player, String group) {
        List<RochaMinigamesModule.BedWarsMap> maps = module.mapsForGroup(group);
        int queued = maps.stream().mapToInt(map -> module.getBedWarsQueuedCount(map.id())).sum();
        int playing = maps.stream().mapToInt(map -> module.getBedWarsPlayingCount(map.id())).sum();
        return "§c" + group + "\n§7Mapas: §f" + maps.size()
                + "  §7Fila: §e" + queued + "  §7Jogando: §a" + playing;
    }

    public void openFfaModes(Player player) {
        if (!isEnabledFor(player)) return;
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("FFA - Modos")
                .content("§7Escolha o modo FFA.");
        List<Runnable> actions = new ArrayList<>();
        addModeButtons(builder, actions, player, false);
        button(builder, actions, "§7Voltar", ICON_BACK, () -> openMainMenu(player));
        send(player, builder, actions);
    }

    public void openDuelModes(Player player) {
        if (!isEnabledFor(player)) return;
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Duelo 1v1 - Modos")
                .content("§7Escolha o modo para entrar na fila de duelo.");
        List<Runnable> actions = new ArrayList<>();
        addModeButtons(builder, actions, player, true);
        button(builder, actions, "§7Voltar", ICON_BACK, () -> openMainMenu(player));
        send(player, builder, actions);
    }

    private void addModeButtons(SimpleForm.Builder builder, List<Runnable> actions, Player player, boolean duel) {
        if (module.ffa == null) return;
        for (FfaMinigamesModule.MiniMode mode : module.ffa.getModes()) {
            if (duel) {
                button(builder, actions, "§b" + mode.display() + "\n§7Fila: §e"
                        + (module.duel == null ? 0 : module.duel.queuedCount(mode.id())),
                        ICON_SWORD, () -> {
                            if (module.duel != null) module.duel.joinQueue(player, mode.id());
                        });
            } else {
                button(builder, actions, "§6" + mode.display() + "\n§7Fila: §e" + module.ffa.getModeQueuedCount(mode.id())
                        + "  §7Jogando: §a" + module.ffa.getModePlayingCount(mode.id()),
                        ICON_SWORD, () -> openModeChoice(player, mode.id()));
            }
        }
    }

    public void openModeChoice(Player player, String modeId) {
        if (!isEnabledFor(player) || module.ffa == null) return;
        FfaMinigamesModule.MiniMode mode = module.ffa.getMode(modeId);
        if (mode == null) {
            player.sendMessage("§cModo FFA inválido.");
            return;
        }
        SimpleForm.Builder builder = SimpleForm.builder()
                .title(mode.display())
                .content("§7Escolha como quer lutar.");
        List<Runnable> actions = new ArrayList<>();
        button(builder, actions, "§aFFA - Todos contra todos\n§7Lutas livres contra todos os jogadores.",
                ICON_SWORD, () -> {
                    if (module.ffa != null) module.ffa.joinMode(player, modeId);
                });
        button(builder, actions, "§bDuelo 1v1\n§7Fila de duelo: §e"
                + (module.duel == null ? 0 : module.duel.queuedCount(modeId))
                + "\n§7Você será teleportado quando encontrar um oponente.",
                ICON_SWORD, () -> {
                    if (module.duel != null) module.duel.joinQueue(player, modeId);
                });
        button(builder, actions, "§7Voltar", ICON_BACK, () -> openFfaModesSafe(player));
        send(player, builder, actions);
    }

    public void openMapPicker(Player player, boolean bedwars, String modeId,
                              List<RochaMinigamesModule.BedWarsMap> maps, String title) {
        if (!isEnabledFor(player)) return;
        SimpleForm.Builder builder = SimpleForm.builder()
                .title(title == null ? "Mapas" : ChatColor.stripColor(title))
                .content("§7Escolha um mapa.");
        List<Runnable> actions = new ArrayList<>();
        for (RochaMinigamesModule.BedWarsMap map : maps) {
            String label;
            Runnable join;
            if (bedwars) {
                IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
                label = "§c" + map.display() + "\n§7Modo: §f" + module.displayGroup(map.group())
                        + "  §7Fila: §e" + module.getBedWarsModeQueuedCount(map.group())
                        + "  §7Jogando: §a" + module.getBedWarsModePlayingCount(map.group())
                        + "\n§7Status: §f" + (arena == null ? "Descarregado" : module.displayStatus(arena));
                join = () -> module.requestBedWarsArena(player, map.id());
            } else {
                int queued = module.ffa == null ? 0 : module.ffa.getQueuedCount(map.id());
                int playing = module.ffa == null ? 0 : module.ffa.getPlayingCount(map.id());
                label = "§6" + map.display() + "\n§7Fila: §e" + queued + "  §7Jogando: §a" + playing;
                join = () -> {
                    if (module.ffa != null) module.ffa.join(player, modeId, map.id());
                };
            }
            button(builder, actions, label, ICON_BED, join);
        }
        button(builder, actions, "§7Voltar", ICON_BACK, () -> { if (bedwars) openBedWarsMenu(player); else openFfaModesSafe(player); });
        send(player, builder, actions);
    }

    private void openFfaModesSafe(Player player) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(player.getUniqueId());
            if (online != null) openFfaModes(online);
        });
    }

    private void openDuelModesSafe(Player player) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(player.getUniqueId());
            if (online != null) openDuelModes(online);
        });
    }

    private void leaveMinigames(Player player) {
        boolean left = module.duel != null && module.duel.leaveAny(player, true);
        if (!left && (module.ffa == null || !module.ffa.leaveAny(player, true))) {
            player.sendMessage("§cVocê não está em uma partida de Minigames.");
        }
    }

    // ==================== Seletor de arenas (busssola) ====================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArenaSelectorOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;
        Player player = (Player) event.getPlayer();
        if (!isEnabledFor(player)) return;
        if (!feature("arena-selector")) return;
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof ArenaGUI.ArenaSelectorHolder)) return;
        event.setCancelled(true);
        String group = ((ArenaGUI.ArenaSelectorHolder) holder).getGroup();
        Bukkit.getScheduler().runTask(plugin, () -> openArenaSelector(player, group));
    }

    private void openArenaSelector(Player player, String group) {
        if (!isEnabledFor(player)) return;
        List<IArena> arenas = new ArrayList<>();
        for (IArena arena : Arena.getArenas()) {
            if (arena == null) continue;
            if (group == null || group.equalsIgnoreCase("default") || group.equalsIgnoreCase(arena.getGroup())) {
                arenas.add(arena);
            }
        }
        arenas = Arena.getSorted(arenas);
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Seletor de Arena")
                .content("§7Escolha uma arena.");
        List<Runnable> actions = new ArrayList<>();
        for (IArena arena : arenas) {
            button(builder, actions, arenaLabel(player, arena), ICON_BED, () -> joinArena(player, arena));
        }
        send(player, builder, actions);
    }

    private String arenaLabel(Player player, IArena arena) {
        String status;
        try {
            status = clean(arena.getDisplayStatus(Language.getPlayerLanguage(player)));
        } catch (RuntimeException ex) {
            status = module.displayStatus(arena);
        }
        return clean(arena.getDisplayName()) + "\n" + status
                + " - " + arena.getPlayers().size() + "/" + arena.getMaxPlayers();
    }

    private void joinArena(Player player, IArena arena) {
        if (player == null || !player.isOnline() || arena == null) return;
        if (arena.getStatus() != GameState.waiting && arena.getStatus() != GameState.starting) {
            player.sendMessage("§cEssa arena ja esta em jogo.");
            return;
        }
        if (arena.getPlayers().size() >= arena.getMaxPlayers()) {
            player.sendMessage("§cEssa arena esta cheia.");
            return;
        }
        arena.addPlayer(player, false);
    }

    // ==================== Loja do aldeao ====================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onShopOpen(ShopOpenEvent event) {
        Player player = event.getPlayer();
        if (!feature("shop") || !isEnabledFor(player)) return;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> openShopCategories(player));
    }

    public void openShopCategories(Player player) {
        openShopCategories(player, 0);
    }

    private static final int FORM_PAGE_SIZE = 10;

    public void openShopCategories(Player player, int page) {
        ShopIndex shop = ShopManager.getShop();
        if (player == null || !player.isOnline() || shop == null || !isEnabledFor(player)) return;
        List<ShopCategory> categories = shop.getCategoryList();
        int pages = Math.max(1, (categories.size() + FORM_PAGE_SIZE - 1) / FORM_PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, pages - 1));
        int from = safePage * FORM_PAGE_SIZE;
        int to = Math.min(categories.size(), from + FORM_PAGE_SIZE);
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Loja do Aldeao")
                .content(currencyLine(player) + "\n§7Escolha uma categoria."
                        + (pages > 1 ? "\n§8Pagina " + (safePage + 1) + "/" + pages : ""));
        List<Runnable> actions = new ArrayList<>();
        for (int i = from; i < to; i++) {
            ShopCategory category = categories.get(i);
            button(builder, actions, cleanName(category.getItemStack(player), category.getName()),
                    categoryIcon(player, category), () -> openShopCategory(player, category, 0));
        }
        if (pages > 1) {
            if (safePage > 0) {
                button(builder, actions, "§7‹ Anterior", ICON_BACK, () -> openShopCategories(player, safePage - 1));
            }
            if (safePage + 1 < pages) {
                button(builder, actions, "§7Proxima ›", ICON_NEXT, () -> openShopCategories(player, safePage + 1));
            }
        }
        send(player, builder, actions);
    }

    private void openShopCategory(Player player, ShopCategory category) {
        openShopCategory(player, category, 0);
    }

    private void openShopCategory(Player player, ShopCategory category, int page) {
        if (player == null || !player.isOnline() || category == null || !isEnabledFor(player)) return;
        List<CategoryContent> contents = category.getCategoryContentList();
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        int pages = Math.max(1, (contents.size() + FORM_PAGE_SIZE - 1) / FORM_PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, pages - 1));
        int from = safePage * FORM_PAGE_SIZE;
        int to = Math.min(contents.size(), from + FORM_PAGE_SIZE);
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Loja - " + clean(category.getName()))
                .content(currencyLine(player) + "\n§7Toque em um item para comprar."
                        + (pages > 1 ? "\n§8Pagina " + (safePage + 1) + "/" + pages : ""));
        List<Runnable> actions = new ArrayList<>();
        for (int i = from; i < to; i++) {
            CategoryContent content = contents.get(i);
            button(builder, actions, itemLabel(player, cache, content),
                    itemIcon(player, cache, content, category),
                    () -> buyShopItem(player, content, category, safePage));
        }
        button(builder, actions, "§7Categorias", ICON_BACK, () -> openShopCategories(player, 0));
        if (pages > 1) {
            if (safePage > 0) {
                button(builder, actions, "§7‹ Anterior", ICON_BACK, () -> openShopCategory(player, category, safePage - 1));
            }
            if (safePage + 1 < pages) {
                button(builder, actions, "§7Proxima ›", ICON_NEXT, () -> openShopCategory(player, category, safePage + 1));
            }
        }
        send(player, builder, actions);
    }

    private void buyShopItem(Player player, CategoryContent content, ShopCategory category, int page) {
        ShopCache cache = ShopCache.getShopCache(player.getUniqueId());
        IArena arena = Arena.getArenaByPlayer(player);
        if (cache == null || arena == null || !arena.isPlayer(player)) return;
        try {
            content.executeFromDialog(player, cache, 1);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Falha em compra Bedrock de " + player.getName()
                    + " (" + content.getIdentifier() + "): " + ex.getMessage());
        } finally {
            Bukkit.getScheduler().runTaskLater(plugin, () -> openShopCategory(player, category, page), 2L);
        }
    }

    private String itemLabel(Player player, ShopCache cache, CategoryContent content) {
        ItemStack stack = content.getItemStack(player, cache);
        String name = cleanName(stack, content.getIdentifier());
        if (content.getContentTiers().isEmpty()) return name;
        int tierIndex = cache == null ? 0 : Math.max(0, cache.getContentTier(content.getIdentifier()));
        if (tierIndex >= content.getContentTiers().size()) {
            tierIndex = Math.max(0, content.getContentTiers().size() - 1);
        }
        IContentTier tier = content.getContentTiers().get(tierIndex);
        boolean maxed = cache != null && cache.getContentTier(content.getIdentifier()) >= content.getContentTiers().size()
                && content.isPermanent() && cache.hasCachedItem(content);
        return name + "\n" + tier.getPrice() + " " + currencyName(tier.getCurrency())
                + (maxed ? "\n§aMaximo" : "");
    }

    private String currencyLine(Player player) {
        return "§7Ferro: §f" + count(player, Material.IRON_INGOT)
                + "  §7Ouro: §f" + count(player, Material.GOLD_INGOT)
                + "  §7Diamante: §f" + count(player, Material.DIAMOND)
                + "  §7Esmeralda: §f" + count(player, Material.EMERALD);
    }

    private int count(Player player, Material material) {
        int total = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == material) total += item.getAmount();
        }
        return total;
    }

    private String currencyName(Material material) {
        if (material == Material.IRON_INGOT) return "ferro";
        if (material == Material.GOLD_INGOT) return "ouro";
        if (material == Material.DIAMOND) return "diamante";
        if (material == Material.EMERALD) return "esmeralda";
        return material == null ? "recurso" : material.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private String categoryIcon(Player player, ShopCategory category) {
        String name = cleanName(category.getItemStack(player), category.getName()).toLowerCase(Locale.ROOT);
        String raw = String.valueOf(category.getName()).toLowerCase(Locale.ROOT);
        String key = name + " " + raw;
        if (key.contains("block") || key.contains("bloco")) return "textures/blocks/wool_colored_white.png";
        if (key.contains("weapon") || key.contains("arma") || key.contains("sword") || key.contains("espada")) return ICON_SWORD;
        if (key.contains("armor") || key.contains("armour") || key.contains("armadura")) return "textures/items/iron_chestplate.png";
        if (key.contains("tool") || key.contains("ferrament")) return "textures/items/iron_pickaxe.png";
        if (key.contains("bow") || key.contains("arco")) return "textures/items/bow_standby.png";
        if (key.contains("potion") || key.contains("pocao") || key.contains("poção")) return "textures/items/potion_bottle_heal.png";
        if (key.contains("misc") || key.contains("util") || key.contains("especial")) return "textures/items/ender_pearl.png";
        ItemStack stack = category.getItemStack(player);
        return materialIcon(stack == null ? null : stack.getType(), ICON_SHOP);
    }

    private String itemIcon(Player player, ShopCache cache, CategoryContent content, ShopCategory category) {
        ItemStack stack = content.getItemStack(player, cache);
        if (stack != null && stack.getType() != Material.AIR) {
            return materialIcon(stack.getType(), categoryIcon(player, category));
        }
        return categoryIcon(player, category);
    }

    /**
     * Mesma tabela de icones da referencia RochaBedrockFormsManager: cobre
     * la/terracota/concreto/placas/troncos coloridos, ferramentas, armaduras,
     * ovos geradores e itens comuns do shop de BedWars.
     */
    private String materialIcon(Material material, String fallback) {
        if (material == null) return fallback;
        String direct = directItemIcon(material.name());
        if (direct != null) return direct;
        String id = material.name().toLowerCase(Locale.ROOT);
        if (id.endsWith("_wool")) return "textures/blocks/wool_colored_" + bedrockColor(id.replace("_wool", "")) + ".png";
        if (id.endsWith("_terracotta")) return "textures/blocks/hardened_clay_stained_" + bedrockColor(id.replace("_terracotta", "")) + ".png";
        if (id.endsWith("_concrete")) return "textures/blocks/concrete_" + bedrockColor(id.replace("_concrete", "")) + ".png";
        if (id.endsWith("_planks")) return "textures/blocks/planks_" + bedrockTextureName(id.replace("_planks", "")) + ".png";
        if (id.endsWith("_log")) return "textures/blocks/log_" + bedrockTextureName(id.replace("_log", "")) + ".png";
        // Materiais que nao existem no enum da API 1.8.8 de compilacao
        // (o servidor roda uma versao moderna, entao comparamos pelo nome).
        if ("bricks".equals(id)) return "textures/items/brick.png";
        if ("fire_charge".equals(id)) return "textures/items/fireball.png";
        if ("wooden_axe".equals(id)) return "textures/items/wood_axe.png";
        if ("wooden_pickaxe".equals(id)) return "textures/items/wood_pickaxe.png";
        if ("wooden_sword".equals(id)) return "textures/items/wood_sword.png";
        if ("snowball".equals(id) || "snow_ball".equals(id)) return "textures/items/snowball.png";
        if ("sponge".equals(id)) return "textures/blocks/sponge.png";
        switch (material) {
            case ARROW: return "textures/items/arrow.png";
            case BLAZE_POWDER: return "textures/items/blaze_powder.png";
            case BLAZE_ROD: return "textures/items/blaze_rod.png";
            case BOW: return "textures/items/bow_standby.png";
            case CHAINMAIL_BOOTS: return "textures/items/chainmail_boots.png";
            case CHAINMAIL_CHESTPLATE: return "textures/items/chainmail_chestplate.png";
            case CHEST: return "textures/blocks/chest_front.png";
            case COMPASS: return "textures/items/compass_item.png";
            case DIAMOND: return "textures/items/diamond.png";
            case DIAMOND_SWORD: return "textures/items/diamond_sword.png";
            case EGG: return "textures/items/egg.png";
            case EMERALD: return "textures/items/emerald.png";
            case ENDER_PEARL: return "textures/items/ender_pearl.png";
            case FISHING_ROD: return "textures/items/fishing_rod_uncast.png";
            case GLASS: return "textures/blocks/glass.png";
            case GOLD_INGOT: return "textures/items/gold_ingot.png";
            case GOLDEN_APPLE: return "textures/items/apple_golden.png";
            case IRON_BOOTS: return "textures/items/iron_boots.png";
            case IRON_CHESTPLATE: return "textures/items/iron_chestplate.png";
            case IRON_INGOT: return "textures/items/iron_ingot.png";
            case IRON_PICKAXE: return "textures/items/iron_pickaxe.png";
            case IRON_SWORD: return "textures/items/iron_sword.png";
            case LADDER: return "textures/blocks/ladder.png";
            case MILK_BUCKET: return "textures/items/bucket_milk.png";
            case POTION: return "textures/items/potion_bottle_heal.png";
            case SHEARS: return "textures/items/shears.png";
            case SLIME_BALL: return "textures/items/slimeball.png";
            case STICK: return "textures/items/stick.png";
            case STONE_SWORD: return "textures/items/stone_sword.png";
            case TNT: return "textures/blocks/tnt_side.png";
            case WATER_BUCKET: return "textures/items/bucket_water.png";
            default:
                return material.isBlock() ? "textures/blocks/wool_colored_white.png" : fallback;
        }
    }

    private String directItemIcon(String materialName) {
        if (materialName == null) return null;
        String id = materialName.toLowerCase(Locale.ROOT);
        for (String suffix : List.of("_sword", "_pickaxe", "_axe", "_shovel", "_hoe")) {
            if (id.endsWith(suffix)) {
                return "textures/items/" + bedrockTextureName(id) + ".png";
            }
        }
        for (String suffix : List.of("_helmet", "_chestplate", "_leggings", "_boots")) {
            if (id.endsWith(suffix)) {
                return "textures/items/" + bedrockTextureName(id) + ".png";
            }
        }
        if (id.endsWith("_spawn_egg")) {
            return "textures/items/spawn_eggs/spawn_egg_" + bedrockTextureName(id.replace("_spawn_egg", "")) + ".png";
        }
        switch (id) {
            case "crossbow": return "textures/items/crossbow_standby.png";
            case "shield": return "textures/items/shield.png";
            case "trident": return "textures/items/trident.png";
            default: return null;
        }
    }

    private String bedrockColor(String color) {
        if ("light_gray".equals(color)) return "silver";
        return color;
    }

    private String bedrockTextureName(String id) {
        return id.replace("golden_", "gold_").replace("wooden_", "wood_");
    }

    // ==================== Upgrades e estatisticas ====================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onUpgradesOrStatsOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;
        Player player = (Player) event.getPlayer();
        if (!isEnabledFor(player)) return;
        String title = clean(event.getView().getTitle()).toLowerCase(Locale.ROOT);
        boolean upgrades = feature("upgrades")
                && (title.contains("upgrade") || title.contains("melhoria")
                || title.contains("armadilha") || title.contains("trap"));
        boolean stats = feature("stats")
                && (title.contains("estatis") || title.contains("stats")
                || title.contains("status") || title.contains("perfil"));
        if (!upgrades && !stats) return;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (upgrades) openTeamUpgrades(player); else openStats(player);
        });
    }

    private void openTeamUpgrades(Player player) {
        if (!isEnabledFor(player)) return;
        IArena arena = Arena.getArenaByPlayer(player);
        if (arena == null || !arena.isPlayer(player)) return;
        ITeam team = arena.getTeam(player);
        if (team == null) return;
        UpgradesIndex index = UpgradesManager.getMenuForArena(arena);
        if (index == null) {
            player.sendMessage("§cUpgrades indisponiveis.");
            return;
        }
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Upgrades")
                .content("§7Diamantes: §f" + count(player, Material.DIAMOND)
                        + "  §7Esmeraldas: §f" + count(player, Material.EMERALD));
        List<Runnable> actions = new ArrayList<>();
        for (Map.Entry<Integer, MenuContent> entry : index.getMenuContentBySlot().entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getKey))
                .toList()) {
            MenuContent content = entry.getValue();
            if (content == null || content instanceof MenuSeparator) continue;
            ItemStack item = content.getDisplayItem(player, team);
            if (item == null || item.getType() == Material.AIR) continue;
            if (content instanceof MenuCategory) {
                button(builder, actions, upgradeLabel(item, content),
                        materialIcon(item.getType(), ICON_UPGRADES),
                        () -> openUpgradeCategory(player, team, (MenuCategory) content));
                continue;
            }
            button(builder, actions, upgradeLabel(item, content),
                    materialIcon(item.getType(), ICON_UPGRADES), () -> {
                try {
                    content.onClick(player, ClickType.LEFT, team);
                } catch (RuntimeException ex) {
                    plugin.getLogger().warning("Falha em upgrade Bedrock de " + player.getName() + ": " + ex.getMessage());
                } finally {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> openTeamUpgrades(player), 2L);
                }
            });
        }
        send(player, builder, actions);
    }

    /** Nome + lore do item de display, igual a informacao do chest GUI. */
    private String upgradeLabel(ItemStack item, MenuContent content) {
        StringBuilder label = new StringBuilder(cleanName(item, content.getName()));
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasLore() && meta.getLore() != null) {
            int lines = 0;
            for (String lore : meta.getLore()) {
                if (lines >= 5) break;
                String cleanLore = clean(lore);
                if (cleanLore.isEmpty()) continue;
                label.append('\n').append(cleanLore);
                lines++;
            }
        }
        return label.toString();
    }

    /**
     * Submenu de uma {@link MenuCategory} (ex.: armadilhas). O mapa interno e
     * privado, entao lemos via reflexao para montar os mesmos itens do chest.
     */
    private void openUpgradeCategory(Player player, ITeam team, MenuCategory category) {
        if (!isEnabledFor(player)) return;
        List<Map.Entry<Integer, MenuContent>> entries;
        try {
            Field field = MenuCategory.class.getDeclaredField("menuContentBySlot");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, MenuContent> map = (Map<Integer, MenuContent>) field.get(category);
            entries = new ArrayList<>(map.entrySet());
            entries.sort(Comparator.comparingInt(Map.Entry::getKey));
        } catch (ReflectiveOperationException | RuntimeException ex) {
            plugin.getLogger().warning("Falha ao ler submenu de upgrades: " + ex.getMessage());
            return;
        }
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Upgrades - " + cleanName(category.getDisplayItem(player, team), category.getName()))
                .content("§7Toque em um item para comprar.");
        List<Runnable> actions = new ArrayList<>();
        for (Map.Entry<Integer, MenuContent> entry : entries) {
            MenuContent content = entry.getValue();
            if (content == null || content instanceof MenuSeparator) continue;
            ItemStack item = content.getDisplayItem(player, team);
            if (item == null || item.getType() == Material.AIR) continue;
            button(builder, actions, upgradeLabel(item, content),
                    materialIcon(item.getType(), ICON_UPGRADES), () -> {
                try {
                    content.onClick(player, ClickType.LEFT, team);
                } catch (RuntimeException ex) {
                    plugin.getLogger().warning("Falha em upgrade Bedrock de " + player.getName() + ": " + ex.getMessage());
                } finally {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> openUpgradeCategory(player, team, category), 2L);
                }
            });
        }
        button(builder, actions, "§7Voltar", ICON_BACK, () -> openTeamUpgrades(player));
        send(player, builder, actions);
    }

    private void openStats(Player player) {
        if (!isEnabledFor(player)) return;
        PlayerStats stats = BedWars.getStatsManager().get(player.getUniqueId());
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("Estatisticas")
                .content("§7Resumo do BedWars.");
        List<Runnable> actions = new ArrayList<>();
        statsButton(builder, actions, "Vitorias\n" + stat(stats == null ? 0 : stats.getWins()), "textures/ui/trophy.png");
        statsButton(builder, actions, "Abates\n" + stat(stats == null ? 0 : stats.getKills()), ICON_SWORD);
        statsButton(builder, actions, "Finais\n" + stat(stats == null ? 0 : stats.getFinalKills()), "textures/items/bow_standby.png");
        statsButton(builder, actions, "Camas\n" + stat(stats == null ? 0 : stats.getBedsDestroyed()), ICON_BED);
        statsButton(builder, actions, "Partidas\n" + stat(stats == null ? 0 : stats.getGamesPlayed()), ICON_STATS);
        statsButton(builder, actions, "Derrotas\n" + stat(stats == null ? 0 : stats.getLosses()), "textures/ui/icon_sad.png");
        send(player, builder, actions);
    }

    private void statsButton(SimpleForm.Builder builder, List<Runnable> actions, String label, String icon) {
        builder.button(label, FormImage.of(FormImage.Type.PATH, icon));
        actions.add(() -> {});
    }

    private String stat(int value) {
        return String.valueOf(Math.max(0, value));
    }

    // ==================== Utilitarios ====================

    private String cleanName(ItemStack item, String fallback) {
        if (item != null) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasDisplayName()) return clean(meta.getDisplayName());
            if (item.getType() != Material.AIR) {
                return clean(item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '));
            }
        }
        return clean(fallback == null ? "Item" : fallback);
    }

    private String clean(String text) {
        String stripped = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', String.valueOf(text)));
        return stripped == null ? "" : stripped.replace("{levelGlyph}", "").replace("\\n", "\n").trim();
    }
}
