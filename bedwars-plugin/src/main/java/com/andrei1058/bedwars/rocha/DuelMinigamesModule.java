package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.events.player.PlayerJoinArenaEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class DuelMinigamesModule implements Listener, AutoCloseable {
    private static final long INVITE_TTL_TICKS = 20L * 20L; // 20 segundos

    private final JavaPlugin plugin;
    private final FfaMinigamesModule ffa;
    private final QueueTracker queueTracker;
    private final List<String> arenaIds = new ArrayList<>();
    private final Map<String, Deque<UUID>> queues = new LinkedHashMap<>();
    private final Map<UUID, DuelSession> players = new LinkedHashMap<>();
    private final Set<UUID> pendingRespawn = new java.util.HashSet<>();
    private final Map<UUID, FfaMinigamesModule.PlayerSnapshot> lastSnapshots = new HashMap<>();
    private final Map<UUID, DuelInvite> outgoingInvites = new LinkedHashMap<>();
    private final Map<UUID, UUID> incomingInviteByTarget = new LinkedHashMap<>();
    private final Map<UUID, BukkitTask> inviteTasks = new HashMap<>();
    private final List<Command> modeCommands = new ArrayList<>();
    private boolean enabled;

    DuelMinigamesModule(JavaPlugin plugin, FfaMinigamesModule ffa, QueueTracker queueTracker) {
        this.plugin = plugin;
        this.ffa = ffa;
        this.queueTracker = queueTracker;
    }

    void enable() {
        loadConfiguration();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        registerModeCommands();
        enabled = true;
    }

    /** True se o jogador esta dentro de uma sessao de duelo ativa. */
    boolean inDuel(UUID id) {
        return players.containsKey(id);
    }

    @Override
    public void close() {
        enabled = false;
        for (DuelSession session : new ArrayList<>(new java.util.HashSet<>(players.values()))) {
            endSession(session, null, null, false);
        }
        queues.clear();
        pendingRespawn.clear();
        lastSnapshots.clear();
        clearAllInvites();
        unregisterModeCommands();
    }

    boolean isEnabled() {
        return enabled;
    }

    boolean isInDuel(UUID playerId) {
        return players.containsKey(playerId);
    }

    int queuedCount(String modeId) {
        Deque<UUID> queue = queues.get(FfaMinigamesModule.normalize(modeId));
        return queue == null ? 0 : queue.size();
    }

    boolean leaveAny(Player player, boolean sendMessage) {
        DuelSession session = players.get(player.getUniqueId());
        if (session != null) {
            UUID winner = opponentOf(session, player.getUniqueId());
            endSession(session, winner, "§e" + player.getName() + " saiu do duelo.", false);
            return true;
        }
        if (leaveQueue(player.getUniqueId())) {
            if (sendMessage) player.sendMessage("§aVocê saiu da fila de duelo.");
            return true;
        }
        return false;
    }

    /** Removes the player from every duel queue. Returns true when they were queued. */
    boolean leaveQueue(UUID playerId) {
        boolean removed = false;
        for (Deque<UUID> queue : queues.values()) {
            removed |= queue.remove(playerId);
        }
        return removed;
    }

    void leaveForBedWars(Player player) {
        DuelSession session = players.get(player.getUniqueId());
        if (session == null) return;
        UUID winner = opponentOf(session, player.getUniqueId());
        endSession(session, winner, null, false);
    }

    void joinQueue(Player player, String modeId) {
        if (!enabled) {
            player.sendMessage("§cO modo de duelo está desativado.");
            return;
        }
        FfaMinigamesModule.MiniMode mode = ffa.getMode(modeId);
        if (mode == null) {
            player.sendMessage("§cModo inválido.");
            return;
        }
        if (!ffa.hasKit(mode.id())) {
            player.sendMessage("§cO modo §e" + mode.display() + " §cnão possui kit configurado.");
            return;
        }
        UUID id = player.getUniqueId();
        if (players.containsKey(id)) {
            player.sendMessage("§cVocê já está em um duelo.");
            return;
        }
        if (ffa.isActive(id) || ffa.isInSetup(id)) {
            player.sendMessage("§cSaia do minigame atual com §e/rmg sair §cantes de entrar na fila de duelo.");
            return;
        }
        IArena bedWarsArena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        if (bedWarsArena != null) {
            player.sendMessage("§cSaia da partida de BedWars antes de entrar na fila de duelo.");
            return;
        }
        String key = FfaMinigamesModule.normalize(mode.id());
        Deque<UUID> queue = queues.computeIfAbsent(key, k -> new ArrayDeque<>());
        if (queue.contains(id)) {
            player.sendMessage("§eVocê já está na fila de duelo do modo §6" + mode.display() + "§e.");
            return;
        }
        // A player can only wait in one duel queue at a time.
        for (Map.Entry<String, Deque<UUID>> entry : queues.entrySet()) {
            if (!entry.getKey().equals(key)) entry.getValue().remove(id);
        }
        queue.addLast(id);
        player.sendMessage("§aVocê entrou na fila de duelo do modo §6" + mode.display()
                + "§a. §7(" + queue.size() + " na fila)");
        if (queueTracker != null) {
            queueTracker.joined(player, QueueTracker.KIND_DUEL, mode.id(), null,
                    "Duelo 1v1 " + mode.display());
        }
        player.sendMessage("§7Para desafiar alguem use §e/" + mode.id() + " duelo <jogador>§7.");
    }

    /**
     * A fila nao pareia mais automaticamente: ela marca quem esta "procurando
     * duelo". O pareamento acontece somente por desafio direto
     * (/<modo> duelo <jogador>) com aceite do alvo.
     */

    private boolean isEligibleForDuel(UUID id) {
        Player player = Bukkit.getPlayer(id);
        if (player == null || !player.isOnline()) return false;
        if (players.containsKey(id) || ffa.isActive(id) || ffa.isInSetup(id)) return false;
        return BedWars.getAPI().getArenaUtil().getArenaByPlayer(player) == null;
    }

    private boolean isQueuedFor(UUID id, String modeId) {
        Deque<UUID> queue = queues.get(FfaMinigamesModule.normalize(modeId));
        return queue != null && queue.contains(id);
    }

    /**
     * Desafio direto: o desafiante precisa estar na fila do modo; o alvo pode
     * ser qualquer jogador elegivel (online, sem partida). O convite expira
     * em 20 segundos.
     */
    void challenge(Player challenger, String modeId, String targetName) {
        FfaMinigamesModule.MiniMode mode = ffa.getMode(modeId);
        if (mode == null) {
            challenger.sendMessage("§cModo de duelo inválido.");
            return;
        }
        if (!ffa.hasKit(mode.id())) {
            challenger.sendMessage("§cO modo §e" + mode.display() + " §cnão possui kit configurado.");
            return;
        }
        UUID challengerId = challenger.getUniqueId();
        if (!isQueuedFor(challengerId, mode.id())) {
            joinQueue(challenger, mode.id());
        }
        if (!isEligibleForDuel(challengerId)) {
            challenger.sendMessage("§cVocê não pode desafiar agora.");
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            challenger.sendMessage("§cJogador não encontrado: §e" + targetName);
            return;
        }
        UUID targetId = target.getUniqueId();
        if (targetId.equals(challengerId)) {
            challenger.sendMessage("§cVocê não pode duelar consigo mesmo.");
            return;
        }
        if (!isEligibleForDuel(targetId)) {
            challenger.sendMessage("§c" + target.getName() + " não pode duelar agora.");
            return;
        }

        // Um desafio por vez por desafiante e por alvo.
        cancelInvite(outgoingInvites.remove(challengerId));
        UUID previousChallenger = incomingInviteByTarget.remove(targetId);
        if (previousChallenger != null) {
            cancelInvite(outgoingInvites.remove(previousChallenger));
        }

        DuelInvite invite = new DuelInvite(mode.id(), challengerId, targetId);
        outgoingInvites.put(challengerId, invite);
        incomingInviteByTarget.put(targetId, challengerId);
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> expireInvite(invite), INVITE_TTL_TICKS);
        inviteTasks.put(challengerId, task);

        challenger.sendMessage("§aConvite de duelo §6" + mode.display() + " §aenviado para §e"
                + target.getName() + "§a. Expira em 20s.");
        net.kyori.adventure.text.Component accept = net.kyori.adventure.text.Component.text("§a[Aceitar]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/aceitar"));
        net.kyori.adventure.text.Component decline = net.kyori.adventure.text.Component.text("§c[Recusar]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/recusar"));
        ((net.kyori.adventure.audience.Audience) target).sendMessage(net.kyori.adventure.text.Component.text(
                "§e" + challenger.getName() + " §7te desafiou para §6Duelo - " + mode.display() + " §8» ")
                .append(accept).append(net.kyori.adventure.text.Component.text(" ")).append(decline)
                .append(net.kyori.adventure.text.Component.text(" §8(/aceitar ou /recusar, 20s)")));
    }

    /** /aceitar: aceita o convite pendente do jogador. */
    void acceptInvite(Player player) {
        UUID targetId = player.getUniqueId();
        UUID challengerId = incomingInviteByTarget.get(targetId);
        DuelInvite invite = challengerId == null ? null : outgoingInvites.get(challengerId);
        if (invite == null || !invite.targetId.equals(targetId)) {
            player.sendMessage("§cVocê não tem convite de duelo pendente.");
            return;
        }
        clearInvite(invite);

        Player challenger = Bukkit.getPlayer(invite.challengerId);
        if (challenger == null || !isEligibleForDuel(invite.challengerId)
                || !isEligibleForDuel(targetId)) {
            player.sendMessage("§cO desafio não pôde ser concluído.");
            if (challenger != null) challenger.sendMessage("§cSeu desafio expirou: oponente indisponível.");
            return;
        }

        FfaMinigamesModule.MiniMode mode = ffa.getMode(invite.modeId);
        String arenaId = freeArenaId();
        if (mode == null || arenaId == null) {
            player.sendMessage("§cNão há arena de duelo disponível no momento.");
            challenger.sendMessage("§cNão há arena de duelo disponível no momento.");
            return;
        }

        // Se o alvo esta fora do perfil (ex.: survival), leva ao lobby primeiro
        // para o WorldProfileManager trocar o inventario com seguranca.
        RochaMinigamesModule rocha = BedWars.plugin == null ? null : BedWars.plugin.getRochaMinigamesModule();
        if (rocha != null && !rocha.isInProfileWorld(player)) {
            Location lobby = ffa.lobbyLocation();
            if (lobby == null || !player.teleport(lobby)) {
                player.sendMessage("§cNão foi possível te levar ao lobby dos Minigames.");
                challenger.sendMessage("§c" + player.getName() + " não pôde ser teleportado.");
                return;
            }
            player.sendMessage("§7Preparando duelo...");
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Player challengerNow = Bukkit.getPlayer(invite.challengerId);
                Player targetNow = Bukkit.getPlayer(targetId);
                if (challengerNow == null || targetNow == null
                        || !isEligibleForDuel(invite.challengerId) || !isEligibleForDuel(targetId)) return;
                leaveQueue(invite.challengerId);
                leaveQueue(targetId);
                startMatch(mode, arenaId, challengerNow, targetNow);
            }, 20L);
            return;
        }

        leaveQueue(invite.challengerId);
        leaveQueue(targetId);
        startMatch(mode, arenaId, challenger, player);
    }

    /** /recusar: recusa o convite pendente do jogador. */
    void declineInvite(Player player) {
        UUID targetId = player.getUniqueId();
        UUID challengerId = incomingInviteByTarget.get(targetId);
        DuelInvite invite = challengerId == null ? null : outgoingInvites.get(challengerId);
        if (invite == null || !invite.targetId.equals(targetId)) {
            player.sendMessage("§cVocê não tem convite de duelo pendente.");
            return;
        }
        clearInvite(invite);
        Player challenger = Bukkit.getPlayer(invite.challengerId);
        if (challenger != null) {
            challenger.sendMessage("§e" + player.getName() + " recusou seu desafio de duelo.");
        }
        player.sendMessage("§aConvite de duelo recusado.");
    }

    private void expireInvite(DuelInvite invite) {
        if (!outgoingInvites.containsKey(invite.challengerId)) return;
        clearInvite(invite);
        Player challenger = Bukkit.getPlayer(invite.challengerId);
        Player target = Bukkit.getPlayer(invite.targetId);
        if (challenger != null) challenger.sendMessage("§cSeu convite de duelo expirou.");
        if (target != null) target.sendMessage("§cO convite de duelo de §e"
                + (challenger == null ? "alguém" : challenger.getName()) + " §c expirou.");
    }

    private void clearInvite(DuelInvite invite) {
        if (invite == null) return;
        outgoingInvites.remove(invite.challengerId);
        if (invite.challengerId.equals(incomingInviteByTarget.get(invite.targetId))) {
            incomingInviteByTarget.remove(invite.targetId);
        }
        BukkitTask task = inviteTasks.remove(invite.challengerId);
        if (task != null) task.cancel();
    }

    private void cancelInvite(DuelInvite invite) {
        if (invite == null) return;
        Player challenger = Bukkit.getPlayer(invite.challengerId);
        Player target = Bukkit.getPlayer(invite.targetId);
        if (challenger != null) challenger.sendMessage("§eSeu convite de duelo foi substituído.");
        if (target != null) target.sendMessage("§cO convite de duelo anterior foi substituído.");
        clearInvite(invite);
    }

    private void clearAllInvites() {
        for (DuelInvite invite : new ArrayList<>(outgoingInvites.values())) {
            BukkitTask task = inviteTasks.remove(invite.challengerId);
            if (task != null) task.cancel();
        }
        outgoingInvites.clear();
        incomingInviteByTarget.clear();
    }

    /** Cancela convites onde o jogador participa (como desafiante ou alvo). */
    private void cancelInvitesFor(UUID playerId) {
        DuelInvite outgoing = outgoingInvites.get(playerId);
        if (outgoing != null) clearInvite(outgoing);
        UUID challengerId = incomingInviteByTarget.remove(playerId);
        if (challengerId != null) {
            DuelInvite incoming = outgoingInvites.remove(challengerId);
            BukkitTask task = inviteTasks.remove(challengerId);
            if (task != null) task.cancel();
            if (incoming != null) {
                Player challenger = Bukkit.getPlayer(challengerId);
                if (challenger != null) challenger.sendMessage("§cSeu convite de duelo foi cancelado.");
            }
        }
    }

    private String freeArenaId() {
        for (String id : arenaIds) {
            boolean busy = false;
            for (DuelSession session : players.values()) {
                if (session.arenaId().equals(id)) {
                    busy = true;
                    break;
                }
            }
            if (!busy && ffa.getPlayingCount(id) == 0 && ffa.getQueuedCount(id) == 0) return id;
        }
        return null;
    }

    private void startMatch(FfaMinigamesModule.MiniMode mode, String arenaId, Player p1, Player p2) {
        leaveQueue(p1.getUniqueId());
        leaveQueue(p2.getUniqueId());
        FfaMinigamesModule.MiniArena arena = ffa.getArena(arenaId);
        World world = ffa.loadWorld();
        if (arena == null || world == null) {
            p1.sendMessage("§cA arena de duelo não pôde ser carregada.");
            p2.sendMessage("§cA arena de duelo não pôde ser carregada.");
            return;
        }
        int shared = ffa.sharedSpawnCount();
        Location spawn1 = null;
        Location spawn2 = null;
        if (shared > 0) {
            int index = (int) (Math.random() * shared);
            spawn1 = ffa.sharedSpawn(arena, world, index);
            if (spawn1 != null) spawn2 = ffa.mirroredSharedSpawn(arena, world, spawn1);
        }
        if (spawn1 == null || spawn2 == null) {
            p1.sendMessage("§cA arena de duelo não possui spawns configurados.");
            p2.sendMessage("§cA arena de duelo não possui spawns configurados.");
            return;
        }
        DuelSession session = new DuelSession(arenaId, mode.id());
        session.add(p1.getUniqueId(), FfaMinigamesModule.PlayerSnapshot.capture(p1), spawn1);
        session.add(p2.getUniqueId(), FfaMinigamesModule.PlayerSnapshot.capture(p2), spawn2);
        players.put(p1.getUniqueId(), session);
        players.put(p2.getUniqueId(), session);
        p1.teleport(spawn1);
        p2.teleport(spawn2);
        ffa.prepareForFight(p1, mode.id());
        ffa.prepareForFight(p2, mode.id());
        p1.sendMessage("§6⚔ §fDuelo §7- §e" + mode.display() + " §7| §aVocê vs §e" + p2.getName());
        p2.sendMessage("§6⚔ §fDuelo §7- §e" + mode.display() + " §7| §aVocê vs §e" + p1.getName());
    }

    private UUID opponentOf(DuelSession session, UUID id) {
        for (UUID member : session.members()) {
            if (!member.equals(id)) return member;
        }
        return null;
    }

    private void endSession(DuelSession session, UUID winnerId, String message, boolean loserDied) {
        List<UUID> members = new ArrayList<>(session.members());
        Location lobby = ffa.lobbyLocation();
        for (UUID memberId : members) {
            players.remove(memberId);
            Player player = Bukkit.getPlayer(memberId);
            FfaMinigamesModule.PlayerSnapshot snap = session.snapshotOf(memberId);
            if (player == null) {
                if (snap != null) lastSnapshots.put(memberId, snap);
                continue;
            }
            if (memberId.equals(winnerId)) {
                if (lobby != null) player.teleport(lobby);
                if (snap != null) snap.restore(player);
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                player.sendMessage("§a§lVICTÓRIA §7- Você venceu o duelo!");
            } else if (loserDied) {
                pendingRespawn.add(memberId);
                if (snap != null) lastSnapshots.put(memberId, snap);
            } else {
                if (lobby != null) player.teleport(lobby);
                if (snap != null) snap.restore(player);
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                if (message != null) player.sendMessage(message);
            }
        }
        if (message != null) {
            for (UUID memberId : members) {
                Player player = Bukkit.getPlayer(memberId);
                if (player != null && !memberId.equals(winnerId) && !pendingRespawn.contains(memberId)) {
                    player.sendMessage(message);
                }
            }
        }
        if (winnerId != null) {
            UUID loserId = winnerId.equals(members.get(0)) ? members.get(1) : members.get(0);
            Player loser = Bukkit.getPlayer(loserId);
            Player winner = Bukkit.getPlayer(winnerId);
            if (winner != null && loser != null) {
                winner.sendMessage("§7[Duelo] §e" + loser.getName() + " §7foi eliminado.");
            }
        }
    }

    @EventHandler
    public void onDuelRespawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!pendingRespawn.remove(id)) return;
        Location lobby = ffa.lobbyLocation();
        if (lobby != null) event.setRespawnLocation(lobby);
        FfaMinigamesModule.PlayerSnapshot snap = lastSnapshots.remove(id);
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(id);
            if (player == null) return;
            if (snap != null) snap.restore(player);
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            Location target = ffa.lobbyLocation();
            if (target != null) player.teleport(target);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelDeath(PlayerDeathEvent event) {
        UUID id = event.getEntity().getUniqueId();
        DuelSession session = players.get(id);
        if (session == null) return;
        event.setDeathMessage(null);
        event.getDrops().clear();
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        UUID winner = opponentOf(session, id);
        endSession(session, winner, null, true);
    }

    @EventHandler
    public void onDuelQuit(PlayerQuitEvent event) {
        UUID quitId = event.getPlayer().getUniqueId();
        pendingRespawn.remove(quitId);
        lastSnapshots.remove(quitId);
        cancelInvitesFor(quitId);
        leaveQueue(quitId);
        DuelSession session = players.get(quitId);
        if (session == null) return;
        UUID winner = opponentOf(session, event.getPlayer().getUniqueId());
        endSession(session, winner, null, false);
    }

    /** Anyone who joins a BedWars match leaves every duel queue. */
    @EventHandler
    public void onBedWarsJoin(PlayerJoinArenaEvent event) {
        if (event.getPlayer() == null) return;
        UUID playerId = event.getPlayer().getUniqueId();
        cancelInvitesFor(playerId);
        leaveQueue(playerId);
    }

    @EventHandler
    public void onDuelWorldChange(PlayerChangedWorldEvent event) {
        DuelSession session = players.get(event.getPlayer().getUniqueId());
        if (session == null) return;
        FfaMinigamesModule.MiniArena arena = ffa.getArena(session.arenaId());
        World expected = arena == null ? null : ffa.loadWorld();
        if (expected == null || !event.getPlayer().getWorld().equals(expected)) {
            UUID winner = opponentOf(session, event.getPlayer().getUniqueId());
            endSession(session, winner, "§e" + event.getPlayer().getName() + " saiu da arena de duelo.", false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        UUID victim = ((Player) event.getEntity()).getUniqueId();
        UUID damager = event.getDamager() instanceof Player
                ? ((Player) event.getDamager()).getUniqueId() : null;
        DuelSession victimSession = players.get(victim);
        DuelSession damagerSession = damager == null ? null : players.get(damager);
        if (victimSession == null && damagerSession == null) return;
        if (victimSession != null && victimSession == damagerSession) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelBlockBreak(BlockBreakEvent event) {
        if (players.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelBlockPlace(BlockPlaceEvent event) {
        if (players.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelInteract(PlayerInteractEvent event) {
        if (players.containsKey(event.getPlayer().getUniqueId())) {
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDuelMove(PlayerMoveEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        DuelSession session = players.get(id);
        if (session == null) return;
        FfaMinigamesModule.MiniArena arena = ffa.getArena(session.arenaId());
        if (arena == null) return;
        Location to = event.getTo();
        if (to == null) return;
        if (to.getBlockX() < arena.minX() || to.getBlockX() > arena.maxX()
                || to.getBlockZ() < arena.minZ() || to.getBlockZ() > arena.maxZ()
                || to.getBlockY() < arena.minY() - 8 || to.getBlockY() > arena.maxY() + 16) {
            event.setCancelled(true);
            Location spawn = session.spawnOf(id);
            if (spawn != null) event.getPlayer().teleport(spawn);
        }
    }

    private void loadConfiguration() {
        File file = new File(BedWars.getBedWarsDataFolder(), "RochaMinigames/config.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        arenaIds.clear();
        for (Object raw : yml.getList("duel.arenas", List.of("wild_04", "wild_05"))) {
            arenaIds.add(FfaMinigamesModule.normalize(String.valueOf(raw)));
        }
        enabled = !arenaIds.isEmpty();
    }

    /**
     * Registra um comando por modo FFA (/<modo> duelo [jogador]) direto no
     * CommandMap do servidor, ja que os modos vem da configuracao e nao do
     * plugin.yml. A API compilada (spigot-api antiga) nao expoe
     * Bukkit.getCommandMap(), entao o acesso e feito por reflexao — funciona
     * em CraftBukkit e Paper. Tambem registra o alias sem underscore
     * (ex.: macepvp).
     */
    private void registerModeCommands() {
        if (ffa == null) return;
        Object commandMap = serverCommandMap();
        if (commandMap == null) return;
        Map<String, Command> known = knownCommands(commandMap);
        if (known == null) return;
        for (FfaMinigamesModule.MiniMode mode : ffa.getModes()) {
            List<String> names = new ArrayList<>();
            names.add(mode.id());
            String alias = mode.id().replace("_", "");
            if (!alias.equals(mode.id())) names.add(alias);
            for (String name : names) {
                if (known.containsKey(name)) continue;
                ModeCommand command = new ModeCommand(mode.id(), name);
                try {
                    commandMap.getClass().getMethod("register", String.class, Command.class)
                            .invoke(commandMap, "bedwars1058", command);
                    modeCommands.add(command);
                } catch (ReflectiveOperationException ex) {
                    plugin.getLogger().warning("Falha ao registrar comando de duelo /" + name + ": " + ex);
                }
            }
        }
    }

    private void unregisterModeCommands() {
        if (modeCommands.isEmpty()) return;
        Object commandMap = serverCommandMap();
        Map<String, Command> known = commandMap == null ? null : knownCommands(commandMap);
        if (known != null) {
            for (Command command : modeCommands) {
                known.values().removeIf(knownCommand -> knownCommand == command);
            }
        }
        modeCommands.clear();
    }

    private Object serverCommandMap() {
        try {
            return Bukkit.getServer().getClass().getMethod("getCommandMap").invoke(Bukkit.getServer());
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().warning("CommandMap indisponivel; comandos /<modo> duelo nao serao registrados.");
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Command> knownCommands(Object commandMap) {
        try {
            return (Map<String, Command>) commandMap.getClass().getMethod("getKnownCommands").invoke(commandMap);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    private boolean handleModeCommand(CommandSender sender, String label, String modeId, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("§cEste comando só pode ser usado por um jogador.");
            return true;
        }
        Player player = (Player) sender;
        if (args.length == 0) {
            player.sendMessage("§eUso: /" + label + " duelo [jogador] §7- fila de duelo 1v1 deste modo.");
            return true;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        if (action.equals("sair") || action.equals("leave")) {
            if (leaveQueue(player.getUniqueId())) {
                player.sendMessage("§aVocê saiu da fila de duelo.");
            } else {
                player.sendMessage("§cVocê não está na fila de duelo.");
            }
            return true;
        }
        if (!action.equals("duelo") && !action.equals("duel")) {
            player.sendMessage("§eUso: /" + label + " duelo [jogador]");
            return true;
        }
        RochaMinigamesModule rocha = BedWars.plugin == null ? null : BedWars.plugin.getRochaMinigamesModule();
        if (args.length == 1) {
            // Entrar na fila passa pela ponte survival -> lobby2 quando preciso.
            if (rocha != null) {
                rocha.joinQueueFromAnywhere(player, () -> joinQueue(player, modeId));
            } else {
                joinQueue(player, modeId);
            }
            return true;
        }
        if (args.length == 2) {
            if (rocha != null) {
                rocha.joinQueueFromAnywhere(player, () -> challenge(player, modeId, args[1]));
            } else {
                challenge(player, modeId, args[1]);
            }
            return true;
        }
        player.sendMessage("§eUso: /" + label + " duelo [jogador]");
        return true;
    }

    private final class ModeCommand extends Command {
        private final String modeId;

        private ModeCommand(String modeId, String name) {
            super(name);
            this.modeId = modeId;
            setDescription("Fila e desafio de duelo 1v1 no modo " + modeId);
            setUsage("/" + name + " duelo [jogador]");
            setPermission(null);
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            return handleModeCommand(sender, label, modeId, args);
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
            if (args.length == 1) {
                return List.of("duelo", "sair");
            }
            if (args.length == 2 && (args[0].equalsIgnoreCase("duelo") || args[0].equalsIgnoreCase("duel"))) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                List<String> names = new ArrayList<>();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        names.add(online.getName());
                    }
                }
                return names;
            }
            return List.of();
        }
    }

    private static final class DuelInvite {
        private final String modeId;
        private final UUID challengerId;
        private final UUID targetId;

        private DuelInvite(String modeId, UUID challengerId, UUID targetId) {
            this.modeId = modeId;
            this.challengerId = challengerId;
            this.targetId = targetId;
        }
    }

    private static final class DuelSession {
        private final String arenaId;
        private final String modeId;
        private final Map<UUID, DuelSnapshot> members = new LinkedHashMap<>();

        private DuelSession(String arenaId, String modeId) {
            this.arenaId = arenaId;
            this.modeId = modeId;
        }

        private void add(UUID id, FfaMinigamesModule.PlayerSnapshot snapshot, Location spawn) {
            members.put(id, new DuelSnapshot(snapshot, spawn));
        }

        private Set<UUID> members() {
            return members.keySet();
        }

        private String arenaId() {
            return arenaId;
        }

        private String modeId() {
            return modeId;
        }

        private FfaMinigamesModule.PlayerSnapshot snapshotOf(UUID id) {
            DuelSnapshot snap = members.get(id);
            return snap == null ? null : snap.snapshot;
        }

        private Location spawnOf(UUID id) {
            DuelSnapshot snap = members.get(id);
            return snap == null ? null : snap.spawn;
        }
    }

    private static final class DuelSnapshot {
        private final FfaMinigamesModule.PlayerSnapshot snapshot;
        private final Location spawn;

        private DuelSnapshot(FfaMinigamesModule.PlayerSnapshot snapshot, Location spawn) {
            this.snapshot = snapshot;
            this.spawn = spawn;
        }
    }
}
