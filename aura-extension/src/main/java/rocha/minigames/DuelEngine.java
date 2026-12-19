package rocha.minigames;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.presence.PresenceContext;
import rocha.aura.api.presence.PresenceTeam;
import rocha.aura.api.presence.SidebarContent;
import rocha.aura.api.session.ContextSessionApi;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 1v1 duel inside the Lite extension shell: direct challenge with
 * accept/decline (Bedrock modal form, Java chest screen, closing
 * either declines; clickable chat as the same answer path), a queue
 * that pairs two waiting players, its own kit, countdown, win/lose
 * and draw on the time limit. Leaving or disconnecting resolves the
 * duel for the opponent; the host session restores the exact
 * survival profile either way. Legacy duel arenas (wild_04/wild_05
 * in the FFA world) are reused when present, otherwise a generated
 * arena in the duel world is built, so no manual setup is needed.
 */
final class DuelEngine implements Listener {
    static final String MODE_ID = "duel";

    private record Arena(String id, String worldName,
                         MinigamesConfig.Point spawnA,
                         MinigamesConfig.Point spawnB,
                         MinigamesConfig.Bounds bounds,
                         boolean generated) {}

    private static final class Duel {
        final String id;
        final Arena arena;
        final UUID a;
        final UUID b;
        String nameA = "?";
        String nameB = "?";
        int countdown;
        int elapsed;
        int waitTicks;
        boolean running;
        boolean finished;

        Duel(String id, Arena arena, UUID a, UUID b) {
            this.id = id;
            this.arena = arena;
            this.a = a;
            this.b = b;
        }

        UUID opponent(UUID id) {
            return id.equals(a) ? b : a;
        }

        boolean involves(UUID id) {
            return id.equals(a) || id.equals(b);
        }
    }

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final MinigamesConfig config;
    private final PlayerDataStore data;
    private final MinigameService service;
    private final BedrockForms forms;
    private final MatchRules.Invites invites = new MatchRules.Invites();
    private final Map<UUID, Duel> byPlayer = new HashMap<>();
    private final List<Duel> duels = new ArrayList<>();
    private final List<UUID> queue = new ArrayList<>();
    private List<Arena> arenas = List.of();
    private Object tickTask;
    private int duelCounter;

    DuelEngine(ExtensionContext context, MinigamesLang lang,
               MinigamesConfig config, PlayerDataStore data,
               MinigameService service, BedrockForms forms) {
        this.context = context;
        this.lang = lang;
        this.config = config;
        this.data = data;
        this.service = service;
        this.forms = forms;
    }

    void start() {
        ensureArenas();
        try {
            tickTask = Bukkit.getGlobalRegionScheduler()
                    .runAtFixedRate(context.plugin(),
                            task -> tick(), 20, 20);
        } catch (Throwable ignored) {
            tickTask = Bukkit.getScheduler().runTaskTimer(
                    context.plugin(), this::tick, 20, 20);
        }
    }

    void shutdown() {
        if (tickTask instanceof org.bukkit.scheduler.BukkitTask task)
            task.cancel();
        else if (tickTask instanceof io.papermc.paper.threadedregions
                .scheduler.ScheduledTask task)
            task.cancel();
        duels.clear();
        byPlayer.clear();
        queue.clear();
    }

    /**
     * Generated arena always exists; legacy duel arenas join when
     * their world and center are really there (config migrated in
     * Marco 2/3), never as a fake teleport into the void.
     */
    void ensureArenas() {
        List<Arena> found = new ArrayList<>();
        World duelWorld = service.ensureWorldRaw(config.duelWorld());
        if (duelWorld != null) {
            buildGeneratedArena(duelWorld);
            found.add(new Arena("default", config.duelWorld(),
                    new MinigamesConfig.Point(-8.5, 65, 0.5, -90, 0),
                    new MinigamesConfig.Point(8.5, 65, 0.5, 90, 0),
                    new MinigamesConfig.Bounds(-13, 60, -13, 13, 90,
                            13),
                    true));
        }
        for (String arenaId : config.legacyDuelArenaIds()) {
            Arena legacy = legacyArena(arenaId);
            if (legacy != null) found.add(legacy);
        }
        arenas = List.copyOf(found);
    }

