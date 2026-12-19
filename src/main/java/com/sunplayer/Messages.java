package com.sunplayer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every player-facing message, read from {@code message.yml}.
 *
 * <p>The values are plain strings with {@code &} colour codes and positional placeholders
 * ({@code {0}}, {@code {1}}, …). The bundled resource is the built-in default set: a key missing
 * from the server's file falls back to it, and a broken file never takes the messages down with
 * it. {@code /sunplayer reload} reads the file again; nothing else has to be reloaded.
 */
public final class Messages {

    private static final String DEFAULT_PREFIX = "&6[SunPlayer] &r";

    private static volatile String prefix = DEFAULT_PREFIX;
    private static volatile Map<String, String> messages = Map.of();

    private Messages() {
    }

    /** (Re)loads {@code message.yml}, creating it from the bundled resource when it is missing. */
    public static synchronized void load(SunPlayerPlugin plugin) {
        try {
            File file = new File(plugin.getDataFolder(), "message.yml");
            if (!file.isFile()) {
                plugin.saveResource("message.yml", false);
            }
            YamlConfiguration builtin = bundled(plugin);
            YamlConfiguration user = YamlConfiguration.loadConfiguration(file);

            Map<String, String> merged = new LinkedHashMap<>();
            if (builtin != null) {
                collect(merged, builtin);
            }
            collect(merged, user);
            messages = merged;

            String fallback = builtin == null ? DEFAULT_PREFIX : builtin.getString("prefix", DEFAULT_PREFIX);
            String value = user.getString("prefix", fallback);
            prefix = value == null ? "" : value;
        } catch (Throwable t) {
            plugin.getLogger().warning("message.yml 读取失败，继续使用内置文案: " + t);
        }
    }

    private static YamlConfiguration bundled(SunPlayerPlugin plugin) {
        try (InputStream in = plugin.getResource("message.yml")) {
            if (in == null) {
                return null;
            }
            return YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void collect(Map<String, String> into, YamlConfiguration yaml) {
        var section = yaml.getConfigurationSection("messages");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            String value = section.getString(key);
            if (value != null) {
                into.put(key, value);
            }
        }
    }

    /** Sends a prefixed, colour-translated message. */
    public static void send(CommandSender sender, String key, Object... args) {
        if (sender != null) {
            sender.sendMessage(render(key, args));
        }
    }

    /** A prefixed, colour-translated component (for callers that need a Component). */
    public static Component render(String key, Object... args) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(prefix + raw(key, args));
    }

    /** The message without the prefix, with placeholders filled in (colours still as {@code &}). */
    public static String raw(String key, Object... args) {
        String template = messages.get(key);
        if (template == null) {
            template = key;
        }
        String out = template;
        for (int i = 0; i < args.length; i++) {
            out = out.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return out;
    }

    /** The current prefix, colour-translated, for callers that build their own line. */
    public static String prefix() {
        return LegacyComponentSerializer.legacyAmpersand()
                .serialize(LegacyComponentSerializer.legacyAmpersand().deserialize(prefix));
    }
}
