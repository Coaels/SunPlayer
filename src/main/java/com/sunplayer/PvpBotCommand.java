package com.sunplayer;

import net.minecraft.world.level.GameType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ProxiedCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * <pre>
 * /pvpbot             generate pvpbot_1 (difficulty 1, easy) where the sender stands
 * /pvpbot &lt;1-4&gt;       same, with that difficulty
 * /pvpbot &lt;1-4&gt; --noely   never use an elytra, even if the owner's gear has one
 * /pvpbot kill        delete every bot the sender created
 * </pre>
 *
 * <p>{@code --noely} may be written before or after the difficulty; with no difficulty it
 * applies to the default one.
 *
 * <p>The name is not typed by the player: bots are numbered {@code pvpbot_1}, {@code pvpbot_2}, …
 * one past the highest number that already exists, and the configured prefix makes them
 * {@code Bot_pvpbot_1} on the server. That way two players never collide and a bot stays
 * identifiable in {@code /sunplayer list} after its owner forgot what they called it.
 *
 * <p>Behaviour is the old PVP fake, with one difference: a bot that dies stays dead. It drops
 * nothing, is removed from the world and from {@code fake-players.yml}, and the next
 * {@code /pvpbot} gets a new number.
 */
public final class PvpBotCommand implements CommandExecutor, TabCompleter {

    /** Same node as the rest of the fake-player commands: bots are a normal player feature. */
    private static final String PERM_USE = "sunplayer.use";

    private static final List<String> OPTIONS = List.of("1", "2", "3", "4", "kill");

    /** The one flag {@code /pvpbot} understands: no elytra, whatever the owner is carrying. */
    private static final String FLAG_NO_ELYTRA = "--noely";

    /** Tab-completable flags, offered on every argument position that is not the first. */
    private static final List<String> FLAGS = List.of(FLAG_NO_ELYTRA);

    /** `/pvpbot` with no argument: the easiest difficulty, so one command is enough to get a fight. */
    private static final PvpMode.Difficulty DEFAULT = PvpMode.Difficulty.EASY;

    private final SunPlayerPlugin plugin;
    private final FakePlayerManager manager;

    public PvpBotCommand(SunPlayerPlugin plugin, FakePlayerManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String[] args) {
        if (!sender.hasPermission(PERM_USE)) {
            Messages.send(sender, "pvpbot-no-permission");
            return true;
        }
        String first = args.length == 0 ? "" : args[0].trim();
        if (first.equalsIgnoreCase("kill")) {
            killOwn(sender);
            return true;
        }
        // Everything that is not a flag and not "kill" is the difficulty, at most once.
        String difficultyArg = null;
        boolean noElytra = false;
        for (String raw : args) {
            String arg = raw == null ? "" : raw.trim();
            if (arg.isEmpty()) {
                continue;
            }
            if (arg.equalsIgnoreCase(FLAG_NO_ELYTRA)) {
                noElytra = true;
                continue;
            }
            if (arg.startsWith("--")) {
                Messages.send(sender, "pvpbot-unknown-option", arg);
                Messages.send(sender, "pvpbot-usage");
                return true;
            }
            if (difficultyArg != null) {
                Messages.send(sender, "pvpbot-difficulty-twice", difficultyArg, arg);
                Messages.send(sender, "pvpbot-usage-short");
                return true;
            }
            difficultyArg = arg;
        }
        PvpMode.Difficulty difficulty;
        try {
            difficulty = difficultyArg == null || difficultyArg.isBlank()
                    ? DEFAULT : PvpMode.Difficulty.parse(difficultyArg);
        } catch (IllegalArgumentException e) {
            Messages.send(sender, "pvpbot-difficulty-invalid");
            Messages.send(sender, "pvpbot-usage-full");
            return true;
        }
        spawn(sender, difficulty, noElytra);
        return true;
    }

    // ------------------------------------------------------------------- spawn

