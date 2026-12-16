package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.events.server.ArenaRestartEvent;
import com.andrei1058.bedwars.api.events.gameplay.GameStateChangeEvent;
import com.andrei1058.bedwars.api.events.player.PlayerJoinArenaEvent;
import com.andrei1058.bedwars.api.events.player.PlayerLeaveArenaEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Votacao de estilo de combate por arena (Combate Java x Combate 1.8 via OCM).
 * Os votos sao coletados no estado waiting/starting; quando a partida comeca,
 * o modo vencedor e aplicado via OldCombatMechanicsAPI.setModesetForPlayer.
 */
final class CombatVoteManager implements Listener, AutoCloseable {
    static final String CHOICE_JAVA = "java";
    static final String CHOICE_OCM = "ocm";
    private static final String MENU_TITLE = "§6§lVotação de Combate";
    private static final int SLOT_JAVA = 11;
    private static final int SLOT_OCM = 15;
    private static final int SLOT_INFO = 4;

    private final JavaPlugin plugin;
    private final Map<String, Map<UUID, String>> votes = new HashMap<>();
    private final Map<String, String> decidedModeset = new HashMap<>();
    private Object ocApi;
    private Method ocSetModeset;
    private boolean ocWarned;
    private boolean ocHookFailed;
    private long ocNextHookAttempt;

    CombatVoteManager(JavaPlugin plugin) {
        this.plugin = plugin;
        hookOldCombatMechanics();
    }

    void enable() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public void close() {
        org.bukkit.event.HandlerList.unregisterAll(this);
        votes.clear();
        decidedModeset.clear();
        ocApi = null;
        ocSetModeset = null;
    }

    boolean isOcmAvailable() {
        return ocSetModeset != null;
    }

    /** Abre o menu de votacao se o jogador estiver em uma arena em espera/inicio. */
    void openMenu(Player player) {
        IArena arena = arenaOf(player);
        if (arena == null) {
            player.sendMessage("§cVocê precisa estar em uma partida de BedWars para votar.");
            return;
        }
        GameState state = arena.getStatus();
        if (state != GameState.waiting && state != GameState.starting) {
            player.sendMessage("§cA votação de combate só pode ser alterada enquanto a partida não começou.");
            return;
        }
        if (isBedrock(player)) {
            openBedrockForm(player, arena);
            return;
        }
        Inventory inv = Bukkit.createInventory(new VoteMenuHolder(arena.getArenaName()), 27, MENU_TITLE);
        inv.setItem(SLOT_INFO, infoItem(arena));
        inv.setItem(SLOT_JAVA, choiceItem(arena, CHOICE_JAVA));
        inv.setItem(SLOT_OCM, choiceItem(arena, CHOICE_OCM));
        player.openInventory(inv);
    }

    private IArena arenaOf(Player player) {
        return BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
    }

    private int count(String arenaName, String choice) {
        Map<UUID, String> arenaVotes = votes.get(arenaName);
        if (arenaVotes == null) return 0;
        int total = 0;
        for (String c : arenaVotes.values()) if (choice.equals(c)) total++;
        return total;
    }

