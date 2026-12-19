package rocha.minigames;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Extension-owned translations: lang/pt-BR.yml and lang/en-US.yml in
 * the jar, server language decides, fallback active -> pt-BR -> en-US
 * -> key, {token} replacements and & color codes. Same contract as
 * the other Lite extensions; the host context has no tr().
 */
public final class MinigamesLang {
    private final ExtensionContext context;
    private final Map<String, YamlConfiguration> cache =
            new ConcurrentHashMap<>();

    public MinigamesLang(ExtensionContext context) {
        this.context = context;
    }

    public boolean portuguese() {
        return !"en-US".equals(activeLanguage());
    }

    public String activeLanguage() {
        return normalize(context.activeLanguage());
    }

    static String normalize(String language) {
        if (language == null || language.isBlank()) return "pt-BR";
        String upper = language.trim().replace('_', '-')
                .toUpperCase(Locale.ROOT);
        return upper.startsWith("EN") ? "en-US" : "pt-BR";
    }

    public String tr(String key, String... replacements) {
        String value = lookup(load(activeLanguage()), key);
        if (value == null) value = lookup(load("pt-BR"), key);
        if (value == null) value = lookup(load("en-US"), key);
        if (value == null) value = key;
        return color(replace(value, replacements));
    }

    /** Raw (uncolored) value in one language, for sidebar PT+EN pairs. */
    public String raw(String language, String key, String... replacements) {
        String value = lookup(load(normalize(language)), key);
        if (value == null) value = lookup(load("pt-BR"), key);
        return replace(value == null ? key : value, replacements);
    }

    public List<String> rawList(String language, String key,
                                String... replacements) {
        YamlConfiguration config = load(normalize(language));
        List<String> lines = config == null
                ? List.of() : config.getStringList(key);
        if (lines.isEmpty()) {
            YamlConfiguration fallback = load("pt-BR");
            lines = fallback == null
                    ? List.of() : fallback.getStringList(key);
        }
        return lines.stream()
                .map(line -> replace(line, replacements)).toList();
    }

    private String replace(String value, String... replacements) {
        if (replacements != null) {
            for (int i = 0; i + 1 < replacements.length; i += 2) {
                String token = replacements[i] == null
                        ? "" : replacements[i];
                String replacement = replacements[i + 1] == null
                        ? "" : replacements[i + 1];
                value = value.replace("{" + token + "}", replacement);
            }
        }
        return value;
    }

    static String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value);
    }

    /** Plain text for Bedrock form buttons (no color codes). */
    static String plain(String value) {
        return ChatColor.stripColor(color(value == null ? "" : value));
    }

    private String lookup(YamlConfiguration config, String key) {
        return config == null || key == null || key.isBlank()
                ? null : config.getString(key);
    }

    private YamlConfiguration load(String language) {
        return cache.computeIfAbsent(language, lang -> {
            String path = "lang/" + lang + ".yml";
            try (InputStream in = getClass().getClassLoader()
                    .getResourceAsStream(path)) {
                if (in == null) {
                    context.logger().warning(
                            "Idioma nao encontrado no jar: " + path);
                    return new YamlConfiguration();
                }
                try (InputStreamReader reader = new InputStreamReader(
                        in, StandardCharsets.UTF_8)) {
                    return YamlConfiguration.loadConfiguration(reader);
                }
            } catch (Exception ex) {
                context.logger().warning("Falha ao carregar idioma '"
                        + lang + "': " + ex.getMessage());
                return new YamlConfiguration();
            }
        });
    }
}
