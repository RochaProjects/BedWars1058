package com.andrei1058.bedwars;

import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Applies gamerules using names that work across server versions.
 *
 * <p>Modern servers (1.13+) expose {@code org.bukkit.GameRule} constants whose
 * registry names changed over time (e.g. {@code doDaylightCycle} became
 * {@code advance_time} in 26.3). The Bukkit constants keep a stable Java name,
 * so we resolve the constant reflectively and call {@code World#setGameRule},
 * falling back to the legacy {@code setGameRuleValue} string API on old builds
 * where {@code GameRule} does not exist.</p>
 */
public final class GameRuleCompat {

    private GameRuleCompat() {
    }

    /**
     * Sets a gamerule by its legacy camelCase name (for example
     * {@code "doDaylightCycle"} or {@code "randomTickSpeed"}). The value may be a
     * {@link Boolean}, {@link Number} or {@link String}; strings are parsed
     * according to the gamerule's declared type.
     *
     * @return true when the rule was applied
     */
    public static boolean set(World world, String legacyName, Object value) {
        if (world == null || legacyName == null || legacyName.isBlank() || value == null) {
            return false;
        }
        if (setViaGameRuleConstant(world, legacyName, value)) {
            return true;
        }
        return world.setGameRuleValue(legacyName, String.valueOf(value));
    }

    private static boolean setViaGameRuleConstant(World world, String legacyName, Object value) {
        try {
            Class<?> gameRuleType = Class.forName("org.bukkit.GameRule", false, World.class.getClassLoader());
            String constantName = toConstantName(legacyName);
            Field field = gameRuleType.getField(constantName);
            Object rule = field.get(null);
            if (rule == null) {
                return false;
            }
            Class<?> valueType = ruleType(rule);
            Object parsed = parseValue(valueType, value);
            if (parsed == null) {
                return false;
            }
            Method setter = World.class.getMethod("setGameRule", gameRuleType, Object.class);
            return Boolean.TRUE.equals(setter.invoke(world, rule, parsed));
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return false;
        }
    }

    private static String toConstantName(String legacyName) {
        StringBuilder out = new StringBuilder(legacyName.length() + 4);
        for (int i = 0; i < legacyName.length(); i++) {
            char c = legacyName.charAt(i);
            if (Character.isUpperCase(c) && i > 0) {
                out.append('_');
            }
            out.append(Character.toUpperCase(c));
        }
        return out.toString();
    }

    private static Class<?> ruleType(Object rule) {
        try {
            Method getType = rule.getClass().getMethod("getType");
            Object type = getType.invoke(rule);
            return type instanceof Class ? (Class<?>) type : Object.class;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return Object.class;
        }
    }

    private static Object parseValue(Class<?> type, Object value) {
        if (Boolean.class.equals(type) || boolean.class.equals(type)) {
            if (value instanceof Boolean) return value;
            if (value instanceof Number) return ((Number) value).intValue() != 0;
            if (value instanceof String) {
                String text = (String) value;
                if ("true".equalsIgnoreCase(text)) return Boolean.TRUE;
                if ("false".equalsIgnoreCase(text)) return Boolean.FALSE;
            }
            return null;
        }
        if (Integer.class.equals(type) || int.class.equals(type)) {
            if (value instanceof Number) return ((Number) value).intValue();
            if (value instanceof String) {
                try {
                    return Integer.valueOf(((String) value).trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }
        return value;
    }
}
