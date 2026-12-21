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
 * survival profile either way. Arenas are the old wild_04/wild_05
 * in the minigames world (shared spawn + mirrored spawn, kit of
 * the chosen mode, as in the old profile); there is no generated
 * arena and no invented duel world. Without the real world/kit
 * the duel is unavailable PT/EN, never faked.
 */
final class DuelEngine implements Listener {
    static final String MODE_ID = "duel";

    private record Arena(String id, String worldName,
                         MinigamesConfig.FfaArena wild) {}

    private static final class Duel {
        final String id;
        final Arena arena;
        final UUID a;
        final UUID b;
        final String kitMode;
        String nameA = "?";
        String nameB = "?";
        int countdown;
        int elapsed;
        int waitTicks;
        boolean running;
        boolean finished;

        Duel(String id, Arena arena, UUID a, UUID b,
             String kitMode) {
            this.id = id;
            this.arena = arena;
            this.a = a;
            this.b = b;
            this.kitMode = kitMode;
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
    private final Map<UUID, String> queueKit = new HashMap<>();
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
        queueKit.clear();
    }

    /**
     * Real duel arenas only: wild_04/wild_05 (or the owner's
     * duel.arenas) in the minigames world, which must exist on
     * disk. Nothing is created or built here.
     */
    void ensureArenas() {
        List<Arena> found = new ArrayList<>();
        if (config.worldFolderExists(config.arenaWorld())
                && !config.sharedSpawns().isEmpty())
            for (String arenaId : config.duelArenaIds()) {
                var wild = config.ffaArena(arenaId);
                if (wild != null)
                    found.add(new Arena(arenaId,
                            config.arenaWorld(), wild));
            }
        arenas = List.copyOf(found);
        if (!arenas.isEmpty())
            service.ensureWorld(config.arenaWorld());
    }

    boolean available(String kitMode) {
        ensureArenas();
        return !arenas.isEmpty() && kitAvailable(kitMode);
    }

    private boolean kitAvailable(String kitMode) {
        return service.hasKit("duel") || service.hasKit(kitMode);
    }