    private Arena legacyArena(String arenaId) {
        for (File folder : config.legacyRochaFolders()) {
            File file = new File(folder, "config.yml");
            if (!file.isFile()) continue;
            YamlConfiguration legacy =
                    YamlConfiguration.loadConfiguration(file);
            String base = "arenas." + arenaId;
            List<?> center = legacy.getList(base + ".center");
            List<?> min = legacy.getList(base + ".min");
            List<?> max = legacy.getList(base + ".max");
            List<?> spawns = legacy.getList("shared-spawns");
            if (center == null || center.size() < 3 || spawns == null
                    || spawns.size() < 2
                    || !config.worldFolderExists(config.arenaWorld()))
                return null;
            double cx = MinigamesConfig.number(center.get(0));
            double cy = MinigamesConfig.number(center.get(1));
            double cz = MinigamesConfig.number(center.get(2));
            MinigamesConfig.Point a = offsetPoint(cx, cy, cz,
                    spawns.get(0));
            MinigamesConfig.Point b = offsetPoint(cx, cy, cz,
                    spawns.get(spawns.size() / 2));
            if (a == null || b == null) return null;
            MinigamesConfig.Bounds bounds = null;
            if (min != null && max != null && min.size() >= 3
                    && max.size() >= 3)
                bounds = new MinigamesConfig.Bounds(
                        (int) MinigamesConfig.number(min.get(0)),
                        (int) MinigamesConfig.number(min.get(1)),
                        (int) MinigamesConfig.number(min.get(2)),
                        (int) MinigamesConfig.number(max.get(0)),
                        (int) MinigamesConfig.number(max.get(1)),
                        (int) MinigamesConfig.number(max.get(2)));
            service.ensureWorldRaw(config.arenaWorld());
            return new Arena(arenaId, config.arenaWorld(), a, b,
                    bounds, false);
        }
        return null;
    }

    private MinigamesConfig.Point offsetPoint(double cx, double cy,
                                              double cz, Object raw) {
        if (!(raw instanceof List<?> offset) || offset.size() < 3)
            return null;
        double x = cx + MinigamesConfig.number(offset.get(0)) + 0.5;
        double y = cy + MinigamesConfig.number(offset.get(1));
        double z = cz + MinigamesConfig.number(offset.get(2)) + 0.5;
        float yaw = (float) Math.toDegrees(
                Math.atan2(-(cx - x), cz - z));
        return new MinigamesConfig.Point(x, y, z, yaw, 0);
    }

    private void buildGeneratedArena(World world) {
        int y = 64;
        for (int x = -12; x <= 12; x++)
            for (int z = -12; z <= 12; z++) {
                Block floor = world.getBlockAt(x, y, z);
                if (floor.getType() == Material.AIR)
                    floor.setType(Math.abs(x) == 12
                                    || Math.abs(z) == 12
                                    ? Material.STONE_BRICKS
                                    : Material.SMOOTH_STONE, false);
                if (Math.abs(x) == 12 || Math.abs(z) == 12)
                    for (int wall = 1; wall <= 3; wall++) {
                        Block block = world.getBlockAt(x, y + wall, z);
                        if (block.getType() == Material.AIR)
                            block.setType(Material.GLASS, false);
                    }
            }
        world.setSpawnLocation(0, y + 1, 0);
    }

    boolean inDuel(Player player) {
        return byPlayer.containsKey(player.getUniqueId());
    }

    int playerCount() {
        return byPlayer.size() + queue.size();
    }

    // ---- invite / queue ----

