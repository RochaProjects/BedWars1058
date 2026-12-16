package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.function.Predicate;

/**
 * Registra o ultimo modo/fila anunciado no chat do lobby. O {@code /entrar}
 * sem argumentos usa esse registro para colocar o jogador na mesma fila,
 * sem precisar digitar {@code /entrar <modo>}.
 */
final class QueueTracker {
    static final String KIND_BEDWARS = "bedwars";
    static final String KIND_FFA = "ffa";
    static final String KIND_DUEL = "duel";

    private volatile Snapshot last;
    private volatile Predicate<Player> extraAudience = player -> false;

    /** Apenas registra a fila, sem anunciar (o chamador ja anunciou). */
    void record(String kind, String modeId, String arenaId, String label) {
        if (kind == null || label == null) return;
        last = new Snapshot(kind, modeId, arenaId, label);
    }

    /** Registra a fila e anuncia no chat do lobby. */
    void joined(Player player, String kind, String modeId, String arenaId, String label) {
        if (player == null) return;
        Snapshot snapshot = new Snapshot(kind, modeId, arenaId, label);
        record(kind, modeId, arenaId, label);
        announce(player, snapshot);
    }

    Snapshot snapshot() {
        return last;
    }

    /** Audiência extra para anúncios (ex.: jogadores do overworld/global). */
    void setExtraAudience(Predicate<Player> audience) {
        this.extraAudience = audience == null ? player -> false : audience;
    }

    private void announce(Player player, Snapshot snapshot) {
        World lobby = Bukkit.getWorld(BedWars.config.getLobbyWorldName());
        if (lobby == null) return;
        String command = joinCommand(snapshot);
        Component message = Component.text("§7[Minigames] §e" + player.getName()
                + " §7entrou na fila de §f" + snapshot.label)
                .append(Component.text(command == null ? "" : " §8[§aEntrar§8]")
                        .clickEvent(command == null ? null : ClickEvent.runCommand(command)));
        for (Player online : lobby.getPlayers()) {
            ((Audience) online).sendMessage(message);
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (lobby.equals(online.getWorld())) continue;
            if (extraAudience.test(online)) {
                ((Audience) online).sendMessage(message);
            }
        }
    }

    /** Comando que coloca o jogador na mesma fila anunciada, ou null. */
    static String joinCommand(Snapshot snapshot) {
        if (snapshot == null) return null;
        switch (snapshot.kind) {
            case KIND_BEDWARS:
                return snapshot.arenaId == null ? null
                        : "/rmg join bedwars " + snapshot.arenaId;
            case KIND_FFA:
                if (snapshot.modeId == null) return null;
                return snapshot.arenaId == null
                        ? "/rmg joinmode " + snapshot.modeId
                        : "/rmg join " + snapshot.modeId + " " + snapshot.arenaId;
            case KIND_DUEL:
                return snapshot.modeId == null ? null
                        : "/entrar duelo_" + snapshot.modeId;
            default:
                return null;
        }
    }

    static final class Snapshot {
        final String kind;
        final String modeId;
        final String arenaId;
        final String label;

        Snapshot(String kind, String modeId, String arenaId, String label) {
            this.kind = kind;
            this.modeId = modeId;
            this.arenaId = arenaId;
            this.label = label;
        }
    }
}