    static String normalizeKit(String raw) {
        if (raw == null || raw.isBlank()) return "mace_pvp";
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)
                .replace("-", "_")) {
            case "mace", "macepvp", "mace_pvp" -> "mace_pvp";
            case "nodebuff", "no_debuff" -> "nodebuff";
            case "axe", "axepvp", "axe_pvp" -> "axe_pvp";
            default -> raw.trim().toLowerCase(java.util.Locale.ROOT);
        };
    }

    boolean inDuel(Player player) {
        return byPlayer.containsKey(player.getUniqueId());
    }

    int playerCount() {
        return byPlayer.size() + queue.size();
    }

    int playingCount(String kitMode) {
        int count = 0;
        for (Duel duel : duels)
            if (normalizeKit(kitMode).equals(duel.kitMode)) count += 2;
        return count;
    }

    int queueCount(String kitMode) {
        int count = 0;
        for (String kit : queueKit.values())
            if (normalizeKit(kitMode).equals(kit)) count++;
        return count;
    }

    // ---- invite / queue ----

    void challenge(Player challenger, Player target) {
        challenge(challenger, target, "mace_pvp");
    }

    void challenge(Player challenger, Player target,
                   String kitModeRaw) {
        String kitMode = normalizeKit(kitModeRaw);
        if (!available(kitMode)) {
            challenger.sendMessage(lang.tr("duel.arena-unavailable"));
            return;
        }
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
                config.duelInviteExpireSeconds() * 1000L, kitMode)) {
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
                        != MinigameService.Place.FFA;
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
        private String kitMode = "mace_pvp";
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
        startDuel(challenger, target,
                invite.kitMode() == null ? "mace_pvp"
                        : invite.kitMode());
    }

    void joinQueue(Player player) {
        joinQueue(player, "mace_pvp");
    }

    void joinQueue(Player player, String kitModeRaw) {
        String kitMode = normalizeKit(kitModeRaw);
        if (!available(kitMode)) {
            player.sendMessage(lang.tr("duel.arena-unavailable"));
            return;
        }
        if (!eligible(player)) {
            player.sendMessage(lang.tr("duel.busy-self"));
            return;
        }
        if (queue.contains(player.getUniqueId())
                && kitMode.equals(queueKit.get(
                        player.getUniqueId()))) {
            queue.remove(player.getUniqueId());
            queueKit.remove(player.getUniqueId());
            player.sendMessage(lang.tr("duel.queue-left"));
            return;
        }
        if (!queue.contains(player.getUniqueId()))
            queue.add(player.getUniqueId());
        queueKit.put(player.getUniqueId(), kitMode);
        player.sendMessage(lang.tr("duel.queue-joined"));
        tryPairQueue();
    }

    private void tryPairQueue() {
        queue.removeIf(id -> {
            boolean offline = Bukkit.getPlayer(id) == null;
            if (offline) queueKit.remove(id);
            return offline;
        });
        boolean paired = true;
        while (paired && freeArena() != null) {
            paired = false;
            for (int i = 0; i < queue.size() && !paired; i++)
                for (int j = i + 1; j < queue.size(); j++) {
                    String kit = queueKit.get(queue.get(i));
                    if (kit == null || !kit.equals(
                            queueKit.get(queue.get(j)))) continue;
                    Player a = Bukkit.getPlayer(queue.get(i));
                    Player b = Bukkit.getPlayer(queue.get(j));
                    queue.remove(j);
                    queue.remove(i);
                    if (a == null || b == null) { paired = true; break; }
                    if (!eligible(a) || !eligible(b)) {
                        paired = true;
                        break;
                    }
                    startDuel(a, b, kit);
                    paired = true;
                    break;
                }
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
        openSelector(player, "mace_pvp");
    }

    void openSelector(Player player, String kitModeRaw) {
        String kitMode = normalizeKit(kitModeRaw);
        if (!available(kitMode)) {
            player.sendMessage(lang.tr("duel.arena-unavailable"));
            return;
        }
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
                                if (index == 0)
                                    joinQueue(player, kitMode);
                                else if (index >= 1
                                        && index <= targets.size())
                                    challenge(player,
                                            targets.get(index - 1),
                                            kitMode);
                            })))
                return;
        }
        SelectorHolder holder = new SelectorHolder();
        holder.kitMode = kitMode;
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

    private void startDuel(Player a, Player b, String kitMode) {
        ensureArenas();
        Arena arena = freeArena();
        if (arena == null || !kitAvailable(kitMode)) {
            a.sendMessage(lang.tr("duel.arena-unavailable"));
            b.sendMessage(lang.tr("duel.arena-unavailable"));
            return;
        }
        Duel duel = new Duel(arena.id() + "-"
                + System.currentTimeMillis() + "-" + (++duelCounter),
                arena, a.getUniqueId(), b.getUniqueId(), kitMode);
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
        queueKit.remove(duel.a);
        queueKit.remove(duel.b);
        invites.dropInvolving(duel.a);
        invites.dropInvolving(duel.b);
        prepare(a, duel, true);
        prepare(b, duel, false);
    }

    private void prepare(Player player, Duel duel, boolean sideA) {
        service.ensureInside(player, () -> {
            if (duel.finished || !player.isOnline()) return;
            World world = service.ensureWorld(duel.arena.worldName());
            if (world == null || config.sharedSpawns().isEmpty()) {
                finish(duel, null, "duel.arena-unavailable");
                return;
            }
            // Old duel: shared spawn for A, mirrored spawn for B.
            Location base = service.sharedSpawn(world,
                    duel.arena.wild(), config.sharedSpawns().get(0));
            Location spawn = sideA ? base
                    : service.mirroredSpawn(world, duel.arena.wild(),
                            base);
            service.setPlace(player, MinigameService.Place.DUEL);
            service.changeMode(player, MODE_ID);
            service.clearMinigameInventory(player);
            service.heal(player);
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(spawn);
            applyKit(player, duel.kitMode);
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

    /**
     * Kit of the chosen mode (old kits.yml), as the old duel did.
     * An owner-saved kits.duel from the Marcos still wins when it
     * exists; no invented fallback kit is given.
     */
    private void applyKit(Player player, String kitMode) {
        if (service.hasKit("duel")
                && service.applySavedKit(player, "duel"))
            return;
        service.applySavedKit(player, kitMode);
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
        queueKit.remove(player.getUniqueId());
    }

    void leave(Player player, boolean toLobby) {
        queue.remove(player.getUniqueId());
        queueKit.remove(player.getUniqueId());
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
        queueKit.remove(player.getUniqueId());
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
        World world = Worlds.resolve(duel.arena.worldName());
        if (world != null && !config.sharedSpawns().isEmpty()) {
            Location base = service.sharedSpawn(world,
                    duel.arena.wild(), config.sharedSpawns().get(0));
            event.setRespawnLocation(
                    player.getUniqueId().equals(duel.a) ? base
                            : service.mirroredSpawn(world,
                                    duel.arena.wild(), base));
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
        var bounds = duel.arena.wild().bounds();
        Location to = event.getTo();
        if (bounds != null && !bounds.contains(to.getX(), to.getY(),
                to.getZ()))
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
                joinQueue(player, holder.kitMode);
                return;
            }
            int index = slot - 9;
            if (index >= 0 && index < holder.targets.size()) {
                Player target = Bukkit.getPlayer(
                        holder.targets.get(index));
                if (target != null)
                    challenge(player, target, holder.kitMode);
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