    void challenge(Player challenger, Player target) {
        if (target == null || !target.isOnline()) {
            challenger.sendMessage(lang.tr("duel.target-offline"));
            return;
        }
        if (challenger.equals(target)) {
            challenger.sendMessage(lang.tr("duel.self"));
            return;
        }
        if (!eligible(challenger)) {
            challenger.sendMessage(lang.tr("duel.busy-self"));
            return;
        }
        if (!eligible(target)) {
            challenger.sendMessage(lang.tr("duel.busy-target",
                    "player", target.getName()));
            return;
        }
        long now = System.currentTimeMillis();
        if (!invites.send(challenger.getUniqueId(),
                target.getUniqueId(), now,
                config.duelInviteExpireSeconds() * 1000L)) {
            challenger.sendMessage(lang.tr("duel.invite-pending",
                    "player", target.getName()));
            return;
        }
        challenger.sendMessage(lang.tr("duel.invite-sent", "player",
                target.getName(), "seconds",
                Integer.toString(config.duelInviteExpireSeconds())));
        target.sendMessage(lang.tr("duel.invite-received", "player",
                challenger.getName(), "seconds",
                Integer.toString(config.duelInviteExpireSeconds())));
        Component buttons = Component.text(
                        lang.portuguese() ? "[Aceitar]" : "[Accept]",
                        NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand(
                        "/minigames duelo aceitar"))
                .append(Component.text("  "))
                .append(Component.text(
                                lang.portuguese() ? "[Recusar]"
                                        : "[Decline]",
                                NamedTextColor.RED)
                        .clickEvent(ClickEvent.runCommand(
                                "/minigames duelo recusar")));
        target.sendMessage(buttons);
        openInviteScreen(target, challenger);
    }

    private boolean eligible(Player player) {
        return !inDuel(player) && !service.inBedwarsMatch(player)
                && service.placeOf(player)
                        != MinigameService.Place.MACE;
    }

    private void openInviteScreen(Player target, Player challenger) {
        String title = MinigamesLang.plain(lang.tr("duel.invite-title"));
        String content = MinigamesLang.plain(lang.tr(
                "duel.invite-content", "player", challenger.getName()));
        if (context.isBedrockPlayer(target)
                && forms.openModalForm(target, title, content,
                        MinigamesLang.plain(lang.tr("duel.accept")),
                        MinigamesLang.plain(lang.tr("duel.decline")),
                        accepted -> service.runOnPlayerThread(target,
                                () -> answerInvite(target, accepted)),
                        () -> service.runOnPlayerThread(target,
                                () -> declineIfPending(target))))
            return;
        InviteHolder holder = new InviteHolder(target.getUniqueId());
        Inventory inventory = Bukkit.createInventory(holder, 27,
                lang.tr("duel.invite-title"));
        holder.inventory = inventory;
        inventory.setItem(11, display(Material.LIME_WOOL,
                lang.tr("duel.accept"), List.of(content)));
        inventory.setItem(13, display(Material.PLAYER_HEAD,
                challenger.getName(), List.of(content)));
        inventory.setItem(15, display(Material.RED_WOOL,
                lang.tr("duel.decline"), List.of()));
        target.openInventory(inventory);
    }

