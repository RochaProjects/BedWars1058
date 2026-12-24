package rocha.minigames;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.Egg;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Silverfish;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.attribute.Attribute;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.presence.PresenceContext;
import rocha.aura.api.presence.PresenceTeam;
import rocha.aura.api.presence.SidebarContent;
import rocha.aura.api.session.ContextSessionApi;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * BedWars classic inside the Lite extension shell, reusing the
 * master engine's arena format, shop prices and match shape
 * (queue/waiting, teams, generators, shop/upgrades, bed, respawn,
 * elimination to spectator, rejoin window, arena reset) without
 * porting its ownership: survival inventory/XP/tab/nametag/board
 * stay with the Lite through sessions()/presence(), stats/level
 * stay in the extension folder, rewards are idempotent server
 * money. Arenas are the real profile ones (snow_islands/solo/
 * trios, speedway) or owner arenas; there is no generated arena,
 * and without a real arena the mode is unavailable, never faked.
 *
 * <p>Anti-duplication: death drops only match currency (to the
 * killer when there is one), permanent kit cannot be dropped or
 * stored, team/ender chests are virtual per-match inventories that
 * die with the match, spectators cannot interact/pick up/drop,
 * placed/broken blocks are journaled and restored on reset, and
 * leaving/disconnecting clears the match inventory before the host
 * restores the survival snapshot.
 */
final class BedwarsEngine implements Listener, BedwarsShop.Host {
    enum State { WAITING, COUNTDOWN, RUNNING, ENDING }

    static final String MODE_ID = "bedwars";

    private static final class Team {
        final ArenaDef.TeamDef def;
        final Set<UUID> members = new HashSet<>();
        final Map<BedwarsShop.Upgrade, Integer> upgrades =
                new EnumMap<>(BedwarsShop.Upgrade.class);
        boolean bedAlive = true;
        final List<BedwarsShop.Trap> trapQueue = new ArrayList<>();

        Team(ArenaDef.TeamDef def) { this.def = def; }
    }

    private static final class Member {
        final UUID id;
        String name;
        int team;
        boolean alive = true;
        boolean spectator;
        boolean disconnected;
        long disconnectDeadline;
        int respawnSeconds;
        int armorTier;
        int swordTier;
        boolean shears;
        boolean tracker;
        int pickTier;
        int axeTier;
        UUID lastAttacker;
        long lastAttackAt;
        int matchKills;
        long magicMilkUntil;

        Member(UUID id, String name, int team) {
            this.id = id;
            this.name = name;
            this.team = team;
        }
    }

    private static final class Match {
        final String id;
        final ArenaDef def;
        World world;
        State state = State.WAITING;
        int countdown;
        int elapsed;
        int startedWith;
        int endCountdown;
        boolean bedBreakDone;
        boolean suddenDeathDone;
        int winnerTeam = -2;
        final List<Entity> dragons = new ArrayList<>();
        final List<Entity> defenders = new ArrayList<>();
        final List<Object> bridgeTasks = new ArrayList<>();
        final List<Team> teams = new ArrayList<>();
        final Map<UUID, Member> members = new LinkedHashMap<>();
        final Set<String> placed = new HashSet<>();
        final Map<String, BlockData> brokenOriginal = new HashMap<>();
        final List<Entity> npcs = new ArrayList<>();
        final List<GenHolo> genHolos = new ArrayList<>();
        final Map<Integer, Inventory> teamChests = new HashMap<>();
        final Map<UUID, Inventory> enderChests = new HashMap<>();
        int ironTick;
        int goldTick;
        int diamondTick;
        int emeraldTick;

        Match(String id, ArenaDef def) {
            this.id = id;
            this.def = def;
            for (ArenaDef.TeamDef team : def.teams())
                teams.add(new Team(team));
        }
    }

    /**
     * Diamond/emerald generator hologram, restored from the master
     * OreGenerator.HoloGram: tier line, ore name and spawn timer as
     * invisible marker armor stands above the generator, plus the
     * rotating ore-block holder below them. Iron/gold team
     * generators never had one in the master. Text updates in
     * place and only when the shown value changes.
     */
    private static final class GenHolo {
        final Material ore;
        ArmorStand tier;
        ArmorStand name;
        ArmorStand timer;
        ArmorStand holder;
        int lastTier = -1;
        int lastSeconds = -1;
        double yaw;

        GenHolo(Material ore) { this.ore = ore; }

        void remove() {
            for (ArmorStand stand
                    : new ArmorStand[] {tier, name, timer, holder})
                if (stand != null && stand.isValid()) stand.remove();
        }
    }

    private record Pos(int x, int y, int z) {
        static Pos of(Block block) {
            return new Pos(block.getX(), block.getY(), block.getZ());
        }

        String key() { return x + "," + y + "," + z; }
    }

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final MinigamesConfig config;
    private final PlayerDataStore data;
    private final MinigameService service;
    private final BedwarsHud hud;
    private final BedwarsShop shop;
    private final Map<String, Match> matches = new LinkedHashMap<>();
    private final Map<UUID, Match> byPlayer = new HashMap<>();
    private final List<UUID> queue = new ArrayList<>();
    private final Map<UUID, String> queueGroup = new HashMap<>();
    private Object tickTask;
    private int matchCounter;
    /** Group entry draw (Solo maps etc.); see ArenaPicker. */
    private final java.util.random.RandomGenerator random =
            new java.util.Random();

    BedwarsEngine(ExtensionContext context, MinigamesLang lang,
                  MinigamesConfig config, PlayerDataStore data,
                  MinigameService service, BedrockForms forms,
                  BedwarsHud hud) {
        this.context = context;
        this.lang = lang;
        this.config = config;
        this.data = data;
        this.service = service;
        this.hud = hud;
        this.shop = new BedwarsShop(context, lang, forms, this, config);
    }