    private ItemStack infoItem(IArena arena) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§e§lVotação de Combate");
        List<String> lore = new ArrayList<>();
        lore.add("§7Combate Java: §a" + count(arena.getArenaName(), CHOICE_JAVA) + " voto(s)");
        lore.add("§7Combate 1.8: §6" + count(arena.getArenaName(), CHOICE_OCM) + " voto(s)");
        lore.add("§8Empate ou ninguém vota = sorteio.");
        lore.add("§8A votação fecha quando a partida começar.");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack choiceItem(IArena arena, String choice) {
        boolean ocm = CHOICE_OCM.equals(choice);
        ItemStack item = new ItemStack(ocm ? Material.STONE_SWORD : Material.DIAMOND_SWORD);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ocm ? "§6§lCombate 1.8" : "§b§lCombate Java");
        List<String> lore = new ArrayList<>();
        lore.add(ocm
                ? "§7Estilo de combate do Minecraft 1.8 (OldCombatMechanics)."
                : "§7Mecânicas de combate modernas do Java.");
        lore.add("");
        lore.add("§7Votos: §f" + count(arena.getArenaName(), choice));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isBedrock(Player player) {
        try {
            return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Formulario Bedrock (Floodgate/Cumulus) com os dois estilos de combate. */
    private void openBedrockForm(Player player, IArena arena) {
        String arenaName = arena.getArenaName();
        int javaVotes = count(arenaName, CHOICE_JAVA);
        int ocmVotes = count(arenaName, CHOICE_OCM);
        String own = ownChoice(arenaName, player);
        SimpleForm form = SimpleForm.builder()
                .title("Votação de Combate")
                .content("§7Escolha o estilo de combate desta partida.\n"
                        + "§7Combate Java: §a" + javaVotes + " voto(s)\n"
                        + "§7Combate 1.8: §6" + ocmVotes + " voto(s)\n"
                        + (own == null ? "§8Você ainda não votou." : "§eSeu voto: " + (CHOICE_OCM.equals(own) ? "Combate 1.8" : "Combate Java"))
                        + "\n§8Empate ou ninguém vota = sorteio.")
                .button("§b⚔ Combate Java §7(" + javaVotes + ")")
                .button("§6⚔ Combate 1.8 §7(" + ocmVotes + ")")
                .validResultHandler((f, response) -> {
                    int id = response.clickedButtonId();
                    String choice = id == 1 ? CHOICE_OCM : CHOICE_JAVA;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Player p = Bukkit.getPlayer(player.getUniqueId());
                        if (p == null) return;
                        recordVote(arenaName, p, choice);
                        // Reenvia o form para atualizar os contadores.
                        IArena current = BedWars.getAPI().getArenaUtil().getArenaByName(arenaName);
                        if (current != null && (current.getStatus() == GameState.waiting || current.getStatus() == GameState.starting)) {
                            openBedrockForm(p, current);
                        }
                    });
                })
                .build();
        try {
            FloodgateApi.getInstance().sendForm(player.getUniqueId(), form);
        } catch (Throwable ex) {
            player.sendMessage("§cNão foi possível abrir o formulário de votação.");
        }
    }

    private void recordVote(String arenaName, Player player, String choice) {
        Map<UUID, String> arenaVotes = votes.computeIfAbsent(arenaName, k -> new HashMap<>());
        String previous = arenaVotes.put(player.getUniqueId(), choice);
        if (choice.equals(previous)) {
            player.sendMessage("§7Voto mantido: " + (choice.equals(CHOICE_OCM)
                    ? "§6Combate 1.8" : "§bCombate Java"));
        } else {
            player.sendMessage((previous == null ? "§aVoto registrado: " : "§eVoto alterado para: ")
                    + (choice.equals(CHOICE_OCM) ? "§6Combate 1.8" : "§bCombate Java"));
        }
    }