    private ItemStack display(Material material, String name,
                              List<String> lore) {
        ItemStack stack = new ItemStack(material);
        var meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (!lore.isEmpty()) meta.setLore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static final class InviteHolder implements InventoryHolder {
        private final UUID owner;
        private Inventory inventory;
        private boolean answered;

        InviteHolder(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class SelectorHolder
            implements InventoryHolder {
        private Inventory inventory;
        private final List<UUID> targets = new ArrayList<>();
        @Override public Inventory getInventory() { return inventory; }
    }

    /**
     * Answer path that keeps the challenger: peek first, then
     * consume. Closing the screen calls this with accept=false.
     */
    /** Closing the invite screen declines only a pending invite. */
    void declineIfPending(Player target) {
        if (invites.peek(target.getUniqueId(),
                System.currentTimeMillis()) != null)
            answerInvite(target, false);
    }

    void answerInvite(Player target, boolean accept) {
        long now = System.currentTimeMillis();
        var invite = invites.peek(target.getUniqueId(), now);
        if (invite == null) {
            // Maybe expired between screen open and answer.
            var result = invites.answer(target.getUniqueId(), accept,
                    now);
            target.sendMessage(lang.tr(result
                    == MatchRules.InviteAnswer.EXPIRED
                    ? "duel.invite-expired" : "duel.no-invite"));
            return;
        }
        UUID challengerId = invite.challenger();
        var result = invites.answer(target.getUniqueId(), accept, now);
        Player challenger = Bukkit.getPlayer(challengerId);
        if (result == MatchRules.InviteAnswer.EXPIRED) {
            target.sendMessage(lang.tr("duel.invite-expired"));
            return;
        }
        if (result == MatchRules.InviteAnswer.DECLINED) {
            target.sendMessage(lang.tr("duel.declined"));
            if (challenger != null)
                challenger.sendMessage(lang.tr(
                        "duel.declined-by", "player",
                        target.getName()));
            return;
        }
        if (challenger == null || !challenger.isOnline()) {
            target.sendMessage(lang.tr("duel.target-offline"));
            return;
        }
        if (!eligible(challenger) || !eligible(target)) {
            target.sendMessage(lang.tr("duel.busy-self"));
            challenger.sendMessage(lang.tr("duel.busy-target",
                    "player", target.getName()));
            return;
        }
        startDuel(challenger, target);
    }

    void joinQueue(Player player) {
        if (!eligible(player)) {
            player.sendMessage(lang.tr("duel.busy-self"));
            return;
        }
        if (queue.contains(player.getUniqueId())) {
            queue.remove(player.getUniqueId());
            player.sendMessage(lang.tr("duel.queue-left"));
            return;
        }
        queue.add(player.getUniqueId());
        player.sendMessage(lang.tr("duel.queue-joined"));
        tryPairQueue();
    }

    private void tryPairQueue() {
        queue.removeIf(id -> Bukkit.getPlayer(id) == null);
        while (queue.size() >= 2 && freeArena() != null) {
            Player a = Bukkit.getPlayer(queue.remove(0));
            Player b = Bukkit.getPlayer(queue.remove(0));
            if (a == null || b == null) continue;
            if (!eligible(a) || !eligible(b)) continue;
            startDuel(a, b);
        }
    }

    private Arena freeArena() {
        for (Arena arena : arenas) {
            boolean busy = false;
            for (Duel duel : duels)
                if (duel.arena.id().equals(arena.id())
                        && !duel.finished)
                    busy = true;
            if (!busy) return arena;
        }
        return null;
    }

    /** Player selector for the menu (Java chest / Bedrock form). */
    void openSelector(Player player) {
        List<Player> targets = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers())
            if (!online.equals(player) && eligible(online))
                targets.add(online);
        if (context.isBedrockPlayer(player)) {
            List<String> buttons = new ArrayList<>();
            buttons.add(MinigamesLang.plain(lang.tr("duel.queue")));
            for (Player target : targets) buttons.add(target.getName());
            buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
            if (forms.openSimpleForm(player,
                    MinigamesLang.plain(lang.tr("duel.title")),
                    MinigamesLang.plain(lang.tr("duel.content")),
                    buttons, index -> service.runOnPlayerThread(player,
                            () -> {
                                if (index == 0) joinQueue(player);
                                else if (index >= 1
                                        && index <= targets.size())
                                    challenge(player,
                                            targets.get(index - 1));
                            })))
                return;
        }
        SelectorHolder holder = new SelectorHolder();
        Inventory inventory = Bukkit.createInventory(holder, 54,
                lang.tr("duel.title"));
        holder.inventory = inventory;
        inventory.setItem(0, display(Material.IRON_SWORD,
                lang.tr("duel.queue"), List.of(lang.tr("duel.queue-lore"))));
        int slot = 9;
        for (Player target : targets) {
            if (slot >= 54) break;
            holder.targets.add(target.getUniqueId());
            inventory.setItem(slot++, display(Material.PLAYER_HEAD,
                    target.getName(),
                    List.of(lang.tr("duel.challenge-lore"))));
        }
        player.openInventory(inventory);
    }

    // ---- duel flow ----

    private void startDuel(Player a, Player b) {
        ensureArenas();
        Arena arena = freeArena();
        if (arena == null) {
            a.sendMessage(lang.tr("duel.arena-busy"));
            b.sendMessage(lang.tr("duel.arena-busy"));
            return;
        }
        Duel duel = new Duel(arena.id() + "-"
                + System.currentTimeMillis() + "-" + (++duelCounter),
                arena, a.getUniqueId(), b.getUniqueId());
        duel.nameA = a.getName();
        duel.nameB = b.getName();
        duel.countdown = config.duelCountdownSeconds();
        duels.add(duel);
        data.recordGame(duel.a);
        data.recordGame(duel.b);
        byPlayer.put(duel.a, duel);
        byPlayer.put(duel.b, duel);
        queue.remove(duel.a);
        queue.remove(duel.b);
        invites.dropInvolving(duel.a);
        invites.dropInvolving(duel.b);
        prepare(a, duel, arena.spawnA());
        prepare(b, duel, arena.spawnB());
    }

    private void prepare(Player player, Duel duel,
                         MinigamesConfig.Point spawn) {
        service.ensureInside(player, () -> {
            if (duel.finished || !player.isOnline()) return;
            World world = service.ensureWorldRaw(duel.arena.worldName());
            if (world == null) {
                finish(duel, null, "duel.arena-busy");
                return;
            }
            service.setPlace(player, MinigameService.Place.DUEL);
            service.changeMode(player, MODE_ID);
            service.clearMinigameInventory(player);
            service.heal(player);
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(new Location(world, spawn.x(), spawn.y(),
                    spawn.z(), spawn.yaw(), spawn.pitch()));
            applyKit(player);
            refreshVisuals(player, duel);
            player.sendMessage(lang.tr("duel.starting", "player",
                    opponentName(player, duel), "seconds",
                    Integer.toString(config.duelCountdownSeconds())));
        });
    }

    private String opponentName(Player player, Duel duel) {
        return player.getUniqueId().equals(duel.a)
                ? duel.nameB : duel.nameA;
    }

    private void applyKit(Player player) {
        PlayerInventory inventory = player.getInventory();
        if (applySavedKit(player)) return;
        inventory.setHelmet(armor(Material.IRON_HELMET));
        inventory.setChestplate(armor(Material.IRON_CHESTPLATE));
        inventory.setLeggings(armor(Material.IRON_LEGGINGS));
        inventory.setBoots(armor(Material.IRON_BOOTS));
        ItemStack sword = new ItemStack(Material.IRON_SWORD);
        sword.addEnchantment(Enchantment.SHARPNESS, 1);
        inventory.setItem(0, sword);
        inventory.setItem(1, new ItemStack(Material.GOLDEN_APPLE, 4));
        inventory.setItem(2, new ItemStack(Material.COOKED_BEEF, 8));
        inventory.setItemInOffHand(new ItemStack(Material.SHIELD));
    }

    private ItemStack armor(Material material) {
        ItemStack stack = new ItemStack(material);
        stack.addEnchantment(Enchantment.PROTECTION, 1);
        return stack;
    }

    private boolean applySavedKit(Player player) {
        File file = config.kitFile();
        if (!file.isFile()) return false;
        YamlConfiguration kits = YamlConfiguration.loadConfiguration(file);
        List<?> contents = kits.getList("kits." + MODE_ID + ".contents");
        if (contents == null || contents.isEmpty()) return false;
        PlayerInventory inventory = player.getInventory();
        ItemStack[] items = new ItemStack[inventory.getContents()
                .length];
        for (int i = 0; i < Math.min(items.length, contents.size()); i++)
            if (contents.get(i) instanceof ItemStack stack)
                items[i] = stack.clone();
        inventory.setContents(items);
        List<?> armor = kits.getList("kits." + MODE_ID + ".armor");
        if (armor != null) {
            ItemStack[] pieces = new ItemStack[4];
            for (int i = 0; i < Math.min(4, armor.size()); i++)
                if (armor.get(i) instanceof ItemStack stack)
                    pieces[i] = stack.clone();
            inventory.setArmorContents(pieces);
        }
        ItemStack offhand = kits.getItemStack(
                "kits." + MODE_ID + ".offhand");
        inventory.setItemInOffHand(
                offhand == null ? null : offhand.clone());
        return true;
    }

    void adminSaveKit(Player player) {
        File file = new File(context.dataFolder(), "kits.yml");
        YamlConfiguration kits = YamlConfiguration.loadConfiguration(file);
        String base = "kits." + MODE_ID;
        kits.set(base + ".contents", java.util.Arrays.asList(
                player.getInventory().getContents()));
        kits.set(base + ".armor", java.util.Arrays.asList(
                player.getInventory().getArmorContents()));
        kits.set(base + ".offhand",
                player.getInventory().getItemInOffHand());
        try {
            context.dataFolder().mkdirs();
            kits.save(file);
            player.sendMessage(lang.tr("admin.duel-kit-saved"));
        } catch (Exception ex) {
            player.sendMessage(lang.tr("lobby.unavailable"));
        }
    }

    private void tick() {
        for (Duel duel : List.copyOf(duels)) {
            if (duel.finished) continue;
            Player a = Bukkit.getPlayer(duel.a);
            Player b = Bukkit.getPlayer(duel.b);
            if (a == null || b == null) continue; // quit resolves
            if (!duel.running) {
                if (service.placeOf(a) != MinigameService.Place.DUEL
                        || service.placeOf(b)
                                != MinigameService.Place.DUEL) {
                    // Still arriving through the session; a player
                    // who never arrives resolves as a draw, nobody
                    // stays locked in a duel that never started.
                    if (++duel.waitTicks > 600)
                        finish(duel, null, "duel.draw");
                    continue;
                }
                if (duel.countdown > 0) {
                    a.sendMessage(lang.tr("duel.countdown",
                            "seconds", Integer.toString(
                                    duel.countdown)));
                    b.sendMessage(lang.tr("duel.countdown",
                            "seconds", Integer.toString(
                                    duel.countdown)));
                    freeze(a);
                    freeze(b);
                    duel.countdown--;
                } else {
                    duel.running = true;
                    a.sendMessage(lang.tr("duel.fight"));
                    b.sendMessage(lang.tr("duel.fight"));
                }
                continue;
            }
            duel.elapsed++;
            refreshVisuals(a, duel);
            refreshVisuals(b, duel);
            if (duel.elapsed >= config.duelTimeLimitSeconds())
                finish(duel, null, "duel.draw");
        }
    }

    private void freeze(Player player) {
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS, 25, 10, true, false));
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.JUMP_BOOST, 25, 200, true, false));
    }

    /**
     * Ends the duel exactly once. Winner null = draw. Stats and the
     * idempotent money reward are recorded here and nowhere else.
     */
    private void finish(Duel duel, UUID winnerId, String messageKey) {
        finish(duel, winnerId, messageKey, null);
    }

    private void finish(Duel duel, UUID winnerId, String messageKey,
                        UUID skipLobbyFor) {
        if (duel.finished) return;
        duel.finished = true;
        duels.remove(duel);
        byPlayer.remove(duel.a);
        byPlayer.remove(duel.b);
        ContextSessionApi sessions = context.sessions();
        for (UUID id : List.of(duel.a, duel.b)) {
            boolean won = id.equals(winnerId);
            boolean draw = winnerId == null;
            if (!draw)
                data.recordDuelResult(id, won,
                        won ? config.duelWinLevelXp() : 0);
            if (won && sessions != null
                    && config.duelWinRewardCents() > 0)
                sessions.rewardMoney(id, config.duelWinRewardCents(),
                        "duel-win", MatchRules.duelWinKey(duel.id, id));
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                if (!service.inProfile(player)) {
                    // Never arrived inside the session: no lobby
                    // teleport without a snapshot, no stale place.
                    service.clearPlace(player);
                    service.clearVisuals(player);
                    continue;
                }
                player.sendMessage(lang.tr(messageKey, "player",
                        winnerId == null ? ""
                                : winnerId.equals(duel.a)
                                        ? duel.nameA : duel.nameB,
                        "coins", Long.toString(
                                config.duelWinRewardCents() / 100)));
                service.clearMinigameInventory(player);
                if (!id.equals(skipLobbyFor))
                    service.backToLobby(player);
            }
        }
        tryPairQueue();
    }

    /** Voluntary leave / survival exit forfeits to the opponent. */
    void leaveQueue(Player player) {
        queue.remove(player.getUniqueId());
    }

    void leave(Player player, boolean toLobby) {
        queue.remove(player.getUniqueId());
        invites.dropInvolving(player.getUniqueId());
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel == null) return;
        UUID winner = duel.opponent(player.getUniqueId());
        // Heading to survival: the caller exits the host session
        // right after, so the leaver is not sent to the lobby first.
        finish(duel, winner, "duel.win-by-leave",
                toLobby ? null : player.getUniqueId());
    }

    void onQuit(Player player) {
        queue.remove(player.getUniqueId());
        for (var invite : invites.dropInvolving(player.getUniqueId())) {
            UUID otherId = invite.challenger()
                    .equals(player.getUniqueId())
                    ? invite.target() : invite.challenger();
            Player other = Bukkit.getPlayer(otherId);
            if (other != null)
                other.sendMessage(lang.tr("duel.invite-cancelled",
                        "player", player.getName()));
        }
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel != null)
            finish(duel, duel.opponent(player.getUniqueId()),
                    "duel.win-by-disconnect");
    }

    void refreshVisuals(Player player) {
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel != null) refreshVisuals(player, duel);
    }

    private void refreshVisuals(Player player, Duel duel) {
        if (context.presence() == null) return;
        boolean sideA = player.getUniqueId().equals(duel.a);
        context.presence().setPresence(player,
                PresenceContext.match(MODE_ID, "Duelo", "Duel",
                        PresenceTeam.of(sideA ? "duel-a" : "duel-b",
                                sideA ? "Vermelho" : "Azul",
                                sideA ? "Red" : "Blue",
                                sideA ? NamedTextColor.RED
                                        : NamedTextColor.BLUE)));
        int left = Math.max(0, config.duelTimeLimitSeconds()
                - duel.elapsed);
        String time = String.format("%d:%02d", left / 60, left % 60);
        context.presence().setSidebar(player, SidebarContent.of(
                lang.raw("pt-BR", "sidebar.duel-title"),
                lang.raw("en-US", "sidebar.duel-title"),
                List.of("&7Oponente: &f" + opponentName(player, duel),
                        "", "&fTempo: &e" + time, "",
                        "&e/minigames sair"),
                List.of("&7Opponent: &f" + opponentName(player, duel),
                        "", "&fTime: &e" + time, "",
                        "&e/minigames leave")));
        service.showVisualLevel(player);
    }

    // ---- listeners ----

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Duel duel = byPlayer.get(victim.getUniqueId());
        if (duel == null) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        data.recordDeath(victim.getUniqueId());
        Player killer = Bukkit.getPlayer(
                duel.opponent(victim.getUniqueId()));
        if (killer != null)
            data.recordKill(killer.getUniqueId(),
                    config.killLevelXp());
        // finish() on respawn so the death screen resolves inside
        // the context; the winner waits in the arena meanwhile.
        service.later(victim, 20, () -> {
            if (!duel.finished)
                finish(duel, duel.opponent(victim.getUniqueId()),
                        "duel.winner");
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel == null) return;
        World world = Bukkit.getWorld(duel.arena.worldName());
        if (world != null) {
            var spawn = player.getUniqueId().equals(duel.a)
                    ? duel.arena.spawnA() : duel.arena.spawnB();
            event.setRespawnLocation(new Location(world, spawn.x(),
                    spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch()));
        }
        service.later(player, 2, () -> {
            if (player.isOnline() && !duel.finished) {
                player.setGameMode(GameMode.SPECTATOR);
                service.clearMinigameInventory(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel == null) return;
        if (!duel.running || duel.finished) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            player.setHealth(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (event.getDamager() instanceof Player player)
            attacker = player;
        else if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player)
            attacker = player;
        Duel duel = byPlayer.get(victim.getUniqueId());
        if (duel == null) {
            if (attacker != null && inDuel(attacker))
                event.setCancelled(true);
            return;
        }
        if (attacker == null
                || !duel.opponent(victim.getUniqueId())
                        .equals(attacker.getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Duel duel = byPlayer.get(player.getUniqueId());
        if (duel == null || event.getTo() == null) return;
        if (!duel.running) {
            // Frozen during countdown (looking around is free).
            Location from = event.getFrom();
            Location to = event.getTo();
            if (from.getX() != to.getX() || from.getZ() != to.getZ())
                event.setTo(new Location(to.getWorld(), from.getX(),
                        to.getY(), from.getZ(), to.getYaw(),
                        to.getPitch()));
            return;
        }
        var bounds = duel.arena.bounds();
        Location to = event.getTo();
        if (bounds != null && !bounds.contains(to.getX(), to.getY(),
                to.getZ()))
            player.setHealth(0);
        else if (duel.arena.generated() && to.getY() < 40)
            player.setHealth(0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(
            org.bukkit.event.block.BlockBreakEvent event) {
        if (inDuel(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(
            org.bukkit.event.block.BlockPlaceEvent event) {
        if (inDuel(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (inDuel(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player
                && inDuel(player))
            event.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (event.getInventory().getHolder()
                instanceof InviteHolder holder) {
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player player))
                return;
            if (!holder.owner.equals(player.getUniqueId())) return;
            int slot = event.getRawSlot();
            if (slot == 11 || slot == 15) {
                holder.answered = true;
                player.closeInventory();
                answerInvite(player, slot == 11);
            }
            return;
        }
        if (event.getInventory().getHolder()
                instanceof SelectorHolder holder) {
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player player))
                return;
            int slot = event.getRawSlot();
            player.closeInventory();
            if (slot == 0) {
                joinQueue(player);
                return;
            }
            int index = slot - 9;
            if (index >= 0 && index < holder.targets.size()) {
                Player target = Bukkit.getPlayer(
                        holder.targets.get(index));
                if (target != null) challenge(player, target);
                else player.sendMessage(
                        lang.tr("duel.target-offline"));
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof InviteHolder
                || event.getInventory().getHolder()
                        instanceof SelectorHolder)
            event.setCancelled(true);
    }

    /** Closing the invite screen without answering declines. */
    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder()
                instanceof InviteHolder holder
                && !holder.answered
                && event.getPlayer() instanceof Player player
                && holder.owner.equals(player.getUniqueId()))
            declineIfPending(player);
    }
}
