package rocha.minigames;

import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * Random arena choice for a group entry (Solo/Duplas/Trios menu,
 * NPC selector, command): the draw is uniform over the group's
 * arenas that can take the player right now (world ready, waiting
 * or counting down, with a free slot), never the first arena in
 * config order. A full/busy/unavailable map is simply out of the
 * draw, so the other map takes the player; when none is eligible
 * the caller queues with an honest message. A map picked by name
 * (Mapas menu) does not go through here and stays exact.
 */
final class ArenaPicker {

    /** One arena as the draw sees it; {@code joinable} is the
     *  engine's live verdict (world/state/capacity). */
    record Candidate(String arenaId, String group, boolean joinable) {
    }

    private ArenaPicker() {
    }

    /** Eligible arenas: joinable, and of {@code group} when a group
     *  was asked (null/blank group = any arena). */
    static List<Candidate> eligible(List<Candidate> candidates,
                                    String group) {
        String wanted = group == null || group.isBlank()
                ? null : BedwarsEngine.groupKey(group);
        return candidates.stream()
                .filter(Candidate::joinable)
                .filter(candidate -> wanted == null
                        || BedwarsEngine.groupKey(candidate.group())
                                .equals(wanted))
                .toList();
    }

    /** Uniform draw over the eligible arenas; empty when none. */
    static Optional<Candidate> pick(List<Candidate> candidates,
                                    String group,
                                    RandomGenerator random) {
        List<Candidate> pool = eligible(candidates, group);
        if (pool.isEmpty()) return Optional.empty();
        return Optional.of(pool.get(random.nextInt(pool.size())));
    }
}
