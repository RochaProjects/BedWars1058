package rocha.minigames;

import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * World rules restored from the reference engine instead of
 * reinvented per-match logic:
 *
 * <ul>
 *   <li>Profile worlds (RochaMinigamesModule
 *       .applyProfileGamerules): announceAdvancements,
 *       doDaylightCycle and doWeatherCycle off, time frozen at
 *       6000, storm/thunder cleared. This is what keeps a match
 *       world saved at night from staying night forever.</li>
 *   <li>lobby2 (HungerWeatherSpawn lobby rules, config defaults
 *       all "disable"): doMobSpawning, doDaylightCycle and
 *       doFireTick off, randomTickSpeed 0, time 1000.</li>
 *   <li>BedWars arena (ArenaConfig game-rules defaults, applied
 *       by Arena.init from the arena yml): the seven rules in
 *       {@link #ARENA_DEFAULT_RULES}; an owner's arena yml list
 *       replaces the defaults and wins over every layer below,
 *       including an explicit doMobSpawning.</li>
 *   <li>minigames FFA/duel world (FfaMinigamesModule):
 *       doImmediateRespawn on, so death never parks the player
 *       on the respawn screen inside a match.</li>
 * </ul>
 *
 * <p>Natural mob spawning is off in every profile world: lobby2
 * had it as a gamerule and arena worlds blocked it in
 * HungerWeatherSpawn.onCreatureSpawn (kept as a listener in
 * MinigameService for non-CUSTOM spawns); the gamerule is the
 * same rule stated once for the whole profile, applied before
 * the arena layer so an owner's arena yml can still turn it
 * back on. Custom spawns (shop NPCs, defenders, dragons) are
 * not natural spawning and keep working.
 */
final class WorldRules {
    enum Kind { PROFILE, LOBBY, ARENA, MINIGAMES }

    record Rule(String name, String value) {}

    static final List<Rule> PROFILE_RULES = List.of(
            new Rule("announceAdvancements", "false"),
            new Rule("doDaylightCycle", "false"),
            new Rule("doWeatherCycle", "false"));

    static final List<Rule> LOBBY_RULES = List.of(
            new Rule("doMobSpawning", "false"),
            new Rule("doDaylightCycle", "false"),
            new Rule("doFireTick", "false"),
            new Rule("randomTickSpeed", "0"));

    static final List<Rule> MINIGAMES_RULES = List.of(
            new Rule("doImmediateRespawn", "true"));

    /** ArenaConfig defaults, in the reference order. */
    static final List<Rule> ARENA_DEFAULT_RULES = List.of(
            new Rule("doDaylightCycle", "false"),
            new Rule("announceAdvancements", "false"),
            new Rule("doInsomnia", "false"),
            new Rule("doImmediateRespawn", "true"),
            new Rule("doWeatherCycle", "false"),
            new Rule("doFireTick", "false"),
            new Rule("randomTickSpeed", "0"));

    private static final Rule NO_MOB_SPAWNING =
            new Rule("doMobSpawning", "false");

    private WorldRules() {}

    /**
     * Effective rules for a world kind, profile layer first and
     * the specific layer last so it wins on conflict. For an
     * arena, {@code arenaRules} is the raw {@code game-rules}
     * list of its yml ("name:value"); absent/empty falls back
     * to the ArenaConfig defaults, like the reference config
     * manager seeding them.
     */
    static List<Rule> rulesFor(Kind kind, List<String> arenaRules) {
        Map<String, Rule> merged = new LinkedHashMap<>();
        for (Rule rule : PROFILE_RULES) merged.put(rule.name(), rule);
        merged.put(NO_MOB_SPAWNING.name(), NO_MOB_SPAWNING);
        List<Rule> specific = switch (kind) {
            case PROFILE -> List.of();
            case LOBBY -> LOBBY_RULES;
            case MINIGAMES -> MINIGAMES_RULES;
            case ARENA -> {
                List<Rule> parsed = parse(arenaRules);
                yield parsed.isEmpty() ? ARENA_DEFAULT_RULES : parsed;
            }
        };
        for (Rule rule : specific) merged.put(rule.name(), rule);
        return List.copyOf(merged.values());
    }

    /** Frozen time of day: lobby2 1000, other profile worlds 6000. */
    static long timeFor(Kind kind) {
        return kind == Kind.LOBBY ? 1000L : 6000L;
    }

    /** Parses "name:value" entries; malformed ones are skipped. */
    static List<Rule> parse(List<String> raw) {
        List<Rule> rules = new ArrayList<>();
        if (raw != null)
            for (String entry : raw) {
                if (entry == null) continue;
                int colon = entry.indexOf(':');
                if (colon <= 0 || colon == entry.length() - 1)
                    continue;
                String name = entry.substring(0, colon).trim();
                String value = entry.substring(colon + 1).trim();
                if (!name.isBlank() && !value.isBlank())
                    rules.add(new Rule(name, value));
            }
        return List.copyOf(rules);
    }

    /**
     * Applies the rules, frozen time and clear weather to a
     * loaded profile world. Returns the rule names that could
     * not be applied (empty = all applied).
     */
    static List<String> apply(World world, Kind kind,
                              List<String> arenaRules,
                              Logger logger) {
        List<String> failed = new ArrayList<>();
        if (world == null) return failed;
        for (Rule rule : rulesFor(kind, arenaRules))
            if (!set(world, rule.name(), rule.value()))
                failed.add(rule.name());
        world.setTime(timeFor(kind));
        world.setStorm(false);
        world.setThundering(false);
        if (!failed.isEmpty() && logger != null)
            logger.warning("[mundos] gamerules nao aplicadas em "
                    + world.getName() + ": " + failed
                    + " (game rules not applied).");
        return failed;
    }

    /**
     * Sets one gamerule by legacy camelCase name, resolving the
     * stable {@code org.bukkit.GameRule} constant reflectively
     * (registry names changed across versions, e.g.
     * doDaylightCycle became advance_time) with the legacy
     * string API as fallback. Same approach as the reference
     * GameRuleCompat.
     */
    static boolean set(World world, String legacyName,
                       String value) {
        if (world == null || legacyName == null
                || legacyName.isBlank() || value == null)
            return false;
        if (setViaConstant(world, legacyName, value)) return true;
        try {
            return world.setGameRuleValue(legacyName, value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean setViaConstant(World world,
                                          String legacyName,
                                          String value) {
        try {
            Class<?> gameRuleType = Class.forName(
                    "org.bukkit.GameRule", false,
                    World.class.getClassLoader());
            Field field = gameRuleType.getField(
                    constantName(legacyName));
            Object rule = field.get(null);
            if (rule == null) return false;
            Object parsed = parseValue(ruleType(rule), value);
            if (parsed == null) return false;
            Method setter = World.class.getMethod("setGameRule",
                    gameRuleType, Object.class);
            return Boolean.TRUE.equals(
                    setter.invoke(world, rule, parsed));
        } catch (ReflectiveOperationException
                | RuntimeException ex) {
            return false;
        }
    }

    /** "doDaylightCycle" -> "DO_DAYLIGHT_CYCLE". */
    static String constantName(String legacyName) {
        String name = legacyName.trim();
        if (name.contains("_"))
            return name.toUpperCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder(name.length() + 4);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isUpperCase(c) && i > 0) out.append('_');
            out.append(Character.toUpperCase(c));
        }
        return out.toString();
    }

    private static Class<?> ruleType(Object rule) {
        try {
            Object type = rule.getClass().getMethod("getType")
                    .invoke(rule);
            return type instanceof Class<?> clazz
                    ? clazz : Object.class;
        } catch (ReflectiveOperationException ex) {
            return Object.class;
        }
    }

    private static Object parseValue(Class<?> type, String value) {
        if (Boolean.class.equals(type) || boolean.class.equals(type)) {
            if ("true".equalsIgnoreCase(value)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(value)) return Boolean.FALSE;
            return null;
        }
        if (Integer.class.equals(type) || int.class.equals(type)) {
            try {
                return Integer.valueOf(value.trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return value;
    }
}