    private String ownChoice(String arenaName, Player player) {
        Map<UUID, String> arenaVotes = votes.get(arenaName);
        return arenaVotes == null ? null : arenaVotes.get(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVoteMenuClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof VoteMenuHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        VoteMenuHolder holder = (VoteMenuHolder) event.getInventory().getHolder();
        IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(holder.arenaName);
        if (arena == null) {
            player.closeInventory();
            return;
        }
        GameState state = arena.getStatus();
        if (state != GameState.waiting && state != GameState.starting) {
            player.sendMessage("§cA votação já foi encerrada.");
            player.closeInventory();
            return;
        }
        int slot = event.getRawSlot();
        String choice = null;
        if (slot == SLOT_JAVA) choice = CHOICE_JAVA;
        else if (slot == SLOT_OCM) choice = CHOICE_OCM;
        else return;
        if (event.getClick() == ClickType.RIGHT || event.getClick() == ClickType.SHIFT_RIGHT) {
            // botão direito remove o voto
            Map<UUID, String> arenaVotes = votes.get(holder.arenaName);
            if (arenaVotes != null && arenaVotes.remove(player.getUniqueId()) != null) {
                player.sendMessage("§eVoto removido.");
            }
        } else {
            recordVote(holder.arenaName, player, choice);
        }
        // Reabre o menu para atualizar os contadores.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) openMenu(player);
        });
    }

    @EventHandler
    public void onVoteMenuClose(InventoryCloseEvent event) {
        // mantido para simetria; nada a limpar pois o estado fica no mapa.
    }

    @EventHandler
    public void onGameStateChange(GameStateChangeEvent event) {
        if (event.getNewState() != GameState.playing) return;
        IArena arena = event.getArena();
        String arenaName = arena.getArenaName();
        Map<UUID, String> arenaVotes = votes.get(arenaName);
        int javaVotes = count(arenaName, CHOICE_JAVA);
        int ocmVotes = count(arenaName, CHOICE_OCM);
        // Empate (incluindo 0x0) cai em sorteio; maioria decide.
        String modeset;
        boolean sorteio = javaVotes == ocmVotes;
        if (sorteio) {
            modeset = java.util.concurrent.ThreadLocalRandom.current().nextBoolean() ? "old" : "new";
        } else {
            modeset = ocmVotes > javaVotes ? "old" : "new";
        }
        decidedModeset.put(arenaName, modeset);
        String label = "old".equals(modeset) ? "§6Combate 1.8" : "§bCombate Java";
        for (Player player : arena.getPlayers()) {
            player.sendMessage("§7[Combate] §fEstilo de combate da partida: " + label
                    + (sorteio ? " §8(sorteio)" : "")
                    + " §8(Java: " + javaVotes + " x 1.8: " + ocmVotes + ")");
            applyModeset(player, modeset);
        }
        if (arenaVotes != null) votes.remove(arenaName);
    }

    @EventHandler
    public void onArenaRestart(ArenaRestartEvent event) {
        votes.remove(event.getArenaName());
        decidedModeset.remove(event.getArenaName());
    }

    /** Jogadores que entram/reconectam durante a partida recebem o modo decidido. */
    @EventHandler
    public void onJoinArena(PlayerJoinArenaEvent event) {
        IArena arena = event.getArena();
        if (arena == null || arena.getStatus() != GameState.playing) return;
        String modeset = decidedModeset.get(arena.getArenaName());
        if (modeset != null) applyModeset(event.getPlayer(), modeset);
    }

    /** Sair da arena remove o voto: sem isso o voto ficava contando mesmo
     *  com o jogador ja no lobby (voto "duplo" ao reentrar). */
    @EventHandler
    public void onLeaveArena(PlayerLeaveArenaEvent event) {
        Map<UUID, String> arenaVotes = votes.get(event.getArena().getArenaName());
        if (arenaVotes != null) arenaVotes.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        for (Map<UUID, String> arenaVotes : votes.values()) arenaVotes.remove(id);
    }

    private void applyModeset(Player player, String modeset) {
        if (ocSetModeset == null) {
            tryHookOldCombatMechanics();
            if (ocSetModeset == null) {
                if (!ocWarned && ocHookFailed) {
                    ocWarned = true;
                    plugin.getLogger().info("OldCombatMechanics ausente; voto de combate registrado sem efeito.");
                }
                return;
            }
        }
        try {
            ocSetModeset.invoke(ocApi, player, modeset);
        } catch (Exception ex) {
            plugin.getLogger().warning("Falha ao aplicar modeset OCM '" + modeset + "' em " + player.getName() + ": " + ex.getMessage());
        }
    }

    private void hookOldCombatMechanics() {
        ocHookFailed = false;
        try {
            Class<?> mainClass = Class.forName("kernitus.plugin.OldCombatMechanics.OCMMain");
            Object instance = mainClass.getMethod("getInstance").invoke(null);
            if (instance == null) {
                ocHookFailed = true;
                return;
            }
            Field apiField = mainClass.getDeclaredField("api");
            apiField.setAccessible(true);
            Object api = apiField.get(instance);
            if (api == null) {
                ocHookFailed = true;
                return;
            }
            Method setter = api.getClass().getMethod("setModesetForPlayer", Player.class, String.class);
            this.ocApi = api;
            this.ocSetModeset = setter;
            plugin.getLogger().info("OldCombatMechanics vinculado; votacao de combate ativa (modesets old/new).");
        } catch (ReflectiveOperationException | LinkageError ex) {
            ocHookFailed = true;
        }
    }

    /** Tenta o hook no maximo 1x a cada 5s ate o OCM estar disponivel. */
    private void tryHookOldCombatMechanics() {
        long now = System.currentTimeMillis();
        if (now < ocNextHookAttempt) return;
        ocNextHookAttempt = now + 5000L;
        hookOldCombatMechanics();
    }

    private static final class VoteMenuHolder implements InventoryHolder {
        private final String arenaName;

        private VoteMenuHolder(String arenaName) {
            this.arenaName = arenaName;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }
}