    private void spawn(CommandSender sender, PvpMode.Difficulty difficulty, boolean noElytra) {
        Player player = resolvePlayer(sender);
        FakePlayerManager.Owner owner = FakePlayerManager.ownerOf(sender);
        if (player == null || owner == null) {
            // The bot has to know who to chase; the console has no position and no owner.
            Messages.send(sender, "pvpbot-player-only");
            return;
        }
        if (this.manager.count() >= this.manager.maxFakePlayers()) {
            Messages.send(sender, "pvpbot-limit-reached", this.manager.capacityText());
            Messages.send(sender, "pvpbot-limit-hint");
            return;
        }

        // Reserve before the asynchronous part: two commands in the same tick would otherwise both
        // pick the same number. The reservation is released inside createPvpBotAsync.
        String name = this.manager.reservePvpBotName();
        if (name == null) {
            Messages.send(sender, "pvpbot-name-full", this.manager.prefix());
            return;
        }
        String profile = this.manager.profileName(name);
        if (Bukkit.getPlayerExact(profile) != null) {
            this.manager.releasePvpBotName(name);
            Messages.send(sender, "pvpbot-name-online", profile);
            return;
        }
        int online = Bukkit.getOnlinePlayers().size();
        int slots = Bukkit.getMaxPlayers();
        if (slots > 0 && online >= slots) {
            Messages.send(sender, "pvpbot-slots-full", online, slots);
        }

        Location loc = player.getLocation();
        GameType gameType = FakePlayerManager.gameTypeOf(player);
        Messages.send(sender, "pvpbot-creating", name, difficulty.display(),
                noElytra ? Messages.raw("pvpbot-creating-noely") : "");
        this.manager.createPvpBotAsync(sender, name, loc, gameType, difficulty, noElytra, () -> {
            if (!this.manager.isOnlineFake(name)) {
                Messages.send(sender, "pvpbot-create-failed");
                return;
            }
            Messages.send(sender, "pvpbot-created", name, profile, player.getName());
            if (noElytra) {
                Messages.send(sender, "pvpbot-noely-note");
            }
            Messages.send(sender, "pvpbot-death-note");
        });
    }

    // -------------------------------------------------------------------- kill

    /** {@code /pvpbot kill}: removes the sender's bots, online or saved, and their save entries. */
    private void killOwn(CommandSender sender) {
        FakePlayerManager.Owner owner = FakePlayerManager.ownerOf(sender);
        if (owner == null) {
            Messages.send(sender, "pvpbot-kill-console");
            return;
        }
        List<String> bots = this.manager.pvpBotsOf(owner);
        if (bots.isEmpty()) {
            Messages.send(sender, "pvpbot-kill-empty");
            return;
        }
        int removed = 0;
        for (String name : bots) {
            if (killOne(name)) {
                removed++;
            }
        }
        Messages.send(sender, "pvpbot-kill-result", removed,
                removed < bots.size() ? Messages.raw("pvpbot-kill-missing", bots.size() - removed) : "",
                String.join(", ", bots));
    }

    /**
     * Deletes one bot for good.
     *
     * <p>An online bot goes through {@link FakePlayerManager#remove}; a saved-only one has no entity
     * left, so its store entry is dropped directly — exactly what {@code /sunplayer <name> kill}
     * does in that state.
     */
    private boolean killOne(String name) {
        if (this.manager.remove(name, true, null, false)) {
            return true;
        }
        return this.manager.forgetPersisted(name);
    }

    // ---------------------------------------------------------------- helpers

    /** The player behind the sender, unwrapping {@code /execute as <player> run ...}. */
    private static Player resolvePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        if (sender instanceof ProxiedCommandSender proxied && proxied.getCallee() instanceof Player player) {
            return player;
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String[] args) {
        try {
            if (args == null || args.length == 0 || args.length > 3
                    || !sender.hasPermission(PERM_USE)) {
                return List.of();
            }
            String typed = args[args.length - 1] == null ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if (args.length == 1) {
                for (String option : OPTIONS) {
                    if (option.startsWith(typed)) {
                        out.add(option);
                    }
                }
                // "/pvpbot --n" works: the flag is allowed without a difficulty.
                if (!typed.startsWith("-") || typed.isEmpty()) {
                    for (String flag : FLAGS) {
                        if (flag.startsWith(typed)) {
                            out.add(flag);
                        }
                    }
                }
            } else {
                // Later positions only offer the flags that were not typed yet.
                for (String flag : FLAGS) {
                    boolean used = false;
                    for (int i = 0; i < args.length - 1; i++) {
                        if (flag.equalsIgnoreCase(args[i])) {
                            used = true;
                            break;
                        }
                    }
                    if (!used && flag.startsWith(typed)) {
                        out.add(flag);
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            // Same rule as /sunplayer: a completer never throws at the player.
            return List.of();
        }
    }
}