    BedwarsShop shop() { return shop; }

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
        for (Match match : matches.values()) {
            for (Player player : audience(match)) hud.hide(player);
            removeNpcs(match);
            resetArena(match);
        }
        matches.clear();
        byPlayer.clear();
        queue.clear();
        queueGroup.clear();
    }

    /** Loads detected real arena worlds (never creates one). */
    void ensureArenas() {
        for (ArenaDef def : config.arenas()) {
            Match match = matches.computeIfAbsent(def.id(),
                    id -> new Match(newMatchId(def), def));
            if (match.world == null)
                match.world = service.ensureWorld(def.worldName());
            // Arena gamerules from its yml (reference Arena.init)
            // before anyone plays in the world; deduped inside.
            if (match.world != null)
                service.applyWorldRules(match.world);
        }
        matches.keySet().retainAll(config.arenas().stream()
                .map(ArenaDef::id).toList());
    }

    /** Group key: Solo / Doubles (Duplas) / Trios, old groups. */
    static String groupKey(String raw) {
        if (raw == null) return "";
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "solo" -> "solo";
            case "doubles", "duplas", "dupla", "double" -> "doubles";
            case "trios", "trio" -> "trios";
            default -> raw.trim().toLowerCase(java.util.Locale.ROOT);
        };
    }

    int groupPlayerCount(String group) {
        int count = 0;
        for (Match match : matches.values())
            if (groupKey(match.def.group()).equals(groupKey(group)))
                count += match.members.size();
        return count;
    }

    int groupMapCount(String group) {
        int count = 0;
        for (ArenaDef def : config.arenas())
            if (groupKey(def.group()).equals(groupKey(group)))
                count++;
        return count;
    }

    private String newMatchId(ArenaDef def) {
        return def.id() + "-" + System.currentTimeMillis() + "-"
                + (++matchCounter);
    }

    int groupQueueCount(String group) {
        int count = 0;
        for (String queued : queueGroup.values())
            if (groupKey(queued).equals(groupKey(group))) count++;
        return count;
    }

    int arenaQueueCount(String arenaId) {
        // Queue entries carry a group, not a map; a map's queue is
        // its group's queue (the draw picks the map on entry).
        Match match = matches.get(arenaId);
        return match == null ? 0
                : groupQueueCount(match.def.group());
    }

    String arenaStatus(String arenaId) {
        Match match = matches.get(arenaId);
        if (match == null) return "unavailable";
        return switch (match.state) {
            case WAITING, COUNTDOWN -> joinable(match)
                    ? "waiting" : "full";
            case RUNNING -> "playing";
            case ENDING -> "ending";
        };
    }

    int arenaPlayerCount(String arenaId) {
        Match match = matches.get(arenaId);
        return match == null ? 0 : match.members.size();
    }

    int playerCount() {
        int count = queue.size();
        for (Match match : matches.values())
            count += match.members.size();
        return count;
    }

    boolean inMatch(Player player) {
        return byPlayer.containsKey(player.getUniqueId());
    }

    boolean inQueue(Player player) {
        return queue.contains(player.getUniqueId());
    }

    void leaveQueue(Player player) {
        queueGroup.remove(player.getUniqueId());
        if (queue.remove(player.getUniqueId()))
            player.sendMessage(lang.tr("bedwars.queue-left"));
    }

    // ---- join / leave / rejoin ----

    void join(Player player, String arenaId) {
        if (inMatch(player)) {
            player.sendMessage(lang.tr("bedwars.already"));
            return;
        }
        ensureArenas();
        if (matches.isEmpty()) {
            player.sendMessage(lang.tr("bedwars.arena-unavailable"));
            return;
        }
        String group = null;
        Match target = null;
        if (arenaId != null && !arenaId.isBlank()) {
            for (Match match : matches.values())
                if (match.def.id().equalsIgnoreCase(arenaId)
                        || match.def.displayName()
                                .equalsIgnoreCase(arenaId))
                    target = match;
            if (target == null
                    && groupMapCount(arenaId) > 0) {
                // Group entry (Solo/Duplas/Trios): uniform draw
                // over the group's maps with a free slot, never
                // the first map in config order. A full/busy map
                // drops out of the draw and the other takes over.
                group = groupKey(arenaId);
                target = drawArena(group);
            }
            if (target == null && group == null) {
                player.sendMessage(lang.tr("bedwars.arena-unknown",
                        "arena", arenaId));
                return;
            }
            if (target != null && !joinable(target)) {
                player.sendMessage(lang.tr("bedwars.arena-busy",
                        "arena", displayName(target.def)));
                return;
            }
        } else {
            target = drawArena(null);
        }
        if (target == null) {
            if (!queue.contains(player.getUniqueId()))
                queue.add(player.getUniqueId());
            if (group != null)
                queueGroup.put(player.getUniqueId(), group);
            else queueGroup.remove(player.getUniqueId());
            String position = Integer.toString(
                    queue.indexOf(player.getUniqueId()) + 1);
            // No map of the group with a free slot right now: say
            // so honestly (and stay queued for the next freed map,
            // which re-enters through this same draw).
            if (group != null)
                player.sendMessage(lang.tr("bedwars.group-queued",
                        "group", groupLabel(group),
                        "position", position));
            else
                player.sendMessage(lang.tr("bedwars.queued",
                        "position", position));
            return;
        }
        queue.remove(player.getUniqueId());
        queueGroup.remove(player.getUniqueId());
        joinMatch(player, target);
    }

    /** Uniform draw over the joinable arenas of {@code group}
     *  (null = any group); null when none can take a player. */
    private Match drawArena(String group) {
        List<ArenaPicker.Candidate> candidates = new ArrayList<>();
        for (Match match : matches.values())
            candidates.add(new ArenaPicker.Candidate(match.def.id(),
                    match.def.group(), joinable(match)));
        return ArenaPicker.pick(candidates, group, random)
                .map(picked -> matches.get(picked.arenaId()))
                .orElse(null);
    }

    private String groupLabel(String group) {
        return MinigamesLang.plain(lang.tr(switch (group) {
            case "solo" -> "menu.solo";
            case "doubles" -> "menu.duplas";
            case "trios" -> "menu.trios";
            default -> group;
        }));
    }

    private boolean joinable(Match match) {
        return match.world != null
                && (match.state == State.WAITING
                        || match.state == State.COUNTDOWN)
                && match.members.size() < match.def.capacity();
    }

    private void joinMatch(Player player, Match match) {
        queueGroup.remove(player.getUniqueId());
        List<Integer> sizes = new ArrayList<>();
        for (Team team : match.teams) sizes.add(team.members.size());
        int teamIndex = MatchRules.pickTeam(sizes,
                match.def.maxInTeam());
        if (teamIndex < 0) {
            player.sendMessage(lang.tr("bedwars.arena-busy",
                    "arena", displayName(match.def)));
            return;
        }
        Member member = new Member(player.getUniqueId(),
                player.getName(), teamIndex);
        match.members.put(member.id, member);
        match.teams.get(teamIndex).members.add(member.id);
        byPlayer.put(member.id, match);
        service.setPlace(player, MinigameService.Place.BEDWARS);
        service.changeMode(player, MODE_ID);
        service.clearMinigameInventory(player);
        player.setGameMode(GameMode.ADVENTURE);
        service.heal(player);
        player.teleport(location(match.world,
                match.def.waitingPoint()));
        giveWaitingItems(player);
        // Everyone's waiting HUD/sidebar picks up the new member.
        refreshAllVisuals(match);
        announce(match, "bedwars.joined", "player", player.getName(),
                "count", Integer.toString(match.members.size()),
                "max", Integer.toString(match.def.capacity()));
        player.sendMessage(lang.tr("bedwars.your-team", "team",
                teamName(match.teams.get(teamIndex))));
        maybeCountdown(match);
    }

    private void giveWaitingItems(Player player) {
        var inventory = player.getInventory();
        // Old pre-game-items: stats head 0, vote map 4, leave bed 8.
        // The map opens the team selector (combat vote is not
        // ported; registered in the parity doc).
        inventory.setItem(0, service.lobbyItem(Material.PLAYER_HEAD,
                "bedwars-stats", "lobby.item-stats",
                "lobby.item-stats-lore"));
        inventory.setItem(4, service.lobbyItem(Material.MAP,
                "bedwars-team", "bedwars.item-team",
                "bedwars.item-team-lore"));
        inventory.setItem(8, service.lobbyItem(Material.RED_BED,
                "bedwars-leave", "bedwars.item-leave",
                "bedwars.item-leave-lore"));
        inventory.setHeldItemSlot(4);
    }

    /** Voluntary leave: eliminate if running, then back to lobby. */
    void leave(Player player, boolean toLobby) {
        leaveQueue(player);
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (match.state == State.RUNNING && member != null
                && member.alive && !member.spectator) {
            member.alive = false;
            announce(match, "bedwars.left-match", "player",
                    player.getName());
        }
        detach(player, match);
        if (toLobby) service.backToLobby(player);
        afterMemberGone(match);
    }

    /** Leaving to survival: same elimination, host restores profile. */
    void detachForSurvival(Player player) {
        queue.remove(player.getUniqueId());
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (match.state == State.RUNNING && member != null
                && member.alive && !member.spectator)
            member.alive = false;
        detach(player, match);
        afterMemberGone(match);
    }

    private void detach(Player player, Match match) {
        Member member = match.members.remove(player.getUniqueId());
        if (member != null)
            match.teams.get(member.team).members
                    .remove(player.getUniqueId());
        byPlayer.remove(player.getUniqueId());
        hud.hide(player);
        service.clearMinigameInventory(player);
    }

    void onQuit(Player player) {
        queue.remove(player.getUniqueId());
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        // Offline now; rejoin re-shows via refreshVisuals.
        hud.hide(player);
        Member member = match.members.get(player.getUniqueId());
        if (match.state != State.RUNNING || member == null
                || member.spectator) {
            // Waiting/spectator disconnect simply leaves the match.
            match.members.remove(player.getUniqueId());
            if (member != null)
                match.teams.get(member.team).members
                        .remove(player.getUniqueId());
            byPlayer.remove(player.getUniqueId());
            afterMemberGone(match);
            return;
        }
        // Running: hold the slot for the rejoin window. The host
        // journal returns the survival profile on reconnect; the
        // match slot here is extension state only.
        member.disconnected = true;
        member.disconnectDeadline = System.currentTimeMillis()
                + config.rejoinWindowSeconds() * 1000L;
        data.markDisconnectedInMatch(player.getUniqueId(), MODE_ID,
                match.def.id(), member.disconnectDeadline);
        announce(match, "bedwars.disconnected", "player",
                player.getName());
    }

    boolean rejoin(Player player, String arenaId) {
        Match match = arenaId == null ? null : matches.get(arenaId);
        if (match == null) return false;
        Member member = match.members.get(player.getUniqueId());
        if (member == null || !member.disconnected
                || match.state != State.RUNNING)
            return false;
        member.disconnected = false;
        member.name = player.getName();
        data.clearRejoin(player.getUniqueId());
        service.setPlace(player, MinigameService.Place.BEDWARS);
        service.changeMode(player, MODE_ID);
        service.clearMinigameInventory(player);
        service.heal(player);
        if (member.alive && !member.spectator) {
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(location(match.world,
                    match.teams.get(member.team).def.spawn()));
            applyKit(player, match, member);
        } else {
            makeSpectator(player, match, member, false);
        }
        refreshVisuals(player);
        announce(match, "bedwars.rejoined", "player",
                player.getName());
        return true;
    }

    private void afterMemberGone(Match match) {
        if (match.state == State.COUNTDOWN
                && match.members.size() < match.def.minPlayers()) {
            match.state = State.WAITING;
            announce(match, "bedwars.countdown-cancelled");
        }
        if (match.state == State.RUNNING) checkWinner(match);
        refreshAllVisuals(match);
    }

    // ---- match flow ----

    private void maybeCountdown(Match match) {
        if (match.state != State.WAITING) return;
        if (match.members.size() >= match.def.minPlayers()) {
            match.state = State.COUNTDOWN;
            // Old countdowns: regular 40, half arena 25, full 5.
            match.countdown = match.members.size()
                    >= match.def.capacity() ? 5
                    : match.members.size() * 2
                            >= match.def.capacity() ? 25
                    : config.bedwarsCountdownSeconds();
            announce(match, "bedwars.countdown-start", "seconds",
                    Integer.toString(match.countdown));
        }
    }

    /** Admin force-start (testing with fewer than minPlayers). */
    void forceStart(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null
                || (match.state != State.WAITING
                        && match.state != State.COUNTDOWN)) {
            player.sendMessage(lang.tr("bedwars.force-unavailable"));
            return;
        }
        startMatch(match);
    }

    private void startMatch(Match match) {
        ensureArenas();
        if (match.world == null) return;
        // Fresh match id: reward keys are per match, never reused.
        Match fresh = new Match(match.id, match.def);
        fresh.world = match.world;
        fresh.members.putAll(match.members);
        for (int i = 0; i < fresh.teams.size(); i++)
            fresh.teams.get(i).members
                    .addAll(match.teams.get(i).members);
        matches.put(match.def.id(), fresh);
        for (UUID id : fresh.members.keySet())
            byPlayer.put(id, fresh);
        match = fresh;
        match.state = State.RUNNING;
        match.elapsed = 0;
        match.startedWith = match.members.size();
        ensureBeds(match);
        spawnNpcs(match);
        spawnGeneratorHolograms(match);
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            data.recordGame(member.id);
            if (player == null) continue;
            service.clearMinigameInventory(player);
            service.heal(player);
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(location(match.world,
                    match.teams.get(member.team).def.spawn()));
            applyKit(player, match, member);
            refreshVisuals(player);
        }
        String arenaName = displayName(match.def);
        announce(match, "bedwars.started", "arena", arenaName);
        // One toast at the start; the countdown itself stays in
        // chat/sidebar so it never spams the toast queue.
        hud.toastAll(audience(match), "bed", 60,
                BedwarsHud.PRIORITY_NORMAL, (player, pt) ->
                        new String[] {arenaName,
                                hud.text(pt, "bedwars.started",
                                        "arena", arenaName),
                                ""});
    }

    private void checkWinner(Match match) {
        if (match.state != State.RUNNING) return;
        // A solo force-started test match runs until leave/timeout.
        if (match.startedWith <= 1) return;
        List<MatchRules.TeamState> states = new ArrayList<>();
        for (Team team : match.teams)
            states.add(new MatchRules.TeamState(team.bedAlive,
                    aliveCount(match, team)));
        int winner = MatchRules.winner(states);
        if (winner != -2) endMatch(match, winner);
    }

    private int aliveCount(Match match, Team team) {
        int count = 0;
        for (UUID id : team.members) {
            Member member = match.members.get(id);
            if (member != null && member.alive && !member.spectator)
                count++;
        }
        return count;
    }

    private void endMatch(Match match, int winnerTeam) {
        match.winnerTeam = winnerTeam;
        match.state = State.ENDING;
        match.endCountdown = 8;
        ContextSessionApi sessions = context.sessions();
        if (winnerTeam >= 0) {
            Team team = match.teams.get(winnerTeam);
            announce(match, "bedwars.winner", "team", teamName(team));
            hud.toastAll(audience(match), "victory", 100,
                    BedwarsHud.PRIORITY_CRITICAL, (player, pt) ->
                            new String[] {hud.text(pt,
                                    "bedwars.winner", "team",
                                    hud.teamName(team.def.colorName(),
                                            pt)),
                                    team.members.contains(
                                            player.getUniqueId())
                                            ? hud.text(pt,
                                                    "bedwars.victory",
                                                    "coins",
                                                    Long.toString(config
                                                            .bedwarsWinRewardCents()
                                                            / 100))
                                            : "",
                                    ""});
            for (UUID id : team.members) {
                data.recordBedwarsWin(id, config.bedwarsWinLevelXp());
                if (sessions != null
                        && config.bedwarsWinRewardCents() > 0)
                    sessions.rewardMoney(id,
                            config.bedwarsWinRewardCents(),
                            "bedwars-win",
                            MatchRules.bedwarsWinKey(match.id, id));
                Player player = Bukkit.getPlayer(id);
                if (player != null)
                    player.sendMessage(lang.tr("bedwars.victory",
                            "coins", Long.toString(
                                    config.bedwarsWinRewardCents()
                                            / 100)));
            }
        } else {
            announce(match, "bedwars.draw");
            hud.toastAll(audience(match), "victory", 80,
                    BedwarsHud.PRIORITY_CRITICAL, (player, pt) ->
                            new String[] {hud.text(pt,
                                    "bedwars.draw"), "", ""});
        }
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            if (player != null) refreshVisuals(player);
        }
    }

    private void finishMatch(Match match) {
        List<Player> online = new ArrayList<>();
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            if (player != null) online.add(player);
            byPlayer.remove(member.id);
        }
        match.members.clear();
        for (Team team : match.teams) team.members.clear();
        resetArena(match);
        Match fresh = new Match(newMatchId(match.def), match.def);
        fresh.world = match.world;
        matches.put(match.def.id(), fresh);
        for (Player player : online) {
            hud.hide(player);
            service.backToLobby(player);
        }
        // Queued players enter the freed arena (same group first)
        // without a manual step.
        List<UUID> waiting = new ArrayList<>(queue);
        for (UUID id : waiting) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                queue.remove(id);
                queueGroup.remove(id);
                continue;
            }
            String wanted = queueGroup.get(id);
            if (service.placeOf(player)
                    == MinigameService.Place.LOBBY
                    && (wanted == null || wanted.equals(
                            groupKey(match.def.group()))))
                join(player, wanted);
        }
    }

    // ---- tick ----

    private void tick() {
        for (Match match : List.copyOf(matches.values())) {
            try {
                tickMatch(match);
            } catch (Throwable failure) {
                context.logger().warning("BedWars tick: " + failure);
            }
        }
    }

    private void tickMatch(Match match) {
        switch (match.state) {
            case WAITING -> maybeCountdown(match);
            case COUNTDOWN -> {
                if (match.members.size() < match.def.minPlayers()) {
                    match.state = State.WAITING;
                    announce(match, "bedwars.countdown-cancelled");
                    break;
                }
                match.countdown--;
                if (match.countdown <= 5 && match.countdown > 0)
                    announce(match, "bedwars.countdown", "seconds",
                            Integer.toString(match.countdown));
                if (match.countdown <= 0) startMatch(match);
                else refreshAllVisuals(match);
            }
            case RUNNING -> tickRunning(match);
            case ENDING -> {
                if (--match.endCountdown <= 0) finishMatch(match);
            }
        }
    }

    private void tickRunning(Match match) {
        match.elapsed++;
        // Disconnected slots expire into elimination.
        long now = System.currentTimeMillis();
        for (Member member : List.copyOf(match.members.values())) {
            if (member.disconnected
                    && now > member.disconnectDeadline) {
                member.disconnected = false;
                member.alive = false;
                member.spectator = true;
                match.members.remove(member.id);
                match.teams.get(member.team).members.remove(member.id);
                byPlayer.remove(member.id);
                data.clearRejoin(member.id);
                announce(match, "bedwars.rejoin-expired", "player",
                        member.name);
            }
        }
        // Respawn timers.
        for (Member member : match.members.values()) {
            if (member.respawnSeconds > 0 && !member.disconnected) {
                member.respawnSeconds--;
                Player player = Bukkit.getPlayer(member.id);
                if (player != null && member.respawnSeconds > 0)
                    player.sendMessage(lang.tr("bedwars.respawn-in",
                            "seconds", Integer.toString(
                                    member.respawnSeconds)));
                if (member.respawnSeconds == 0 && player != null
                        && member.alive) {
                    player.setGameMode(GameMode.SURVIVAL);
                    player.teleport(location(match.world,
                            match.teams.get(member.team).def.spawn()));
                    service.heal(player);
                    applyKit(player, match, member);
                    refreshVisuals(player);
                }
            }
        }
        tickGenerators(match);
        tickTeamEffects(match);
        // Phases: beds break, then the match limit decides.
        int bedBreakAt = config.bedwarsBedBreakMinutes() * 60;
        if (!match.bedBreakDone && bedBreakAt > 0
                && match.elapsed >= bedBreakAt) {
            match.bedBreakDone = true;
            for (Team team : match.teams)
                if (team.bedAlive) {
                    team.bedAlive = false;
                    removeBedBlocks(match, team);
                }
            announce(match, "bedwars.beds-broken");
            hud.toastAll(audience(match), "bed", 80,
                    BedwarsHud.PRIORITY_IMPORTANT, (player, pt) ->
                            new String[] {hud.text(pt,
                                    "bedwars.beds-broken"), "", ""});
        }
        // Sudden death two minutes before the limit: one dragon
        // per living team, plus the extra dragon of teams that
        // bought the dragon upgrade (upgrades2.yml dragon: 1).
        int suddenDeathAt = Math.max(60,
                config.bedwarsMatchLimitMinutes() * 60 - 120);
        if (!match.suddenDeathDone
                && match.elapsed >= suddenDeathAt
                && match.elapsed
                        < config.bedwarsMatchLimitMinutes() * 60) {
            match.suddenDeathDone = true;
            spawnDragons(match);
        }
        if (match.elapsed >= config.bedwarsMatchLimitMinutes() * 60) {
            List<MatchRules.TeamState> states = new ArrayList<>();
            for (Team team : match.teams)
                states.add(new MatchRules.TeamState(team.bedAlive,
                        aliveCount(match, team)));
            endMatch(match, MatchRules.timeoutWinner(states));
            return;
        }
        checkWinner(match);
        if (match.state == State.RUNNING) refreshAllVisuals(match);
    }

    /**
     * Old generators.yml + forge tiers: iron 2s x2 cap32, gold 6s
     * x2 cap7; diamond 30/20/15s from 0/360/1080, emerald 70/50/30s
     * from 0/720/1440; forge edits base generators (and adds
     * emerald at the base from tier 3), exactly as upgrades2.yml.
     */
    private void tickGenerators(Match match) {
        // {ironDelay, ironAmount, ironCap, goldDelay, goldAmount,
        //  goldCap, emeraldDelay, emeraldAmount, emeraldCap}
        int[][] forgeTable = {
                {2, 2, 32, 6, 2, 7, 0, 0, 0},
                {2, 2, 41, 3, 1, 14, 0, 0, 0},
                {1, 2, 48, 3, 2, 21, 0, 0, 0},
                {1, 2, 64, 3, 2, 29, 10, 1, 10},
                {1, 4, 120, 2, 4, 80, 10, 2, 20}};
        for (Team team : match.teams) {
            if (team.members.isEmpty()) continue;
            int forge = Math.min(4, upgradeLevel(team,
                    BedwarsShop.Upgrade.FORGE));
            int[] row = forgeTable[forge];
            if (match.elapsed % row[0] == 0)
                for (var point : team.def.iron())
                    spawnResource(match, point, Material.IRON_INGOT,
                            row[1], row[2]);
            if (match.elapsed % row[3] == 0)
                for (var point : team.def.gold())
                    spawnResource(match, point, Material.GOLD_INGOT,
                            row[4], row[5]);
            if (row[6] > 0 && match.elapsed % row[6] == 0)
                for (var point : team.def.iron())
                    spawnResource(match, point, Material.EMERALD,
                            row[7], row[8]);
        }
        int diamondDelay = match.elapsed >= 1080 ? 15
                : match.elapsed >= 360 ? 20 : config.diamondSeconds();
        int diamondCap = match.elapsed >= 1080 ? 8
                : match.elapsed >= 360 ? 6 : 4;
        if (match.elapsed % diamondDelay == 0)
            for (var point : match.def.diamond())
                spawnResource(match, point, Material.DIAMOND, 1,
                        diamondCap);
        int emeraldDelay = match.elapsed >= 1440 ? 30
                : match.elapsed >= 720 ? 50 : config.emeraldSeconds();
        int emeraldCap = match.elapsed >= 1440 ? 8
                : match.elapsed >= 720 ? 6 : 4;
        if (match.elapsed % emeraldDelay == 0)
            for (var point : match.def.emerald())
                spawnResource(match, point, Material.EMERALD, 1,
                        emeraldCap);
        updateGeneratorHolograms(match, diamondDelay, emeraldDelay);
        // Old next-event announcements at tier starts.
        if (match.elapsed == 360 || match.elapsed == 1080) {
            String tier = match.elapsed == 360 ? "II" : "III";
            announce(match, "bedwars.event-diamond", "tier", tier);
            hud.toastAll(audience(match), "diamond", 60,
                    BedwarsHud.PRIORITY_IMPORTANT, (player, pt) ->
                            new String[] {hud.text(pt,
                                    "bedwars.event-diamond",
                                    "tier", tier), "", ""});
        }
        if (match.elapsed == 720 || match.elapsed == 1440) {
            String tier = match.elapsed == 720 ? "II" : "III";
            announce(match, "bedwars.event-emerald", "tier", tier);
            hud.toastAll(audience(match), "emerald", 60,
                    BedwarsHud.PRIORITY_IMPORTANT, (player, pt) ->
                            new String[] {hud.text(pt,
                                    "bedwars.event-emerald",
                                    "tier", tier), "", ""});
        }
    }

    private void spawnResource(Match match,
                               MinigamesConfig.Point point,
                               Material material, int amount, int cap) {
        if (match.world == null || point == null) return;
        Location at = location(match.world, point).add(0, 0.6, 0);
        long nearby = match.world.getNearbyEntities(at, 2.5, 2.5, 2.5)
                .stream()
                .filter(entity -> entity instanceof Item item
                        && item.getItemStack().getType() == material)
                .mapToLong(entity -> ((Item) entity).getItemStack()
                        .getAmount())
                .sum();
        if (nearby >= cap) return;
        Item item = match.world.dropItem(at,
                new ItemStack(material, amount));
        item.setVelocity(new org.bukkit.util.Vector(0, 0.05, 0));
        item.setPickupDelay(0);
    }

    private void tickTeamEffects(Match match) {
        for (Team team : match.teams) {
            boolean healPool = upgradeLevel(team,
                    BedwarsShop.Upgrade.HEAL_POOL) > 0;
            int haste = upgradeLevel(team, BedwarsShop.Upgrade.HASTE);
            Location base = location(match.world, team.def.spawn());
            for (UUID id : team.members) {
                Player player = Bukkit.getPlayer(id);
                Member member = match.members.get(id);
                if (player == null || member == null || !member.alive
                        || member.spectator) continue;
                if (haste > 0)
                    player.addPotionEffect(new PotionEffect(
                            PotionEffectType.HASTE, 40, haste - 1,
                            true, false));
                if (healPool && player.getWorld() == match.world
                        && player.getLocation().distanceSquared(base)
                                <= 64)
                    player.addPotionEffect(new PotionEffect(
                            PotionEffectType.REGENERATION, 40, 0,
                            true, false));
                updateCompass(player, match, member);
            }
            if (!team.trapQueue.isEmpty()) {
                for (Member member : match.members.values()) {
                    if (member.team == match.teams.indexOf(team)
                            || !member.alive || member.spectator
                            || member.disconnected) continue;
                    if (System.currentTimeMillis()
                            < member.magicMilkUntil) continue;
                    Player enemy = Bukkit.getPlayer(member.id);
                    if (enemy == null
                            || enemy.getWorld() != match.world)
                        continue;
                    if (enemy.getLocation().distanceSquared(base)
                            <= 144) {
                        triggerTrap(match, team, enemy, member);
                        break;
                    }
                }
            }
        }
    }

    /** First queued trap only, exactly the original queue rule. */
    private void triggerTrap(Match match, Team team, Player enemy,
                             Member enemyMember) {
        BedwarsShop.Trap trap = team.trapQueue.remove(0);
        Location base = location(match.world, team.def.spawn());
        switch (trap) {
            case BLINDNESS -> {
                enemy.addPotionEffect(new PotionEffect(
                        PotionEffectType.BLINDNESS, 100, 0));
                enemy.addPotionEffect(new PotionEffect(
                        PotionEffectType.SLOWNESS, 100, 1));
            }
            case COUNTER -> {
                for (UUID id : team.members) {
                    Player ally = Bukkit.getPlayer(id);
                    if (ally != null && ally.getWorld() == match.world
                            && ally.getLocation()
                                    .distanceSquared(base) <= 400)
                        ally.addPotionEffect(new PotionEffect(
                                PotionEffectType.SPEED, 300, 0));
                }
            }
            case ALARM -> {
                enemy.removePotionEffect(
                        PotionEffectType.INVISIBILITY);
                announceTeam(match, team, "bedwars.trap-alarm",
                        "player", enemy.getName(), "team",
                        teamName(match.teams.get(enemyMember.team)));
            }
            case MINER_FATIGUE -> enemy.addPotionEffect(
                    new PotionEffect(PotionEffectType.MINING_FATIGUE,
                            200, 0));
        }
        announceTeam(match, team, "bedwars.trap-triggered", "trap",
                MinigamesLang.plain(lang.tr(trap.nameKey)));
        hud.toastAll(teamAudience(match, team), "warning", 60,
                BedwarsHud.PRIORITY_CRITICAL,
                (player, pt) -> new String[] {
                        hud.text(pt, "bedwars.trap-triggered", "trap",
                                hud.text(pt, trap.nameKey)),
                        "", ""});
    }

    private void updateCompass(Player player, Match match,
                               Member member) {
        // Only a bought tracker points at the nearest enemy; the
        // master start kit has no compass at all.
        if (!member.tracker) return;
        Player nearest = null;
        double best = Double.MAX_VALUE;
        for (Member other : match.members.values()) {
            if (other.team == member.team || !other.alive
                    || other.spectator || other.disconnected) continue;
            Player enemy = Bukkit.getPlayer(other.id);
            if (enemy == null || enemy.getWorld() != match.world)
                continue;
            double distance = enemy.getLocation()
                    .distanceSquared(player.getLocation());
            if (distance < best) {
                best = distance;
                nearest = enemy;
            }
        }
        if (nearest != null)
            player.setCompassTarget(nearest.getLocation());
    }

    // ---- kit / shop host ----

    private ItemStack permanent(Material material, String nameKey) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (nameKey != null) meta.setDisplayName(lang.tr(nameKey));
            meta.getPersistentDataContainer().set(permanentKey(),
                    PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private NamespacedKey permanentKey() {
        return new NamespacedKey(context.plugin(),
                "minigames_permanent");
    }

    boolean isPermanent(ItemStack stack) {
        return stack != null && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer()
                        .has(permanentKey(), PersistentDataType.BYTE);
    }

    private void applyKit(Player player, Match match, Member member) {
        Team team = match.teams.get(member.team);
        var inventory = player.getInventory();
        // Keep bought resources/blocks across respawn? No: reference
        // drops them on death; respawn is a clean permanent kit.
        service.clearMinigameInventory(player);
        equipArmor(player, match, member);
        inventory.setItem(0, sword(match, member));
        if (member.shears)
            inventory.addItem(permanent(Material.SHEARS, null));
        if (member.pickTier > 0)
            inventory.addItem(tool(member.pickTier, true));
        if (member.axeTier > 0)
            inventory.addItem(tool(member.axeTier, false));
        if (member.tracker)
            inventory.setItem(8, permanent(Material.COMPASS,
                    "bedwars.item-tracker"));
    }

    /**
     * Original armor rule: full team-colored leather at start;
     * bought armor replaces only leggings + boots, helmet and
     * chestplate stay team leather; protection enchants the
     * whole set. Buying never touches the rest of the inventory.
     */
    private void equipArmor(Player player, Match match,
                            Member member) {
        Team team = match.teams.get(member.team);
        var inventory = player.getInventory();
        int protection = upgradeLevel(team,
                BedwarsShop.Upgrade.PROTECTION);
        inventory.setHelmet(armorPiece(
                dyedLeather(Material.LEATHER_HELMET, team),
                protection));
        inventory.setChestplate(armorPiece(
                dyedLeather(Material.LEATHER_CHESTPLATE, team),
                protection));
        Material[] leggings = {Material.LEATHER_LEGGINGS,
                Material.CHAINMAIL_LEGGINGS, Material.IRON_LEGGINGS,
                Material.DIAMOND_LEGGINGS};
        Material[] boots = {Material.LEATHER_BOOTS,
                Material.CHAINMAIL_BOOTS, Material.IRON_BOOTS,
                Material.DIAMOND_BOOTS};
        int tier = Math.max(0, Math.min(3, member.armorTier));
        inventory.setLeggings(armorPiece(tier == 0
                ? dyedLeather(leggings[0], team)
                : permanent(leggings[tier], null), protection));
        inventory.setBoots(armorPiece(tier == 0
                ? dyedLeather(boots[0], team)
                : permanent(boots[tier], null), protection));
    }

    private ItemStack armorPiece(ItemStack stack, int protection) {
        if (protection > 0)
            stack.addUnsafeEnchantment(Enchantment.PROTECTION,
                    protection);
        return stack;
    }

    private ItemStack dyedLeather(Material material, Team team) {
        ItemStack stack = permanent(material, null);
        if (stack.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(switch (team.def.colorName()) {
                case "RED", "DARK_RED" -> org.bukkit.Color.RED;
                case "BLUE", "DARK_BLUE" -> org.bukkit.Color.BLUE;
                case "GREEN", "DARK_GREEN" -> org.bukkit.Color.GREEN;
                case "YELLOW" -> org.bukkit.Color.YELLOW;
                case "AQUA", "CYAN" -> org.bukkit.Color.AQUA;
                case "PINK" -> org.bukkit.Color.FUCHSIA;
                case "GRAY", "DARK_GRAY" -> org.bukkit.Color.GRAY;
                case "WHITE" -> org.bukkit.Color.WHITE;
                default -> org.bukkit.Color.WHITE;
            });
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ItemStack sword(Match match, Member member) {
        Material[] swords = {Material.WOODEN_SWORD,
                Material.STONE_SWORD, Material.IRON_SWORD,
                Material.DIAMOND_SWORD};
        ItemStack stack = permanent(swords[member.swordTier], null);
        int sharpness = upgradeLevel(match.teams.get(member.team),
                BedwarsShop.Upgrade.SHARPNESS);
        if (sharpness > 0)
            stack.addUnsafeEnchantment(Enchantment.SHARPNESS,
                    sharpness);
        return stack;
    }

    private ItemStack tool(int tier, boolean pickaxe) {
        Material[] picks = {Material.WOODEN_PICKAXE,
                Material.IRON_PICKAXE, Material.GOLDEN_PICKAXE,
                Material.DIAMOND_PICKAXE};
        Material[] axes = {Material.WOODEN_AXE, Material.IRON_AXE,
                Material.GOLDEN_AXE, Material.DIAMOND_AXE};
        ItemStack stack = permanent(
                (pickaxe ? picks : axes)[Math.min(3, tier - 1)], null);
        // shop.yml content-tier enchantments, not tier-as-level:
        // pickaxe eff 0/2/3/3 (+sharpness 2 on golden),
        // axe eff 1/1/2/3.
        int efficiency = pickaxe
                ? switch (tier) { case 1 -> 0; case 2 -> 2;
                        default -> 3; }
                : switch (tier) { case 1, 2 -> 1; case 3 -> 2;
                        default -> 3; };
        if (efficiency > 0)
            stack.addUnsafeEnchantment(Enchantment.EFFICIENCY,
                    efficiency);
        if (pickaxe && tier == 3)
            stack.addUnsafeEnchantment(Enchantment.SHARPNESS, 2);
        return stack;
    }

    private int upgradeLevel(Team team, BedwarsShop.Upgrade upgrade) {
        return team.upgrades.getOrDefault(upgrade, 0);
    }

    @Override
    public boolean canShop(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null || match.state != State.RUNNING) return false;
        Member member = match.members.get(player.getUniqueId());
        return member != null && member.alive && !member.spectator
                && member.respawnSeconds == 0;
    }

    @Override
    public Material teamWool(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = match == null ? null
                : match.members.get(player.getUniqueId());
        return member == null ? Material.WHITE_WOOL
                : match.teams.get(member.team).def.wool();
    }

    @Override
    public int toolTier(Player player, boolean pickaxe) {
        Member member = memberOf(player);
        return member == null ? 0
                : pickaxe ? member.pickTier : member.axeTier;
    }

    @Override
    public Map<Integer, String> quickBuy(Player player) {
        return data.quickBuy(player.getUniqueId());
    }

    @Override
    public void setQuickBuy(Player player, int slot, String itemId) {
        data.setQuickBuy(player.getUniqueId(), slot, itemId);
    }

    @Override
    public List<BedwarsShop.Trap> trapQueue(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = memberOf(player);
        return match == null || member == null ? List.of()
                : List.copyOf(match.teams.get(member.team).trapQueue);
    }

    @Override
    public int trapPrice(Player player) {
        var settings = config.trapSettings();
        return settings.startPrice()
                + trapQueue(player).size() * settings.increment();
    }

    @Override
    public int trapLimit() {
        return config.trapSettings().limit();
    }

    @Override
    public boolean grantTrap(Player player, BedwarsShop.Trap trap) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = memberOf(player);
        if (match == null || member == null) return false;
        Team team = match.teams.get(member.team);
        if (team.trapQueue.size() >= trapLimit()) return false;
        team.trapQueue.add(trap);
        announceTeam(match, team, "bedwars.trap-queued", "trap",
                MinigamesLang.plain(lang.tr(trap.nameKey)));
        return true;
    }

    @Override
    public boolean canReceive(Player player, BedwarsShop.ShopItem item) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = match.members.get(player.getUniqueId());
        switch (item.kind()) {
            case CHAINMAIL_ARMOR, IRON_ARMOR, DIAMOND_ARMOR -> {
                int tier = switch (item.kind()) {
                    case CHAINMAIL_ARMOR -> 1;
                    case IRON_ARMOR -> 2;
                    default -> 3;
                };
                if (member.armorTier >= tier) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                return true;
            }
            case STONE_SWORD, IRON_SWORD, DIAMOND_SWORD -> {
                int tier = switch (item.kind()) {
                    case STONE_SWORD -> 1;
                    case IRON_SWORD -> 2;
                    default -> 3;
                };
                if (member.swordTier >= tier) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                return true;
            }
            case SHEARS -> {
                if (member.shears) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                return hasSpace(player);
            }
            case TRACKER -> {
                if (member.tracker) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                ItemStack slot8 = player.getInventory().getItem(8);
                return slot8 == null
                        || slot8.getType() == Material.AIR
                        || hasSpace(player);
            }
            case PICKAXE -> {
                if (member.pickTier >= 4) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                return member.pickTier > 0 || hasSpace(player);
            }
            case AXE -> {
                if (member.axeTier >= 4) {
                    player.sendMessage(lang.tr("shop.already-have"));
                    return false;
                }
                return member.axeTier > 0 || hasSpace(player);
            }
            default -> {
                if (!hasSpace(player)) {
                    player.sendMessage(
                            lang.tr("shop.inventory-full"));
                    return false;
                }
                return true;
            }
        }
    }

    private boolean hasSpace(Player player) {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack == null || stack.getType() == Material.AIR)
                return true;
        }
        return false;
    }

    @Override
    public void grant(Player player, BedwarsShop.ShopItem item) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = match.members.get(player.getUniqueId());
        Team team = match.teams.get(member.team);
        var inventory = player.getInventory();
        switch (item.kind()) {
            case WOOL -> add(player, new ItemStack(team.def.wool(), 16));
            case WOOD -> add(player,
                    new ItemStack(Material.OAK_WOOD, 16));
            case END_STONE -> add(player,
                    new ItemStack(Material.END_STONE, 16));
            case OBSIDIAN -> add(player,
                    new ItemStack(Material.OBSIDIAN, 4));
            case LADDER -> add(player,
                    new ItemStack(Material.LADDER, 16));
            case STONE_SWORD, IRON_SWORD, DIAMOND_SWORD -> {
                member.swordTier = switch (item.kind()) {
                    case STONE_SWORD -> 1;
                    case IRON_SWORD -> 2;
                    default -> 3;
                };
                boolean placed = false;
                for (int slot = 0; slot < 36; slot++) {
                    ItemStack stack = inventory.getItem(slot);
                    if (stack != null && isPermanent(stack)
                            && stack.getType().name()
                                    .endsWith("_SWORD")) {
                        inventory.setItem(slot, sword(match, member));
                        placed = true;
                        break;
                    }
                }
                if (!placed) add(player, sword(match, member));
            }
            case KNOCKBACK_STICK -> {
                ItemStack stick = new ItemStack(Material.STICK);
                stick.addUnsafeEnchantment(Enchantment.KNOCKBACK, 1);
                add(player, stick);
            }
            case CHAINMAIL_ARMOR -> {
                member.armorTier = 1;
                equipArmor(player, match, member);
            }
            case IRON_ARMOR -> {
                member.armorTier = 2;
                equipArmor(player, match, member);
            }
            case DIAMOND_ARMOR -> {
                member.armorTier = 3;
                equipArmor(player, match, member);
            }
            case SHEARS -> {
                member.shears = true;
                add(player, permanent(Material.SHEARS, null));
            }
            case PICKAXE -> {
                member.pickTier++;
                replaceTool(player, true, member.pickTier);
            }
            case AXE -> {
                member.axeTier++;
                replaceTool(player, false, member.axeTier);
            }
            case BOW -> add(player, new ItemStack(Material.BOW));
            case BOW2 -> {
                ItemStack bow = new ItemStack(Material.BOW);
                bow.addUnsafeEnchantment(Enchantment.POWER, 1);
                add(player, bow);
            }
            case BOW3 -> {
                ItemStack bow = new ItemStack(Material.BOW);
                bow.addUnsafeEnchantment(Enchantment.POWER, 1);
                bow.addUnsafeEnchantment(Enchantment.PUNCH, 1);
                add(player, bow);
            }
            case ARROWS -> add(player,
                    new ItemStack(Material.ARROW, 8));
            case GOLDEN_APPLE -> add(player,
                    new ItemStack(Material.GOLDEN_APPLE));
            case ENDER_PEARL -> add(player,
                    new ItemStack(Material.ENDER_PEARL));
            case TNT -> add(player, new ItemStack(Material.TNT));
            case FIREBALL -> add(player,
                    new ItemStack(Material.FIRE_CHARGE));
            case WATER_BUCKET -> add(player,
                    new ItemStack(Material.WATER_BUCKET));
            case CLAY -> add(player,
                    new ItemStack(Material.ORANGE_TERRACOTTA, 16));
            case GLASS -> add(player,
                    new ItemStack(Material.GLASS, 4));
            case SPEED_POTION -> add(player, potion(
                    PotionEffectType.SPEED, 45 * 20, 1));
            case JUMP_POTION -> add(player, potion(
                    PotionEffectType.JUMP_BOOST, 45 * 20, 4));
            case INVISIBILITY_POTION -> add(player, potion(
                    PotionEffectType.INVISIBILITY, 30 * 20, 0));
            case MAGIC_MILK -> add(player,
                    special(Material.MILK_BUCKET, "magic-milk"));
            case SPONGE -> add(player,
                    new ItemStack(Material.SPONGE));
            case BEDBUG -> add(player,
                    special(Material.SNOWBALL, "bedbug"));
            case DREAM_DEFENDER -> add(player, special(
                    Material.IRON_GOLEM_SPAWN_EGG, "dream-defender"));
            case BRIDGE_EGG -> add(player,
                    special(Material.EGG, "bridge-egg"));
            case TOWER -> add(player,
                    special(Material.CHEST, "tower"));
            case TRACKER -> {
                member.tracker = true;
                ItemStack compass = permanent(Material.COMPASS,
                        "bedwars.item-tracker");
                ItemStack slot8 = inventory.getItem(8);
                if (slot8 == null || slot8.getType() == Material.AIR)
                    inventory.setItem(8, compass);
                else add(player, compass);
            }
        }
    }

    /** shop.yml potion data: exact duration/level, no base type. */
    private ItemStack potion(PotionEffectType type, int ticks,
                             int amplifier) {
        ItemStack stack = new ItemStack(Material.POTION);
        if (stack.getItemMeta() instanceof PotionMeta meta) {
            meta.addCustomEffect(new PotionEffect(type, ticks,
                    amplifier), true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private NamespacedKey specialKey() {
        return new NamespacedKey(context.plugin(),
                "minigames_special");
    }

    private ItemStack special(Material material, String kind) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(specialKey(),
                    PersistentDataType.STRING, kind);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private String specialKind(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        return stack.getItemMeta().getPersistentDataContainer()
                .get(specialKey(), PersistentDataType.STRING);
    }

    private void add(Player player, ItemStack stack) {
        var leftover = player.getInventory().addItem(stack);
        // Space was checked before payment; anything left is dropped
        // at the player's feet inside the arena, never duplicated.
        leftover.values().forEach(item ->
                player.getWorld().dropItemNaturally(
                        player.getLocation(), item));
    }

    /**
     * Sharpness/protection refresh: re-equip armor and replace
     * the permanent sword in its own slot. Bought items, blocks
     * and currency are never moved, cleared or duplicated.
     */
    private void refreshPermanentGear(Player player, Match match,
                                      Member member) {
        equipArmor(player, match, member);
        var inventory = player.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack != null && isPermanent(stack)
                    && stack.getType().name().endsWith("_SWORD")) {
                inventory.setItem(slot, sword(match, member));
                return;
            }
        }
    }

    private void replaceTool(Player player, boolean pickaxe, int tier) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack != null && isPermanent(stack)
                    && stack.getType().name()
                            .endsWith(pickaxe ? "_PICKAXE" : "_AXE")) {
                inventory.setItem(slot, tool(tier, pickaxe));
                return;
            }
        }
        add(player, tool(tier, pickaxe));
    }

    @Override
    public int upgradeLevel(Player player,
                            BedwarsShop.Upgrade upgrade) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = match == null ? null
                : match.members.get(player.getUniqueId());
        return member == null ? 0 : upgradeLevel(
                match.teams.get(member.team), upgrade);
    }

    @Override
    public void grantUpgrade(Player player,
                             BedwarsShop.Upgrade upgrade) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = match.members.get(player.getUniqueId());
        Team team = match.teams.get(member.team);
        int level = upgradeLevel(team, upgrade) + 1;
        team.upgrades.put(upgrade, level);
        String upgradeKey = "upgrade." + upgrade.name()
                .toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        announceTeam(match, team, "upgrade.bought", "player",
                player.getName(), "upgrade",
                MinigamesLang.plain(lang.tr(upgradeKey)),
                "level", Integer.toString(level));
        hud.toastAll(teamAudience(match, team), "upgrade", 60,
                BedwarsHud.PRIORITY_NORMAL, (viewer, pt) ->
                        new String[] {hud.text(pt, upgradeKey),
                                hud.text(pt, "upgrade.bought",
                                        "player", player.getName(),
                                        "upgrade",
                                        hud.text(pt, upgradeKey),
                                        "level",
                                        Integer.toString(level)),
                                ""});
        // Sharpness/protection apply to living members right away.
        for (UUID id : team.members) {
            Player teammate = Bukkit.getPlayer(id);
            Member other = match.members.get(id);
            if (teammate == null || other == null || !other.alive
                    || other.spectator) continue;
            refreshPermanentGear(teammate, match, other);
        }
    }

    // ---- visuals (declared to the host, never written directly) ----

    String displayName(ArenaDef def) {
        return def.displayName();
    }

    private String teamName(Team team) {
        return ArenaDef.teamName(team.def.id(), lang.portuguese());
    }

    void refreshVisuals(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member == null) return;
        // HUD state for every member/spectator (host renders or
        // ignores). While the HUD is drawn there is no second
        // scoreboard: the host suppresses the sidebar slot for
        // that player. The sidebar content below stays
        // registered as the fallback, so it returns on its own
        // when the renderer is absent/disabled or on Bedrock.
        hud.show(player, teamViews(match));
        if (context.presence() == null) return;
        Team team = match.teams.get(member.team);
        if (member.spectator) {
            context.presence().setPresence(player,
                    PresenceContext.match("bedwars-spectator",
                            "Espectador", "Spectator",
                            PresenceTeam.of("spectator", "Espectador",
                                    "Spectator",
                                    NamedTextColor.GRAY)));
        } else if (match.state == State.RUNNING
                || match.state == State.ENDING) {
            context.presence().setPresence(player,
                    PresenceContext.match(MODE_ID, "BedWars",
                            "BedWars", PresenceTeam.of(team.def.id(),
                                    ArenaDef.teamName(team.def.id(),
                                            true),
                                    ArenaDef.teamName(team.def.id(),
                                            false),
                                    team.def.color())));
        } else {
            // Waiting: cargo nametag, BedWars tab context.
            context.presence().setPresence(player,
                    PresenceContext.lobby("bedwars-waiting",
                            "BedWars", "BedWars"));
        }
        context.presence().setSidebar(player, sidebar(match, member));
        service.showVisualLevel(player);
    }

    /**
     * Original sidebar (Portuguese/English defaults of the
     * existing project): animated BED WARS title, date/server,
     * map/mode/players and team lines while waiting, next event
     * and team lines while playing, winner/top kills at the end.
     * Title animation alternates on the 1s visual refresh; the
     * host sidebar contract carries one title per refresh.
     */
    private SidebarContent sidebar(Match match, Member member) {
        List<String> pt = new ArrayList<>();
        List<String> en = new ArrayList<>();
        String arena = displayName(match.def);
        String date = java.time.LocalDate.now().format(
                java.time.format.DateTimeFormatter
                        .ofPattern("dd/MM/yyyy"));
        String server = config.serverIp();
        if (match.state == State.WAITING
                || match.state == State.COUNTDOWN) {
            addBoth(pt, en, "sidebar.date-line", "date", date,
                    "server", server);
            addBoth(pt, en, "sidebar.map-line", "map", arena);
            addBoth(pt, en, "sidebar.mode-line", "group",
                    groupLabel(groupKey(match.def.group())));
            addBoth(pt, en, "sidebar.players-line", "on",
                    Integer.toString(match.members.size()), "max",
                    Integer.toString(match.def.capacity()));
            pt.add(""); en.add("");
            for (Team team : match.teams) {
                pt.add(teamLine(match, member, team, true));
                en.add(teamLine(match, member, team, false));
            }
            pt.add(""); en.add("");
            if (match.state == State.COUNTDOWN)
                addBoth(pt, en, "sidebar.starting-line", "time",
                        Integer.toString(match.countdown));
            else {
                String dots = ".".repeat(1
                        + (int) (System.currentTimeMillis() / 1000 % 3));
                addBoth(pt, en, "sidebar.waiting-line", "dots", dots);
            }
            addBoth(pt, en, "sidebar.version-line", "version",
                    RochaMinigamesExtension.VERSION);
        } else if (match.state == State.ENDING) {
            addBoth(pt, en, "sidebar.date-line", "date", date,
                    "server", server);
            pt.add(""); en.add("");
            if (match.winnerTeam >= 0) {
                Team winner = match.teams.get(match.winnerTeam);
                pt.add(lang.raw("pt-BR", "sidebar.winner-line",
                        "team", ArenaDef.teamName(winner.def.id(),
                                true)));
                en.add(lang.raw("en-US", "sidebar.winner-line",
                        "team", ArenaDef.teamName(winner.def.id(),
                                false)));
            }
            Member top = null;
            for (Member candidate : match.members.values())
                if (top == null
                        || candidate.matchKills > top.matchKills)
                    top = candidate;
            if (top != null && top.matchKills > 0)
                addBoth(pt, en, "sidebar.top-kills-line", "name",
                        top.name, "kills",
                        Integer.toString(top.matchKills));
            pt.add(""); en.add("");
            for (Team team : match.teams) {
                pt.add(teamLine(match, member, team, true));
                en.add(teamLine(match, member, team, false));
            }
            pt.add(""); en.add("");
            if (!server.isBlank())
                addBoth(pt, en, "sidebar.server-line", "serverIp",
                        server);
        } else {
            addBoth(pt, en, "sidebar.date-line", "date", date,
                    "server", server);
            pt.add(""); en.add("");
            String[] event = nextEvent(match);
            pt.add(lang.raw("pt-BR", "sidebar.next-event-line",
                    "event", lang.raw("pt-BR",
                            "sidebar.event-" + event[0]),
                    "time", event[1]));
            en.add(lang.raw("en-US", "sidebar.next-event-line",
                    "event", lang.raw("en-US",
                            "sidebar.event-" + event[0]),
                    "time", event[1]));
            pt.add(""); en.add("");
            for (Team team : match.teams) {
                pt.add(teamLine(match, member, team, true));
                en.add(teamLine(match, member, team, false));
            }
            pt.add(""); en.add("");
            if (member.spectator)
                addBoth(pt, en, "sidebar.spectating-line", "target",
                        spectatorTarget(match, member));
            if (!server.isBlank())
                addBoth(pt, en, "sidebar.server-line", "serverIp",
                        server);
        }
        boolean alt = (System.currentTimeMillis() / 1000) % 2 == 0;
        String titleKey = alt ? "sidebar.bedwars-title"
                : "sidebar.bedwars-title-alt";
        // Bedrock gets only the reference chips (waiting count,
        // or kills/bed glyphs/timer/team square); the Java
        // sidebar above is unchanged.
        List<String> bedrock = bedrockLines(match, member);
        return SidebarContent.of(lang.raw("pt-BR", titleKey),
                lang.raw("en-US", titleKey), pt, en)
                .withBedrockObjective("rocha.bedwars/ui", "rocha.bedwars/ui")
                .withBedrockLines(bedrock, bedrock);
    }

    /** Reference BedrockSidebarHud chips for this match state. */
    private List<String> bedrockLines(Match match, Member member) {
        if (match.state == State.WAITING)
            return BedrockSidebar.waiting(match.members.size(),
                    match.def.capacity());
        List<BedrockSidebar.TeamBed> beds = new ArrayList<>();
        for (Team team : match.teams)
            beds.add(new BedrockSidebar.TeamBed(
                    team.def.colorName(), team.bedAlive));
        String timer = switch (match.state) {
            case COUNTDOWN -> Integer.toString(match.countdown);
            case RUNNING -> nextEvent(match)[1];
            case ENDING -> String.format("%d:%02d",
                    Math.max(0, match.endCountdown) / 60,
                    Math.max(0, match.endCountdown) % 60);
            case WAITING -> "";
        };
        return BedrockSidebar.match(member.matchKills, beds, timer,
                match.teams.get(member.team).def.colorName(),
                member.spectator);
    }

    private void addBoth(List<String> pt, List<String> en,
                         String key, String... tokens) {
        pt.add(lang.raw("pt-BR", key, tokens));
        en.add(lang.raw("en-US", key, tokens));
    }

    private String teamLine(Match match, Member viewer, Team team,
                            boolean portuguese) {
        String language = portuguese ? "pt-BR" : "en-US";
        int alive = aliveCount(match, team);
        boolean started = match.state == State.RUNNING
                || match.state == State.ENDING;
        String status;
        if (!started)
            status = "&a" + team.members.size() + "/"
                    + match.def.maxInTeam();
        else if (alive == 0)
            status = lang.raw(language, "sidebar.team-eliminated");
        else if (team.bedAlive)
            status = lang.raw(language, "sidebar.team-bed-alive");
        else
            status = lang.raw(language, "sidebar.team-bed-gone",
                    "remaining", Integer.toString(alive));
        String name = ArenaDef.teamName(team.def.id(), portuguese);
        String line = lang.raw(language, "sidebar.team-line",
                "color", teamColorCode(team.def.colorName()),
                "letter", name.isEmpty() ? "?"
                        : name.substring(0, 1).toUpperCase(
                                java.util.Locale.ROOT),
                "team", name, "status", status);
        if (match.teams.get(viewer.team) == team)
            line += lang.raw(language, "sidebar.team-you");
        return line;
    }

    static String teamColorCode(String colorName) {
        return switch (colorName == null ? "" : colorName) {
            case "RED" -> "&c";
            case "DARK_RED" -> "&4";
            case "BLUE" -> "&9";
            case "DARK_BLUE" -> "&1";
            case "GREEN" -> "&a";
            case "DARK_GREEN" -> "&2";
            case "YELLOW" -> "&e";
            case "AQUA", "CYAN" -> "&b";
            case "DARK_AQUA" -> "&3";
            case "PINK", "LIGHT_PURPLE", "MAGENTA" -> "&d";
            case "DARK_PURPLE", "PURPLE" -> "&5";
            case "GRAY", "DARK_GRAY", "BLACK" -> "&8";
            case "GOLD", "ORANGE" -> "&6";
            default -> "&f";
        };
    }

    /** Next timed event: {lang suffix, mm:ss remaining}. */
    private String[] nextEvent(Match match) {
        int[][] events = {
                {360, 0}, {720, 2}, {1080, 1}, {1440, 3}};
        String[] keys = {"diamond-2", "emerald-2", "diamond-3",
                "emerald-3"};
        int bedBreakAt = config.bedwarsBedBreakMinutes() * 60;
        int suddenDeathAt = Math.max(60,
                config.bedwarsMatchLimitMinutes() * 60 - 120);
        int limit = config.bedwarsMatchLimitMinutes() * 60;
        int bestAt = Integer.MAX_VALUE;
        String bestKey = "end";
        for (int i = 0; i < events.length; i++)
            if (events[i][0] > match.elapsed
                    && events[i][0] < bestAt) {
                bestAt = events[i][0];
                bestKey = keys[i];
            }
        if (!match.bedBreakDone && bedBreakAt > match.elapsed
                && bedBreakAt < bestAt) {
            bestAt = bedBreakAt;
            bestKey = "beds";
        }
        if (!match.suddenDeathDone && suddenDeathAt > match.elapsed
                && suddenDeathAt < bestAt) {
            bestAt = suddenDeathAt;
            bestKey = "sudden-death";
        }
        if (bestAt == Integer.MAX_VALUE) bestAt = limit;
        int left = Math.max(0, bestAt - match.elapsed);
        return new String[] {bestKey, String.format("%d:%02d",
                left / 60, left % 60)};
    }

    private String spectatorTarget(Match match, Member viewer) {
        for (Member member : match.members.values())
            if (member.alive && !member.spectator
                    && !member.disconnected)
                return member.name;
        return "-";
    }

    private void refreshAllVisuals(Match match) {
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            if (player != null) refreshVisuals(player);
        }
    }

    private void announce(Match match, String key,
                          String... tokens) {
        String message = lang.tr(key, tokens);
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            if (player != null) player.sendMessage(message);
        }
    }

    private void announceTeam(Match match, Team team, String key,
                              String... tokens) {
        String message = lang.tr(key, tokens);
        for (UUID id : team.members) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.sendMessage(message);
        }
    }

    /** Online members/spectators: the announce() audience. */
    private List<Player> audience(Match match) {
        List<Player> online = new ArrayList<>();
        for (Member member : match.members.values()) {
            Player player = Bukkit.getPlayer(member.id);
            if (player != null) online.add(player);
        }
        return online;
    }

    /** Online team members: the announceTeam() audience. */
    private List<Player> teamAudience(Match match, Team team) {
        List<Player> online = new ArrayList<>();
        for (UUID id : team.members) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) online.add(player);
        }
        return online;
    }

    /**
     * Real match snapshot for the HUD, keyed by colorName (never
     * the arena team id: speedway ids are PT). Living members in
     * stable join order (match.members is insertion-ordered).
     */
    private List<BedwarsHud.TeamView> teamViews(Match match) {
        List<BedwarsHud.TeamView> views = new ArrayList<>();
        for (int index = 0; index < match.teams.size(); index++) {
            Team team = match.teams.get(index);
            List<UUID> alive = new ArrayList<>();
            for (Member member : match.members.values())
                if (member.team == index && member.alive
                        && !member.spectator)
                    alive.add(member.id);
            views.add(new BedwarsHud.TeamView(team.def.colorName(),
                    !team.members.isEmpty(), team.bedAlive, alive));
        }
        return views;
    }

    Location location(World world, MinigamesConfig.Point point) {
        return new Location(world, point.x(), point.y(), point.z(),
                point.yaw(), point.pitch());
    }

    // ---- arena fixtures / reset ----

    /**
     * Makes sure every team has a real bed block near its Bed point:
     * an existing legacy bed is found, a missing one is placed (and
     * logged) so the match is playable instead of fake.
     */
    private void ensureBeds(Match match) {
        if (match.world == null) return;
        for (Team team : match.teams) {
            if (!findBedBlocks(match, team).isEmpty()) continue;
            Location at = location(match.world, team.def.bedPoint());
            Block ground = null;
            for (int y = at.getBlockY() + 2; y >= at.getBlockY() - 6;
                    y--) {
                Block block = match.world.getBlockAt(at.getBlockX(), y,
                        at.getBlockZ());
                if (block.getType().isSolid()) {
                    ground = block;
                    break;
                }
            }
            if (ground == null) continue;
            Block foot = ground.getRelative(BlockFace.UP);
            BlockFace facing = facingFromYaw(team.def.bedPoint().yaw());
            Block head = foot.getRelative(facing);
            if (!foot.getType().isAir() || !head.getType().isAir())
                continue;
            placeBed(foot, head, team.def.bed(), facing);
            context.logger().info("Cama do time " + team.def.id()
                    + " colocada na arena " + match.def.id()
                    + " (estava faltando).");
        }
    }

    private BlockFace facingFromYaw(float yaw) {
        float normalized = ((yaw % 360) + 360) % 360;
        if (normalized >= 315 || normalized < 45) return BlockFace.SOUTH;
        if (normalized < 135) return BlockFace.WEST;
        if (normalized < 225) return BlockFace.NORTH;
        return BlockFace.EAST;
    }

    private void placeBed(Block foot, Block head, Material material,
                          BlockFace facing) {
        foot.setType(material, false);
        head.setType(material, false);
        if (foot.getBlockData() instanceof Bed footData) {
            footData.setPart(Bed.Part.FOOT);
            footData.setFacing(facing);
            foot.setBlockData(footData, false);
        }
        if (head.getBlockData() instanceof Bed headData) {
            headData.setPart(Bed.Part.HEAD);
            headData.setFacing(facing);
            head.setBlockData(headData, false);
        }
    }

    private List<Block> findBedBlocks(Match match, Team team) {
        List<Block> beds = new ArrayList<>();
        Location center = location(match.world, team.def.bedPoint());
        for (int x = -4; x <= 4; x++)
            for (int y = -4; y <= 4; y++)
                for (int z = -4; z <= 4; z++) {
                    Block block = match.world.getBlockAt(
                            center.getBlockX() + x,
                            center.getBlockY() + y,
                            center.getBlockZ() + z);
                    if (block.getType().name().endsWith("_BED"))
                        beds.add(block);
                }
        return beds;
    }

    private void removeBedBlocks(Match match, Team team) {
        for (Block block : findBedBlocks(match, team)) {
            match.brokenOriginal.putIfAbsent(Pos.of(block).key(),
                    block.getBlockData().clone());
            block.setType(Material.AIR, false);
        }
    }

    private void spawnNpcs(Match match) {
        removeNpcs(match);
        // Clear stray NPCs from a previous match/crash in this world.
        if (match.world != null)
            for (Entity entity : match.world.getEntities())
                if (entity.getPersistentDataContainer().has(npcKey(),
                        PersistentDataType.STRING))
                    entity.remove();
        for (Team team : match.teams) {
            if (team.def.shop() != null)
                spawnNpc(match, team.def.shop(), "shop",
                        lang.tr("shop.npc-name"),
                        Villager.Profession.LIBRARIAN);
            if (team.def.upgrade() != null)
                spawnNpc(match, team.def.upgrade(), "upgrades",
                        lang.tr("upgrade.npc-name"),
                        Villager.Profession.TOOLSMITH);
        }
    }

    private NamespacedKey npcKey() {
        return new NamespacedKey(context.plugin(), "minigames_npc");
    }

    private void spawnNpc(Match match, MinigamesConfig.Point point,
                          String action, String name,
                          Villager.Profession profession) {
        Location at = location(match.world, point);
        Villager npc = match.world.spawn(at, Villager.class, villager -> {
            villager.setAI(false);
            villager.setInvulnerable(true);
            villager.setSilent(true);
            villager.setCollidable(false);
            villager.setProfession(profession);
            villager.setCustomName(name);
            villager.setCustomNameVisible(true);
            villager.getPersistentDataContainer().set(npcKey(),
                    PersistentDataType.STRING, action);
        });
        match.npcs.add(npc);
    }

    private void removeNpcs(Match match) {
        for (Entity npc : match.npcs)
            if (npc.isValid()) npc.remove();
        match.npcs.clear();
    }

    private NamespacedKey genHoloKey() {
        return new NamespacedKey(context.plugin(),
                "minigames_gen_holo");
    }

    /**
     * Spawns the master generator holograms at match start (the
     * master enables them in GameStartingTask, 3s after start):
     * diamond/emerald points only, tier/name/timer lines at the
     * master heights over the generator point (base = block center
     * +1.3, lines +3.0/+2.7/+2.4, ore-block holder +0.5). Like
     * the master stands they survive chunk unload; strays from a
     * crash are cleared by their marker key at the next start and
     * every stand is removed on arena reset.
     */
    private void spawnGeneratorHolograms(Match match) {
        removeGeneratorHolograms(match);
        if (match.world == null) return;
        for (Entity entity : match.world.getEntities())
            if (entity.getPersistentDataContainer().has(genHoloKey(),
                    PersistentDataType.STRING))
                entity.remove();
        for (var point : match.def.diamond())
            match.genHolos.add(spawnGenHolo(match, point,
                    Material.DIAMOND));
        for (var point : match.def.emerald())
            match.genHolos.add(spawnGenHolo(match, point,
                    Material.EMERALD));
    }

    private GenHolo spawnGenHolo(Match match,
                                 MinigamesConfig.Point point,
                                 Material ore) {
        Location base = new Location(match.world,
                Math.floor(point.x()) + 0.5, Math.floor(point.y()) + 1.3,
                Math.floor(point.z()) + 0.5);
        GenHolo holo = new GenHolo(ore);
        holo.tier = holoStand(match, base.clone().add(0, 3.0, 0),
                lang.tr("generator.tier", "tier", "I"));
        holo.name = holoStand(match, base.clone().add(0, 2.7, 0),
                lang.tr(ore == Material.DIAMOND
                        ? "generator.diamond" : "generator.emerald"));
        holo.timer = holoStand(match, base.clone().add(0, 2.4, 0),
                lang.tr("generator.timer", "seconds", "0"));
        holo.holder = holoStand(match, base.clone().add(0, 0.5, 0),
                null);
        holo.holder.getEquipment().setHelmet(new ItemStack(
                ore == Material.DIAMOND ? Material.DIAMOND_BLOCK
                        : Material.EMERALD_BLOCK));
        return holo;
    }

    private ArmorStand holoStand(Match match, Location at,
                                 String name) {
        return match.world.spawn(at, ArmorStand.class, stand -> {
            stand.setGravity(false);
            stand.setVisible(false);
            stand.setMarker(true);
            stand.setArms(false);
            stand.setBasePlate(false);
            stand.setCanPickupItems(false);
            stand.setRemoveWhenFarAway(false);
            stand.setInvulnerable(true);
            if (name != null) {
                stand.setCustomName(name);
                stand.setCustomNameVisible(true);
            }
            stand.getPersistentDataContainer().set(genHoloKey(),
                    PersistentDataType.STRING, "gen");
        });
    }

    private void removeGeneratorHolograms(Match match) {
        for (GenHolo holo : match.genHolos) holo.remove();
        match.genHolos.clear();
    }

    /** Master tier thresholds, same as tickGenerators uses. */
    static int generatorTier(int elapsed, boolean diamond) {
        if (diamond)
            return elapsed >= 1080 ? 3 : elapsed >= 360 ? 2 : 1;
        return elapsed >= 1440 ? 3 : elapsed >= 720 ? 2 : 1;
    }

    /** Seconds until the next spawn at this delay (never 0). */
    static int secondsUntilSpawn(int elapsed, int delay) {
        if (delay <= 0) return 0;
        int rest = elapsed % delay;
        return rest == 0 ? delay : delay - rest;
    }

    private void updateGeneratorHolograms(Match match,
                                          int diamondDelay,
                                          int emeraldDelay) {
        for (GenHolo holo : match.genHolos) {
            boolean diamond = holo.ore == Material.DIAMOND;
            int tier = generatorTier(match.elapsed, diamond);
            if (tier != holo.lastTier && holo.tier.isValid()) {
                holo.lastTier = tier;
                holo.tier.setCustomName(lang.tr("generator.tier",
                        "tier", tier == 3 ? "III"
                                : tier == 2 ? "II" : "I"));
            }
            int seconds = secondsUntilSpawn(match.elapsed,
                    diamond ? diamondDelay : emeraldDelay);
            if (seconds != holo.lastSeconds && holo.timer.isValid()) {
                holo.lastSeconds = seconds;
                holo.timer.setCustomName(lang.tr("generator.timer",
                        "seconds", Integer.toString(seconds)));
            }
            // Ore-block holder slowly turns, as the master's
            // rotation task did (here on the 1s match tick).
            if (holo.holder.isValid()) {
                holo.yaw = (holo.yaw + 30) % 360;
                holo.holder.setHeadPose(new org.bukkit.util
                        .EulerAngle(0, Math.toRadians(holo.yaw), 0));
            }
        }
    }

    /**
     * Arena reset without touching the owner's world beyond what
     * the match changed: placed blocks removed, broken originals
     * (beds included) restored, NPCs/items cleared, virtual chests
     * destroyed. Nothing from the match can leak to survival.
     */
    private void resetArena(Match match) {
        removeNpcs(match);
        removeGeneratorHolograms(match);
        if (match.world != null) {
            for (String key : match.placed) {
                String[] parts = key.split(",");
                Block block = match.world.getBlockAt(
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]));
                block.setType(Material.AIR, false);
            }
            for (var entry : match.brokenOriginal.entrySet()) {
                String[] parts = entry.getKey().split(",");
                Block block = match.world.getBlockAt(
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]));
                block.setBlockData(entry.getValue(), false);
            }
            for (Entity entity : match.world.getEntities()) {
                if (entity instanceof Item
                        || entity instanceof TNTPrimed
                        || entity instanceof Fireball
                        || entity instanceof org.bukkit.entity.Arrow
                        || entity.getPersistentDataContainer().has(
                                defenderKey(),
                                PersistentDataType.STRING)
                        || entity.getPersistentDataContainer().has(
                                dragonKey(),
                                PersistentDataType.STRING))
                    entity.remove();
            }
            for (Object task : match.bridgeTasks) cancelTask(task);
            match.bridgeTasks.clear();
            match.dragons.clear();
            match.defenders.clear();
            ensureBeds(match);
        }
        match.placed.clear();
        match.brokenOriginal.clear();
        match.teamChests.clear();
        match.enderChests.clear();
    }

    // ---- team selector / chests ----

    private static final class TeamHolder implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class ChestHolder implements InventoryHolder {
        private final boolean ender;
        private Inventory inventory;

        ChestHolder(boolean ender) { this.ender = ender; }
        @Override public Inventory getInventory() { return inventory; }
    }

    void openTeamSelector(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null || (match.state != State.WAITING
                && match.state != State.COUNTDOWN))
            return;
        if (context.isBedrockPlayer(player)
                && service.forms().openSimpleForm(player,
                        MinigamesLang.plain(
                                lang.tr("bedwars.team-title")),
                        MinigamesLang.plain(
                                lang.tr("bedwars.team-content")),
                        teamButtons(match),
                        index -> service.runOnPlayerThread(player,
                                () -> chooseTeam(player, index))))
            return;
        TeamHolder holder = new TeamHolder();
        Inventory inventory = Bukkit.createInventory(holder, 27,
                lang.tr("bedwars.team-title"));
        holder.inventory = inventory;
        for (int i = 0; i < match.teams.size() && i < 27; i++) {
            Team team = match.teams.get(i);
            ItemStack stack = new ItemStack(team.def.wool());
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(lang.tr("bedwars.team-entry",
                        "team", teamName(team), "count",
                        Integer.toString(team.members.size()), "max",
                        Integer.toString(match.def.maxInTeam())));
                stack.setItemMeta(meta);
            }
            inventory.setItem(i, stack);
        }
        player.openInventory(inventory);
    }

    private List<String> teamButtons(Match match) {
        List<String> buttons = new ArrayList<>();
        for (Team team : match.teams)
            buttons.add(teamName(team) + " (" + team.members.size()
                    + "/" + match.def.maxInTeam() + ")");
        buttons.add(MinigamesLang.plain(lang.tr("menu.close")));
        return buttons;
    }

    private void chooseTeam(Player player, int teamIndex) {
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null || teamIndex < 0
                || teamIndex >= match.teams.size())
            return;
        if (match.state != State.WAITING
                && match.state != State.COUNTDOWN)
            return;
        Member member = match.members.get(player.getUniqueId());
        Team target = match.teams.get(teamIndex);
        if (member.team == teamIndex) return;
        if (target.members.size() >= match.def.maxInTeam()) {
            player.sendMessage(lang.tr("bedwars.team-full"));
            return;
        }
        match.teams.get(member.team).members.remove(member.id);
        member.team = teamIndex;
        target.members.add(member.id);
        player.sendMessage(lang.tr("bedwars.your-team", "team",
                teamName(target)));
        refreshAllVisuals(match);
    }

    private void openTeamChest(Player player, Match match,
                               Member member) {
        Inventory inventory = match.teamChests.computeIfAbsent(
                member.team, team -> {
                    ChestHolder holder = new ChestHolder(false);
                    Inventory created = Bukkit.createInventory(holder,
                            27, lang.tr("bedwars.team-chest"));
                    holder.inventory = created;
                    return created;
                });
        player.openInventory(inventory);
    }

    private void openEnderChest(Player player, Match match) {
        Inventory inventory = match.enderChests.computeIfAbsent(
                player.getUniqueId(), id -> {
                    ChestHolder holder = new ChestHolder(true);
                    Inventory created = Bukkit.createInventory(holder,
                            27, lang.tr("bedwars.ender-chest"));
                    holder.inventory = created;
                    return created;
                });
        player.openInventory(inventory);
    }

    // ---- listeners ----

    private Member memberOf(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        return match == null ? null
                : match.members.get(player.getUniqueId());
    }

    private boolean activeAlive(Player player) {
        Match match = byPlayer.get(player.getUniqueId());
        Member member = memberOf(player);
        return match != null && match.state == State.RUNNING
                && member != null && member.alive && !member.spectator
                && member.respawnSeconds == 0;
    }

    /**
     * HungerWeatherSpawn.onItemSpawn restored: items do not
     * spawn in an arena world outside the running match
     * (generators/death currency only drop while RUNNING).
     */
    @EventHandler(priority = EventPriority.HIGH,
            ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        World world = event.getEntity().getWorld();
        for (Match match : matches.values())
            if (Worlds.matches(world, match.def.worldName())) {
                if (match.state != State.RUNNING)
                    event.setCancelled(true);
                return;
            }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Match match = byPlayer.get(victim.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(victim.getUniqueId());
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (match.state != State.RUNNING || member == null
                || member.spectator)
            return;
        // Currency goes to the killer, else drops in the arena.
        // Everything else (kit, blocks) dies with the death.
        Player killer = resolveKiller(match, victim, member);
        List<ItemStack> currency = new ArrayList<>();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = victim.getInventory().getItem(slot);
            if (stack != null && isCurrency(stack.getType()))
                currency.add(stack.clone());
        }
        data.recordDeath(victim.getUniqueId());
        boolean finalKill = MatchRules.deathOutcome(
                match.teams.get(member.team).bedAlive)
                == MatchRules.DeathOutcome.ELIMINATED;
        if (killer != null) {
            Member killerMember = match.members.get(
                    killer.getUniqueId());
            if (killerMember != null) killerMember.matchKills++;
            if (finalKill) {
                data.recordFinalKill(killer.getUniqueId(),
                        config.bedwarsFinalKillLevelXp());
                ContextSessionApi sessions = context.sessions();
                if (sessions != null
                        && config.bedwarsFinalKillRewardCents() > 0)
                    sessions.rewardMoney(killer.getUniqueId(),
                            config.bedwarsFinalKillRewardCents(),
                            "bedwars-final-kill",
                            MatchRules.bedwarsFinalKillKey(match.id,
                                    victim.getUniqueId()));
            } else {
                data.recordKill(killer.getUniqueId(),
                        config.killLevelXp());
                ContextSessionApi sessions = context.sessions();
                if (sessions != null
                        && config.bedwarsKillRewardCents() > 0)
                    sessions.rewardMoney(killer.getUniqueId(),
                            config.bedwarsKillRewardCents(),
                            "bedwars-kill",
                            MatchRules.bedwarsKillKey(match.id,
                                    victim.getUniqueId(),
                                    data.stats(victim.getUniqueId())
                                            .deaths()));
            }
            for (ItemStack stack : currency)
                add(killer, stack);
            announce(match, finalKill ? "bedwars.final-kill"
                            : "bedwars.kill",
                    "player", victim.getName(), "killer",
                    killer.getName());
            // Final kill is the elimination toast (skull); a
            // regular kill keeps the kill icon. Same audience as
            // the chat announce, chat itself unchanged.
            hud.toastAll(audience(match),
                    finalKill ? "skull" : "kill",
                    finalKill ? 70 : 50,
                    finalKill ? BedwarsHud.PRIORITY_IMPORTANT
                            : BedwarsHud.PRIORITY_NORMAL,
                    (player, pt) -> new String[] {victim.getName(),
                            hud.text(pt, finalKill
                                            ? "bedwars.final-kill"
                                            : "bedwars.kill",
                                    "player", victim.getName(),
                                    "killer", killer.getName()),
                            ""});
            if (killerMember != null) refreshVisuals(killer);
        } else {
            for (ItemStack stack : currency)
                match.world.dropItemNaturally(victim.getLocation(),
                        stack);
            announce(match, finalKill ? "bedwars.final-death"
                            : "bedwars.death",
                    "player", victim.getName());
            hud.toastAll(audience(match),
                    finalKill ? "skull" : "kill",
                    finalKill ? 70 : 50,
                    finalKill ? BedwarsHud.PRIORITY_IMPORTANT
                            : BedwarsHud.PRIORITY_NORMAL,
                    (player, pt) -> new String[] {victim.getName(),
                            hud.text(pt, finalKill
                                            ? "bedwars.final-death"
                                            : "bedwars.death",
                                    "player", victim.getName()),
                            ""});
        }
        // Sword tier drops one level on death (reference rule).
        if (member.swordTier > 0) member.swordTier--;
        if (finalKill) {
            member.alive = false;
            member.spectator = true;
            victim.sendMessage(lang.tr("bedwars.eliminated"));
        } else {
            member.respawnSeconds = config.bedwarsRespawnSeconds();
            victim.sendMessage(lang.tr("bedwars.respawn-in",
                    "seconds", Integer.toString(
                            member.respawnSeconds)));
        }
        refreshVisuals(victim);
        checkWinner(match);
    }

    private boolean isCurrency(Material material) {
        return material == Material.IRON_INGOT
                || material == Material.GOLD_INGOT
                || material == Material.DIAMOND
                || material == Material.EMERALD;
    }

    private Player resolveKiller(Match match, Player victim,
                                 Member member) {
        Player killer = victim.getKiller();
        if (killer == null && member.lastAttacker != null
                && System.currentTimeMillis() - member.lastAttackAt
                        < 10_000)
            killer = Bukkit.getPlayer(member.lastAttacker);
        if (killer == null || killer.equals(victim)) return null;
        Member killerMember = match.members.get(killer.getUniqueId());
        return killerMember != null && killerMember.team != member.team
                ? killer : null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member == null) return;
        if (match.state == State.RUNNING && member.spectator) {
            event.setRespawnLocation(location(match.world,
                    match.def.spectatorPoint()));
            service.later(player, 2, () ->
                    makeSpectator(player, match, member, true));
        } else if (match.state == State.RUNNING) {
            event.setRespawnLocation(location(match.world,
                    match.teams.get(member.team).def.spawn())
                    .add(0, 2, 0));
            service.later(player, 2, () -> {
                if (!player.isOnline()) return;
                if (member.respawnSeconds > 0) {
                    player.setGameMode(GameMode.SPECTATOR);
                    service.clearMinigameInventory(player);
                } else if (member.alive) {
                    player.setGameMode(GameMode.SURVIVAL);
                    applyKit(player, match, member);
                }
                refreshVisuals(player);
            });
        } else {
            event.setRespawnLocation(location(match.world,
                    match.def.waitingPoint()));
            service.later(player, 2, () -> {
                if (!player.isOnline()) return;
                player.setGameMode(GameMode.ADVENTURE);
                service.clearMinigameInventory(player);
                giveWaitingItems(player);
                refreshVisuals(player);
            });
        }
    }

    private void makeSpectator(Player player, Match match,
                               Member member, boolean teleport) {
        member.spectator = true;
        member.alive = false;
        service.clearMinigameInventory(player);
        player.setGameMode(GameMode.SPECTATOR);
        if (teleport)
            player.teleport(location(match.world,
                    match.def.spectatorPoint()));
        refreshVisuals(player);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member == null || member.spectator
                || match.state != State.RUNNING
                || member.respawnSeconds > 0) {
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
        if (event.getEntity() instanceof Player damaged
                && byPlayer.containsKey(damaged.getUniqueId())
                && damaged.hasPotionEffect(
                        PotionEffectType.INVISIBILITY))
            damaged.removePotionEffect(
                    PotionEffectType.INVISIBILITY);
        if (event.getEntity() instanceof Player victimPlayer) {
            String defender = event.getDamager()
                    .getPersistentDataContainer().get(defenderKey(),
                            PersistentDataType.STRING);
            if (defender != null) {
                Match match = byPlayer.get(
                        victimPlayer.getUniqueId());
                Member victimMember = memberOf(victimPlayer);
                int defenderTeam = parseDefenderTeam(defender);
                if (match == null || victimMember == null
                        || victimMember.team == defenderTeam) {
                    event.setCancelled(true);
                    return;
                }
                UUID owner = parseDefenderOwner(defender);
                if (owner != null) {
                    victimMember.lastAttacker = owner;
                    victimMember.lastAttackAt =
                            System.currentTimeMillis();
                }
                return;
            }
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (event.getDamager() instanceof Player player)
            attacker = player;
        else if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player)
            attacker = player;
        Match victimMatch = byPlayer.get(victim.getUniqueId());
        if (victimMatch == null && attacker != null
                && byPlayer.containsKey(attacker.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (victimMatch == null || attacker == null) return;
        Member victimMember = victimMatch.members.get(
                victim.getUniqueId());
        Member attackerMember = victimMatch.members.get(
                attacker.getUniqueId());
        if (attackerMember == null || attackerMember.spectator
                || victimMember == null
                || attackerMember.team == victimMember.team) {
            event.setCancelled(true);
            return;
        }
        victimMember.lastAttacker = attacker.getUniqueId();
        victimMember.lastAttackAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        if (MinigameService.isAdmin(player)
                && player.getGameMode() == GameMode.CREATIVE)
            return;
        Block block = event.getBlock();
        if (block.getType().name().endsWith("_BED")) {
            event.setCancelled(true);
            breakBed(player, match, block);
            return;
        }
        if (!activeAlive(player)) {
            event.setCancelled(true);
            return;
        }
        String key = Pos.of(block).key();
        if (match.placed.remove(key)) return; // player-placed: free
        // Map blocks are protected (allow-map-break: false).
        event.setCancelled(true);
    }

    private void breakBed(Player player, Match match, Block block) {
        if (!activeAlive(player)) return;
        Member member = match.members.get(player.getUniqueId());
        Team owner = null;
        double best = Double.MAX_VALUE;
        for (Team team : match.teams) {
            Location bed = location(match.world, team.def.bedPoint());
            double distance = bed.distanceSquared(block.getLocation());
            if (distance < best) {
                best = distance;
                owner = team;
            }
        }
        if (owner == null || best > 36) return;
        if (match.teams.get(member.team) == owner) {
            player.sendMessage(lang.tr("bedwars.own-bed"));
            return;
        }
        if (!owner.bedAlive) return;
        owner.bedAlive = false;
        removeBedBlocks(match, owner);
        data.recordBedBroken(player.getUniqueId(),
                config.bedwarsBedLevelXp());
        ContextSessionApi sessions = context.sessions();
        if (sessions != null && config.bedwarsBedRewardCents() > 0)
            sessions.rewardMoney(player.getUniqueId(),
                    config.bedwarsBedRewardCents(), "bedwars-bed",
                    MatchRules.bedwarsBedKey(match.id,
                            player.getUniqueId(), owner.def.id()));
        announce(match, "bedwars.bed-broken", "team",
                teamName(owner), "player", player.getName());
        String ownerColor = owner.def.colorName();
        hud.toastAll(audience(match), "bed", 80,
                BedwarsHud.PRIORITY_CRITICAL, (viewer, pt) ->
                        new String[] {hud.teamName(ownerColor, pt),
                                hud.text(pt, "bedwars.bed-broken",
                                        "team", hud.teamName(
                                                ownerColor, pt),
                                        "player", player.getName()),
                                ""});
        refreshAllVisuals(match);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        if (MinigameService.isAdmin(player)
                && player.getGameMode() == GameMode.CREATIVE)
            return;
        if (!activeAlive(player)) {
            event.setCancelled(true);
            return;
        }
        Block block = event.getBlockPlaced();
        if (block.getY() > match.def.maxBuildY()
                || block.getY() <= match.def.yKillHeight()
                || tooCloseToFixture(match, block)) {
            event.setCancelled(true);
            player.sendMessage(lang.tr("bedwars.cannot-build"));
            return;
        }
        if ("tower".equals(specialKind(event.getItemInHand()))) {
            event.setCancelled(true);
            consumeHeld(player, event.getHand());
            buildTower(match, player,
                    match.members.get(player.getUniqueId()),
                    block.getLocation());
            return;
        }
        if (block.getType() == Material.TNT) {
            event.setCancelled(true);
            consumeHeld(player, event.getHand());
            TNTPrimed tnt = match.world.spawn(
                    block.getLocation().add(0.5, 0.5, 0.5),
                    TNTPrimed.class);
            tnt.setFuseTicks(60);
            tnt.setSource(player);
            return;
        }
        match.placed.add(Pos.of(block).key());
    }

    private void consumeHeld(Player player,
                             org.bukkit.inventory.EquipmentSlot hand) {
        var inventory = player.getInventory();
        ItemStack held = hand == org.bukkit.inventory.EquipmentSlot
                .OFF_HAND ? inventory.getItemInOffHand()
                : inventory.getItemInMainHand();
        if (held.getAmount() <= 1) {
            if (hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND)
                inventory.setItemInOffHand(null);
            else inventory.setItemInMainHand(null);
        } else held.setAmount(held.getAmount() - 1);
    }

    private boolean tooCloseToFixture(Match match, Block block) {
        Location at = block.getLocation();
        for (Team team : match.teams) {
            for (MinigamesConfig.Point point : new MinigamesConfig
                    .Point[] {team.def.shop(), team.def.upgrade()})
                if (point != null && location(match.world, point)
                        .distanceSquared(at) <= 4)
                    return true;
            for (var point : team.def.iron())
                if (location(match.world, point).distanceSquared(at)
                        <= 2)
                    return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    /** Explosions only break player-placed blocks, never the map. */
    private void filterExplosion(List<Block> blocks) {
        for (Match match : matches.values()) {
            if (match.world == null || blocks.isEmpty()
                    || blocks.get(0).getWorld() != match.world)
                continue;
            blocks.removeIf(block -> {
                String key = Pos.of(block).key();
                if (match.placed.remove(key)) return false;
                return true;
            });
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member == null) return;
        String action = service.lobbyAction(event.getItem());
        if (action != null && match.state != State.RUNNING) {
            event.setCancelled(true);
            if (action.equals("bedwars-stats"))
                service.sendStats(player);
            else if (action.equals("bedwars-team"))
                openTeamSelector(player);
            else if (action.equals("bedwars-leave"))
                service.leaveMatchOrSurvival(player);
            return;
        }
        if (member.spectator || match.state != State.RUNNING) {
            if (event.getClickedBlock() != null)
                event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                && event.getClickedBlock() != null) {
            Material type = event.getClickedBlock().getType();
            if (type == Material.CHEST
                    || type == Material.TRAPPED_CHEST) {
                event.setCancelled(true);
                if (activeAlive(player))
                    openTeamChest(player, match, member);
                return;
            }
            if (type == Material.ENDER_CHEST) {
                event.setCancelled(true);
                if (activeAlive(player))
                    openEnderChest(player, match);
                return;
            }
            if (type.name().endsWith("_BED")
                    || type == Material.CRAFTING_TABLE
                    || type == Material.ANVIL
                    || type == Material.ENCHANTING_TABLE
                    || type == Material.BREWING_STAND
                    || type == Material.FURNACE
                    || type == Material.BLAST_FURNACE
                    || type == Material.SMOKER
                    || type == Material.GRINDSTONE
                    || type == Material.LOOM
                    || type == Material.BARREL
                    || type.name().endsWith("_SHULKER_BOX")) {
                event.setCancelled(true);
                return;
            }
        }
        String special = specialKind(event.getItem());
        if (special != null && activeAlive(player)
                && (event.getAction() == Action.RIGHT_CLICK_AIR
                        || event.getAction()
                                == Action.RIGHT_CLICK_BLOCK)) {
            switch (special) {
                case "bedbug" -> {
                    event.setCancelled(true);
                    consumeHeld(player, event.getHand());
                    Snowball snowball = player.launchProjectile(
                            Snowball.class);
                    snowball.getPersistentDataContainer().set(
                            specialKey(), PersistentDataType.STRING,
                            "bedbug:" + member.team + ":"
                                    + player.getUniqueId());
                    return;
                }
                case "bridge-egg" -> {
                    event.setCancelled(true);
                    consumeHeld(player, event.getHand());
                    Egg egg = player.launchProjectile(Egg.class);
                    egg.getPersistentDataContainer().set(
                            specialKey(), PersistentDataType.STRING,
                            "bridge-egg");
                    startBridge(match, player, member, egg);
                    return;
                }
                case "dream-defender" -> {
                    event.setCancelled(true);
                    consumeHeld(player, event.getHand());
                    Location at = event.getClickedBlock() != null
                            ? event.getClickedBlock().getLocation()
                                    .add(0.5, 1, 0.5)
                            : player.getLocation();
                    spawnDefender(match, player, member, at, false);
                    return;
                }
                case "tower" -> {
                    // Placed through BlockPlace; air click does
                    // nothing (the chest must be placed).
                    if (event.getAction() == Action.RIGHT_CLICK_AIR)
                        event.setCancelled(true);
                    return;
                }
                default -> { }
            }
        }
        if ((event.getAction() == Action.RIGHT_CLICK_AIR
                || event.getAction() == Action.RIGHT_CLICK_BLOCK)
                && event.getItem() != null
                && event.getItem().getType() == Material.FIRE_CHARGE
                && activeAlive(player)) {
            event.setCancelled(true);
            consumeHeld(player, event.getHand());
            Fireball fireball = player.launchProjectile(Fireball.class);
            fireball.setYield(1.5f);
            fireball.setIsIncendiary(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        String action = event.getRightClicked()
                .getPersistentDataContainer().get(npcKey(),
                        PersistentDataType.STRING);
        if (action == null) return;
        event.setCancelled(true);
        if (action.equals("shop")) shop.openShop(player);
        else if (action.equals("upgrades")) shop.openUpgrades(player);
    }

    /**
     * Inventories a match player may open: own inventory, the
     * virtual team/ender chests, the team selector and the
     * shop/upgrades menus. Everything else (real chests, villager
     * trade, furnaces...) stays blocked. The shop holder was
     * missing here, which cancelled the Java shop/upgrades chest
     * the villager click had just opened; Bedrock forms never hit
     * this guard, so only Java broke.
     */
    static boolean inventoryAllowed(InventoryHolder holder,
                                    String typeName) {
        if (holder instanceof ChestHolder
                || holder instanceof TeamHolder
                || BedwarsShop.isMenuHolder(holder))
            return true;
        return "PLAYER".equals(typeName)
                || "CRAFTING".equals(typeName);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (!byPlayer.containsKey(player.getUniqueId())) return;
        InventoryHolder holder = event.getInventory().getHolder();
        if (inventoryAllowed(holder,
                event.getInventory().getType().name()))
            return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member != null && member.spectator) {
            event.setCancelled(true);
            return;
        }
        if (event.getInventory().getHolder() instanceof TeamHolder) {
            event.setCancelled(true);
            int slot = event.getRawSlot();
            player.closeInventory();
            chooseTeam(player, slot);
            return;
        }
        // Permanent kit cannot be stored, moved out or duplicated.
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        boolean chest = event.getInventory().getHolder()
                instanceof ChestHolder;
        // Any click involving permanent kit while a virtual chest
        // is open is refused (shift-click/number-key included).
        if (chest && (isPermanent(current) || isPermanent(cursor)))
            event.setCancelled(true);
        if (!chest && event.getSlotType()
                == org.bukkit.event.inventory.InventoryType.SlotType
                        .ARMOR)
            event.setCancelled(true);
        if (event.getClick().name().contains("NUMBER_KEY")
                && isPermanent(current))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && byPlayer.containsKey(player.getUniqueId())
                && event.getInventory().getHolder()
                        instanceof ChestHolder
                && isPermanent(event.getOldCursor()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (!byPlayer.containsKey(player.getUniqueId())) return;
        if (!activeAlive(player)
                || isPermanent(event.getItemDrop().getItemStack()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player
                && byPlayer.containsKey(player.getUniqueId())
                && !activeAlive(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Match match = byPlayer.get(player.getUniqueId());
        if (match == null || event.getTo() == null) return;
        Member member = match.members.get(player.getUniqueId());
        if (member == null) return;
        Location to = event.getTo();
        if (match.state == State.WAITING
                || match.state == State.COUNTDOWN) {
            Location waiting = location(match.world,
                    match.def.waitingPoint());
            if (to.getY() < waiting.getY() - 8
                    || to.distanceSquared(waiting) > 900)
                player.teleport(waiting);
            return;
        }
        if (member.spectator) {
            Location center = location(match.world,
                    match.def.spectatorPoint());
            if (to.distanceSquared(center) > 40000)
                player.teleport(center);
            return;
        }
        if (match.state == State.RUNNING && member.alive
                && to.getY() <= match.def.yKillHeight())
            player.setHealth(0);
    }

    // ---- shop specials / dragon (original behaviour) ----

    private NamespacedKey defenderKey() {
        return new NamespacedKey(context.plugin(),
                "minigames_defender");
    }

    private NamespacedKey dragonKey() {
        return new NamespacedKey(context.plugin(),
                "minigames_dragon");
    }

    private int parseDefenderTeam(String value) {
        try {
            return Integer.parseInt(value.split(":")[0]);
        } catch (Exception ex) {
            return -1;
        }
    }

    private UUID parseDefenderOwner(String value) {
        try {
            return UUID.fromString(value.split(":")[1]);
        } catch (Exception ex) {
            return null;
        }
    }

    private void cancelTask(Object task) {
        try {
            if (task instanceof org.bukkit.scheduler.BukkitTask bt)
                bt.cancel();
            else if (task instanceof io.papermc.paper.threadedregions
                    .scheduler.ScheduledTask st)
                st.cancel();
        } catch (Throwable ignored) { }
    }

    private Object laterTicks(long ticks, Runnable task) {
        try {
            return Bukkit.getGlobalRegionScheduler().runDelayed(
                    context.plugin(), scheduled -> task.run(), ticks);
        } catch (Throwable ignored) {
            return Bukkit.getScheduler().runTaskLater(
                    context.plugin(), task, ticks);
        }
    }

    private Object everyTick(Runnable task) {
        try {
            return Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                    context.plugin(), scheduled -> task.run(), 1, 1);
        } catch (Throwable ignored) {
            return Bukkit.getScheduler().runTaskTimer(
                    context.plugin(), task, 1, 1);
        }
    }

    /** Bedbug: silverfish on snowball impact (shop.yml values). */
    @EventHandler(priority = EventPriority.HIGH)
    public void onProjectileHit(ProjectileHitEvent event) {
        String kind = event.getEntity().getPersistentDataContainer()
                .get(specialKey(), PersistentDataType.STRING);
        if (kind == null || !kind.startsWith("bedbug:")) return;
        String[] parts = kind.split(":");
        int teamIndex;
        UUID owner;
        try {
            teamIndex = Integer.parseInt(parts[1]);
            owner = UUID.fromString(parts[2]);
        } catch (Exception ex) {
            return;
        }
        Player player = Bukkit.getPlayer(owner);
        Match match = player == null ? null
                : byPlayer.get(owner);
        if (match == null || match.state != State.RUNNING) return;
        Member member = match.members.get(owner);
        if (member == null) return;
        Location at = event.getEntity().getLocation();
        spawnDefender(match, player, member, at, true);
    }

    private void spawnDefender(Match match, Player owner,
                               Member member, Location at,
                               boolean bedbug) {
        if (match.world == null) return;
        LivingEntity defender = bedbug
                ? match.world.spawn(at, Silverfish.class)
                : match.world.spawn(at, IronGolem.class);
        double health = bedbug ? 8 : 100;
        var maxHealth = defender.getAttribute(
                Attribute.MAX_HEALTH);
        if (maxHealth != null) maxHealth.setBaseValue(health);
        defender.setHealth(health);
        var speed = defender.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) speed.setBaseValue(0.25);
        if (bedbug) {
            var damage = defender.getAttribute(
                    Attribute.ATTACK_DAMAGE);
            if (damage != null) damage.setBaseValue(4);
        }
        if (defender instanceof IronGolem golem)
            golem.setPlayerCreated(false);
        defender.setRemoveWhenFarAway(false);
        defender.getPersistentDataContainer().set(defenderKey(),
                PersistentDataType.STRING,
                member.team + ":" + owner.getUniqueId());
        match.defenders.add(defender);
        retargetDefender(match, defender, member.team);
        long despawnTicks = (bedbug ? 15 : 240) * 20L;
        laterTicks(despawnTicks, () -> {
            if (defender.isValid()) defender.remove();
            match.defenders.remove(defender);
        });
        // Keep hunting the nearest living enemy.
        Object[] task = new Object[1];
        task[0] = everyTick(() -> {
            if (!defender.isValid()
                    || match.state != State.RUNNING) {
                cancelTask(task[0]);
                return;
            }
            if (match.elapsed % 1 == 0)
                retargetDefender(match, defender, member.team);
        });
        match.bridgeTasks.add(task[0]);
    }

    private void retargetDefender(Match match, LivingEntity defender,
                                  int teamIndex) {
        if (!(defender instanceof org.bukkit.entity.Mob mob)) return;
        Player nearest = null;
        double best = Double.MAX_VALUE;
        for (Member member : match.members.values()) {
            if (member.team == teamIndex || !member.alive
                    || member.spectator || member.disconnected)
                continue;
            Player enemy = Bukkit.getPlayer(member.id);
            if (enemy == null || enemy.getWorld() != match.world)
                continue;
            double distance = enemy.getLocation()
                    .distanceSquared(defender.getLocation());
            if (distance < best) {
                best = distance;
                nearest = enemy;
            }
        }
        mob.setTarget(nearest);
    }

    /** Defenders/dragons never target their own team. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityTarget(EntityTargetEvent event) {
        if (!(event.getTarget() instanceof Player target)) return;
        String defender = event.getEntity()
                .getPersistentDataContainer().get(defenderKey(),
                        PersistentDataType.STRING);
        if (defender != null) {
            Member member = memberOf(target);
            if (member == null
                    || member.team == parseDefenderTeam(defender))
                event.setCancelled(true);
            return;
        }
        String dragon = event.getEntity()
                .getPersistentDataContainer().get(dragonKey(),
                        PersistentDataType.STRING);
        if (dragon != null) {
            Member member = memberOf(target);
            try {
                if (member == null || member.team
                        == Integer.parseInt(dragon))
                    event.setCancelled(true);
            } catch (NumberFormatException ignored) { }
        }
    }

    /** Bridge egg: team wool trail under the egg (EggBridgeTask). */
    private void startBridge(Match match, Player player,
                             Member member, Egg egg) {
        Team team = match.teams.get(member.team);
        Object[] task = new Object[1];
        task[0] = everyTick(() -> {
            if (egg.isDead() || !egg.isValid()
                    || match.state != State.RUNNING
                    || !player.isOnline()
                    || byPlayer.get(player.getUniqueId()) != match
                    || egg.getLocation().distanceSquared(
                            player.getLocation()) > 27 * 27
                    || player.getLocation().getY()
                            - egg.getLocation().getY() > 9) {
                cancelTask(task[0]);
                match.bridgeTasks.remove(task[0]);
                return;
            }
            if (egg.getLocation().distanceSquared(
                    player.getLocation()) <= 16)
                return;
            Location at = egg.getLocation();
            int[][] offsets = {{0, -2, 0}, {-1, -2, 0}, {0, -2, -1}};
            for (int[] offset : offsets) {
                Block block = match.world.getBlockAt(
                        at.getBlockX() + offset[0],
                        at.getBlockY() + offset[1],
                        at.getBlockZ() + offset[2]);
                if (block.getType().isAir()
                        && block.getY() <= match.def.maxBuildY()
                        && block.getY() > match.def.yKillHeight()
                        && !tooCloseToFixture(match, block)) {
                    block.setType(team.def.wool(), false);
                    match.placed.add(Pos.of(block).key());
                }
            }
        });
        match.bridgeTasks.add(task[0]);
    }

    /** Pop-up tower: TowerNorth layout, 2 blocks per tick. */
    private void buildTower(Match match, Player player,
                            Member member, Location base) {
        Team team = match.teams.get(member.team);
        BlockFace facing = facingFromYaw(player.getLocation()
                .getYaw());
        int[] index = {0};
        Object[] task = new Object[1];
        task[0] = everyTick(() -> {
            if (match.state != State.RUNNING
                    || index[0] >= TowerLayout.NORTH.length) {
                cancelTask(task[0]);
                match.bridgeTasks.remove(task[0]);
                return;
            }
            for (int placed = 0; placed < 2
                    && index[0] < TowerLayout.NORTH.length;
                    placed++, index[0]++) {
                int[] rel = TowerLayout.NORTH[index[0]];
                int[] rotated = TowerLayout.rotate(rel[0], rel[2],
                        facing);
                Block block = match.world.getBlockAt(
                        base.getBlockX() + rotated[0],
                        base.getBlockY() + rel[1],
                        base.getBlockZ() + rotated[1]);
                if (!block.getType().isAir()
                        || block.getY() > match.def.maxBuildY()
                        || tooCloseToFixture(match, block))
                    continue;
                if (rel[3] == 1) {
                    block.setType(Material.LADDER, false);
                    if (block.getBlockData() instanceof
                            org.bukkit.block.data.Directional ladder) {
                        ladder.setFacing(facing);
                        block.setBlockData(ladder, false);
                    }
                } else {
                    block.setType(team.def.wool(), false);
                }
                match.placed.add(Pos.of(block).key());
            }
        });
        match.bridgeTasks.add(task[0]);
    }

    /** Magic milk: 60s trap immunity after drinking. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (!"magic-milk".equals(specialKind(event.getItem())))
            return;
        Member member = memberOf(player);
        if (member == null) return;
        member.magicMilkUntil = System.currentTimeMillis() + 60_000;
        player.sendMessage(lang.tr("bedwars.magic-milk-active"));
    }

    /** Sudden death dragons + dragon-upgrade extra per team. */
    private void spawnDragons(Match match) {
        if (match.world == null) return;
        announce(match, "bedwars.dragon-spawned");
        Location center = location(match.world,
                match.def.spectatorPoint()).add(0, 25, 0);
        for (int i = 0; i < match.teams.size(); i++) {
            Team team = match.teams.get(i);
            if (aliveCount(match, team) == 0) continue;
            int count = 1 + upgradeLevel(team,
                    BedwarsShop.Upgrade.DRAGON);
            for (int dragon = 0; dragon < count; dragon++) {
                Location at = center.clone().add(
                        (i - match.teams.size() / 2.0) * 8,
                        dragon * 6, (dragon % 2) * 8);
                EnderDragon spawned = match.world.spawn(at,
                        EnderDragon.class);
                spawned.setRemoveWhenFarAway(false);
                spawned.getPersistentDataContainer().set(dragonKey(),
                        PersistentDataType.STRING,
                        Integer.toString(i));
                match.dragons.add(spawned);
            }
        }
    }
}
