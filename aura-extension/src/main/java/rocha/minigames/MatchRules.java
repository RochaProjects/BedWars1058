package rocha.minigames;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure match rules shared by BedWars classic and duel, kept free of
 * Bukkit state so the whole match cycle (team balancing, bed /
 * elimination, winner, invite answer, shop payment) is unit-tested
 * without a server. The engines only apply what these rules decide.
 */
final class MatchRules {
    private MatchRules() {}

    // ---- teams ----

    /**
     * Least-filled team with a free slot; ties keep arena order.
     * Returns -1 when every team is full.
     */
    static int pickTeam(List<Integer> teamSizes, int maxInTeam) {
        int best = -1;
        for (int i = 0; i < teamSizes.size(); i++) {
            if (teamSizes.get(i) >= Math.max(1, maxInTeam)) continue;
            if (best < 0 || teamSizes.get(i) < teamSizes.get(best))
                best = i;
        }
        return best;
    }

    /** A team is in the match while it has a living member. */
    record TeamState(boolean bedAlive, int aliveMembers) {
        boolean inMatch() {
            return aliveMembers > 0;
        }
    }

    /**
     * Winner once at most one team still has living members.
     * Returns the team index, -1 for a draw (nobody left) and
     * -2 while the match must go on.
     */
    static int winner(List<TeamState> teams) {
        int alive = -1;
        int count = 0;
        for (int i = 0; i < teams.size(); i++)
            if (teams.get(i).inMatch()) {
                alive = i;
                count++;
            }
        if (count > 1) return -2;
        return count == 1 ? alive : -1;
    }

    /**
     * Timeout winner: bed still standing first, then more living
     * members; an exact tie is a draw (-1).
     */
    static int timeoutWinner(List<TeamState> teams) {
        List<Integer> ranked = new ArrayList<>();
        for (int i = 0; i < teams.size(); i++)
            if (teams.get(i).inMatch()) ranked.add(i);
        if (ranked.isEmpty()) return -1;
        ranked.sort(Comparator
                .comparing((Integer i) -> !teams.get(i).bedAlive())
                .thenComparing(i -> -teams.get(i).aliveMembers()));
        if (ranked.size() > 1) {
            TeamState first = teams.get(ranked.get(0));
            TeamState second = teams.get(ranked.get(1));
            if (first.bedAlive() == second.bedAlive()
                    && first.aliveMembers() == second.aliveMembers())
                return -1;
        }
        return ranked.get(0);
    }

    /** Death outcome: respawn while the bed stands, else spectator. */
    enum DeathOutcome { RESPAWN, ELIMINATED }

    static DeathOutcome deathOutcome(boolean bedAlive) {
        return bedAlive ? DeathOutcome.RESPAWN
                : DeathOutcome.ELIMINATED;
    }

    // ---- duel invites ----

    enum InviteAnswer { ACCEPTED, DECLINED, EXPIRED, NONE }

    /**
     * One pending invite per target. Closing the invite screen is a
     * decline (the caller maps close -&gt; decline), an answer after
     * the expiry is EXPIRED and never starts a duel.
     */
    static final class Invites {
        record Invite(UUID challenger, UUID target, long expiresAt,
                      String kitMode) {}

        private final Map<UUID, Invite> byTarget =
                new java.util.HashMap<>();

        /** False when the target already has a pending invite. */
        boolean send(UUID challenger, UUID target, long now,
                     long ttlMillis) {
            return send(challenger, target, now, ttlMillis, null);
        }

        boolean send(UUID challenger, UUID target, long now,
                     long ttlMillis, String kitMode) {
            prune(now);
            if (challenger.equals(target)) return false;
            if (byTarget.containsKey(target)) return false;
            byTarget.put(target, new Invite(challenger, target,
                    now + Math.max(1, ttlMillis), kitMode));
            return true;
        }

        InviteAnswer answer(UUID target, boolean accept, long now) {
            Invite invite = byTarget.remove(target);
            if (invite == null) return InviteAnswer.NONE;
            if (now > invite.expiresAt()) return InviteAnswer.EXPIRED;
            return accept ? InviteAnswer.ACCEPTED
                    : InviteAnswer.DECLINED;
        }

        Invite peek(UUID target, long now) {
            prune(now);
            return byTarget.get(target);
        }

        /** Drops invites from/to a player who left or disconnected. */
        List<Invite> dropInvolving(UUID playerId) {
            List<Invite> dropped = new ArrayList<>();
            byTarget.values().removeIf(invite -> {
                boolean involved = invite.challenger().equals(playerId)
                        || invite.target().equals(playerId);
                if (involved) dropped.add(invite);
                return involved;
            });
            return dropped;
        }

        private void prune(long now) {
            byTarget.values().removeIf(
                    invite -> now > invite.expiresAt());
        }
    }

    // ---- shop payment ----

    enum Currency { IRON, GOLD, DIAMOND, EMERALD }

    /**
     * How many of a currency the buyer holds and what a purchase
     * leaves behind. Payment is exact-count only: a purchase the
     * buyer cannot fully pay for changes nothing (no partial take,
     * which is where shop duplication/loss bugs live).
     */
    static boolean canPay(int held, int price) {
        return price >= 0 && held >= price;
    }

    /** Generator interval after forge/tier upgrades, never below 1s. */
    static int generatorIntervalSeconds(int baseSeconds, int tier) {
        int interval = Math.max(1, baseSeconds);
        for (int i = 0; i < Math.max(0, tier); i++)
            interval = Math.max(1, (interval * 3) / 4);
        return interval;
    }

    /** Idempotency keys: one match/duel pays each player once. */
    static String bedwarsWinKey(String matchId, UUID playerId) {
        return "bedwars-win:" + matchId + ":" + playerId;
    }

    static String bedwarsBedKey(String matchId, UUID playerId,
                                String teamId) {
        return "bedwars-bed:" + matchId + ":" + playerId + ":"
                + teamId;
    }

    static String bedwarsKillKey(String matchId, UUID victimId,
                                 int victimDeathCount) {
        return "bedwars-kill:" + matchId + ":" + victimId + ":"
                + victimDeathCount;
    }

    static String bedwarsFinalKillKey(String matchId, UUID victimId) {
        return "bedwars-final-kill:" + matchId + ":" + victimId;
    }

    static String duelWinKey(String duelId, UUID playerId) {
        return "duel-win:" + duelId + ":" + playerId;
    }
}
