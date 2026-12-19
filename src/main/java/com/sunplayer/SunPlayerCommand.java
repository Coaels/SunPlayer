package com.sunplayer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

/**
 * <pre>
 * /sunplayer &lt;name&gt;                          create at the sender's position
 * /sunplayer &lt;name&gt; &lt;carpet command...&gt;      run an action on an existing fake player
 * /sunplayer &lt;name&gt; remove|kill              despawn / delete
 * /sunplayer &lt;name&gt; renew                   reset the auto-remove countdown
 * /sunplayer &lt;name&gt; invsee                   open the fake's inventory (chest window)
 * /sunplayer list                             list fake players
 * </pre>
 */
public final class SunPlayerCommand implements CommandExecutor, TabCompleter {

    /** Base permission: create, act on, remove and list fake players. Granted to everyone. */
    private static final String PERM_USE = "sunplayer.use";
    /** NPC mode: the {@code --npcmode} flag family. Operators only by default. */
    private static final String PERM_NPC = "sunplayer.npc";
    /** Viewing / editing a fake's inventory. Owner or admin only in practice. */
    private static final String PERM_INVSEE = "sunplayer.invsee";
    /** Admin node: renew somebody else's fake, and everything else. */
    private static final String PERM_ADMIN = "sunplayer.admin";

    private static final List<String> MANAGE = List.of("remove", "kill");
    private static final List<String> ACTIONS = List.of(
            "use", "attack", "mine", "swing", "drop", "dropstack", "jump", "move", "look", "turn",
            "sneak", "unsneak", "sprint", "unsprint", "stop", "hotbar", "swaphands", "mount", "dismount");
    private static final List<String> NPC_FLAGS = List.of(
            "--npcmode", "--command", "--look", "--look-range", "--cooldown", "--delay",
            "--left", "--right", "--both", "--as-console");
    private static final List<String> TIMED = List.of("once", "continuous", "interval");
    private static final List<String> DIRECTIONS = List.of("forward", "backward", "left", "right");
    private static final List<String> DROP_TARGETS = List.of("mainhand", "offhand", "hotbar");

    private final SunPlayerPlugin plugin;
    private final FakePlayerManager manager;

    public SunPlayerCommand(SunPlayerPlugin plugin, FakePlayerManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        if (!sender.hasPermission(PERM_USE)) {
            Messages.send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            usage(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("list")) {
            list(sender);
            return true;
        }

        // `/sunplayer create <name>` is what most people type first; the canonical form is
        // `/sunplayer <name>`. Accepting both avoids an NPE-ish "no such fake player" answer.
        if (args[0].equalsIgnoreCase("create") && args.length == 2) {
            create(sender, manager.bareName(args[1]));
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            reload(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("revive")) {
            revive(sender);
            return true;
        }

        // Accept both "Steve" and the server-side "Bot_Steve"; commands always work on the bare
        // name, so a user never has to remember the prefix.
        String name = manager.bareName(args[0]);
        if (args.length == 1) {
            create(sender, name);
            return true;
        }

        // `/pvpbot` bots are a separate world: they are created, numbered and deleted by that
        // command only. Letting `/sunplayer` also drive them mixed two lifecycles (and made the
        // "copied gear" of a bot reachable through the normal fake-player tools). Admins keep one
        // escape hatch — deleting a bot someone left behind — and nothing else.
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (manager.isPvpBot(name)) {
            boolean adminCleanup = sender.hasPermission(PERM_ADMIN)
                    && (sub.equals("kill") || sub.equals("remove"));
            if (!adminCleanup) {
                Messages.send(sender, "pvpbot-only-manage", name);
                return true;
            }
        }

        if (args[1].startsWith("--")) {
            createNpc(sender, name, args);
            return true;
        }

        if (sub.equals("renew")) {
            renew(sender, name);
            return true;
        }
        if (sub.equals("skin")) {
            skin(sender, name, args.length >= 3 ? args[2] : null);
            return true;
        }
        if (sub.equals("remove") || sub.equals("kill")) {
            remove(sender, name, sub.equals("kill"));
            return true;
        }

        FakePlayer fake = manager.get(name);
        if (fake == null) {
            // An NPC is a mannequin entity, not a player: it has no action pack at all.
            if (manager.isOnlineNpc(name)) {
                Messages.send(sender, "npc-no-actions", name);
                return true;
            }
            Messages.send(sender, "no-such-fake-create", name);
            return true;
        }
        if (sub.equals("invsee")) {
            invsee(sender, fake);
            return true;
        }
        if (sub.equals("pvpmode") || sub.equals("pvp")) {
            Messages.send(sender, "pvpmode-removed");
            return true;
        }
        action(sender, fake, args);
        return true;
    }

    // ------------------------------------------------------------------ revive

    /**
     * {@code /sunplayer revive}: retries the start-up restore for everything saved but not online.
     *
     * <p>Exists because a revive can fail for reasons outside the plugin — the world was not loaded
     * when the plugin started, a chunk load errored, another plugin removed the entity right after
     * it spawned. Without this the only recovery was restarting the server again.
     */
    private void revive(CommandSender sender) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            Messages.send(sender, "revive-no-permission");
            return;
        }
        int count = this.manager.reviveMissing();
        if (count == 0) {
            Messages.send(sender, "revive-none");
            return;
        }
        Messages.send(sender, "revive-started", count);
    }

    // ------------------------------------------------------------------ reload

    /**
     * {@code /sunplayer reload}: re-reads {@code config.yml} without restarting the server.
     *
     * <p>Everything the plugin reads per-use takes effect immediately (compat switches, view
     * distance of new fakes, debug output, player cap). The auto-remove timer is switched on or off
     * to match the file. The name prefix is the one exception and is called out explicitly.
     */
    private void reload(CommandSender sender) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            Messages.send(sender, "reload-no-permission");
            return;
        }
        long start = System.currentTimeMillis();
        int missing;
        try {
            missing = this.plugin.reload();
        } catch (Throwable t) {
            this.plugin.getLogger().severe("重载配置失败: " + t);
            t.printStackTrace();
            Messages.send(sender, "reload-failed", t);
            return;
        }
        long elapsed = System.currentTimeMillis() - start;
        Messages.send(sender, "reload-done", elapsed);
        String autoRemove = this.manager.autoRemoveEnabled()
                ? Messages.raw("auto-remove-minutes", this.manager.autoRemoveMinutes())
                : Messages.raw("auto-remove-off");
        Messages.send(sender, "reload-summary", this.manager.maxFakePlayers(), autoRemove,
                this.plugin.getConfig().getInt("view-distance", 2));
        if (missing > 0) {
            Messages.send(sender, "reload-missing", missing);
        }
        Messages.send(sender, "reload-prefix-hint");
    }

    // ------------------------------------------------------------------ create

    /**
     * Validates a name the user typed, after the prefix was stripped.
     *
     * <p>Only used by the fake player creation paths: {@code --npcmode} uses
     * {@link #checkNameSyntax} instead and skips the banned-word filter, because NPCs are OP-only
     * staff furniture.
     */
    private boolean checkName(CommandSender sender, String name) {
        if (!checkNameSyntax(sender, name)) {
            return false;
        }
        if (this.plugin.nameFilter().check(name) != NameFilter.OK) {
            // The matched word is NOT echoed back: repeating a slur in chat is exactly what the
            // player is trying to get, and staff see it in the console log anyway.
            Messages.send(sender, "name-banned");
            this.plugin.getLogger().info("拒绝创建假人 " + name + "（主人 " + sender.getName()
                    + "）：名字命中 blocked-names.yml 的敏感词");
            return false;
        }
        return true;
    }

    /**
     * Name syntax only (characters and length), used for both fakes and NPCs.
     *
     * <p>The length rule is the reason this is shared: an NPC is spawned as a mannequin with a
     * custom name, but {@code naming.fake-prefix} is stripped from whatever is typed, so the same
     * bound keeps the two creation paths from disagreeing about what a legal name is.
     */
    private boolean checkNameSyntax(CommandSender sender, String name) {
        int max = this.manager.maxBareNameLength();
        if (!FakePlayerManager.NAME_PATTERN.matcher(name).matches() || name.length() > max) {
            Messages.send(sender, "name-invalid", max, this.manager.prefix());
            return false;
        }
        return true;
    }

    /**
     * Rejects a name that a real player is already using.
     *
     * <p>Because fake players are created with the configured prefix, a real "Steve" and the fake
     * "Bot_Steve" never collide. Only a real player literally called "Bot_Steve" would, and then
     * the fake must not steal the name.
     */
    private boolean checkNotRealPlayer(CommandSender sender, String name) {
        String profile = this.manager.profileName(name);
        if (Bukkit.getPlayerExact(profile) != null) {
            Messages.send(sender, "name-taken-player", profile);
            return true;
        }
        return false;
    }

    private void create(CommandSender sender, String name) {
        if (!checkName(sender, name) || checkNotRealPlayer(sender, name)) {
            return;
        }
        if (manager.isOnlineFake(name)) {
            Messages.send(sender, "fake-exists", name);
            return;
        }
        // A mannequin with this name would be invisible to the player who just created the fake, so
        // refuse the clash. Non-admins are not told what occupies the name.
        if (manager.isNpc(name)) {
            if (manager.isOnlineNpc(name)) {
                Messages.send(sender, "name-is-npc", name);
            } else {
                Messages.send(sender, "name-reserved");
            }
            return;
        }
        if (manager.count() >= manager.maxFakePlayers()) {
            Messages.send(sender, "limit-reached", manager.capacityText());
            Messages.send(sender, "limit-hint");
            return;
        }
        Player player = resolvePlayer(sender);
        if (player == null) {
            Messages.send(sender, "console-no-position");
            return;
        }

        Location loc = player.getLocation();
        // A fake is a real player-list entry: it takes a slot from server.properties' max-players.
        // Saying so here answers "why can't the next real player join?" without a restart.
        int online = Bukkit.getOnlinePlayers().size();
        int slots = Bukkit.getMaxPlayers();
        if (slots > 0 && online >= slots) {
            Messages.send(sender, "slots-full", online, slots);
        }
        manager.createAsync(sender, name, loc, FakePlayerManager.gameTypeOf(player), () -> {
            if (manager.isOnlineFake(name)) {
                Messages.send(sender, "create-success", name, manager.profileName(name));
            }
        });
    }

    /** {@code /sunplayer <name> --npcmode ...}: a fake player that reacts to clicks. */
    private void createNpc(CommandSender sender, String name, String[] args) {
        if (!sender.hasPermission(PERM_NPC)) {
            Messages.send(sender, "npc-no-permission");
            return;
        }
        // NPCs use the syntax check only: they are OP-only, so the public banned-word list does
        // not apply to them.
        if (!checkNameSyntax(sender, name)) {
            return;
        }
        if (manager.get(name) != null || manager.isOnlineNpc(name)) {
            Messages.send(sender, "npc-exists", name);
            return;
        }
        if (manager.isPersisted(name)) {
            Messages.send(sender, "npc-persisted", name);
            return;
        }
        NpcOptions npc;
        try {
            npc = NpcOptions.parse(args, 1);
        } catch (IllegalArgumentException e) {
            Messages.send(sender, "param-error", e.getMessage());
            Messages.send(sender, "npc-example");
            return;
        }
        // NPCs do not count against max-fake-players: they are mannequin entities, take no player
        // slot and never expire, so a few decoration NPCs must not block fake player creation (nor
        // the other way around).
        Player player = resolvePlayer(sender);
        if (player == null) {
            Messages.send(sender, "console-no-position");
            return;
        }

        Location loc = player.getLocation();
        manager.createNpcAsync(sender, name, loc, npc, () -> {
            if (manager.isOnlineNpc(name)) {
                String trigger = npc.onLeft() && npc.onRight()
                        ? Messages.raw("npc-trigger-both")
                        : npc.onLeft() ? Messages.raw("npc-trigger-left") : Messages.raw("npc-trigger-right");
                Messages.send(sender, "npc-create-success", name, npc.commands().size(), trigger,
                        npc.effectiveCooldownMillis());
            }
        });
    }

    // ------------------------------------------------------------------ invsee

    /**
     * {@code /sunplayer <name> invsee}: opens the fake's inventory as a chest window.
     *
     * <p>Owner or {@code sunplayer.admin} only — carrying items out of somebody else's fake is item
     * theft with extra steps. The window itself is {@link InvseeGui}: a private copy, written back
     * slot by slot, so the fake never gets a container of its own (which it cannot drive).
     *
     * <p>Never for a {@code /pvpbot} bot, though: everything a bot carries is a copy of its owner's
     * inventory. Opening that window let the owner pull the copies out, i.e. duplicate their own
     * sword and armour once per bot. The refusal is unconditional (admins too), because there is no
     * legitimate reason to empty a bot's copied gear.
     */
    private void invsee(CommandSender sender, FakePlayer fake) {
        Player viewer = resolvePlayer(sender);
        if (viewer == null) {
            Messages.send(sender, "invsee-console");
            return;
        }
        String bare = this.manager.bareNameOf(fake);
        if (this.manager.isPvpBot(bare)) {
            Messages.send(sender, "invsee-pvpbot-denied");
            return;
        }
        if (!viewer.hasPermission(PERM_INVSEE)) {
            Messages.send(sender, "invsee-no-permission");
            return;
        }
        FakePlayerManager.Owner owner = this.manager.ownerOf(bare);
        boolean allowed = owner == null
                || viewer.hasPermission(PERM_ADMIN)
                || owner.is(viewer);
        if (!allowed) {
            Messages.send(sender, "invsee-not-owner",
                    owner.name() == null ? "" : Messages.raw("owner-name-suffix", owner.name()));
            return;
        }
        if (fake.isRemoved()) {
            Messages.send(sender, "invsee-offline", bare);
            return;
        }
        Messages.send(sender, "invsee-opening", bare);
        this.plugin.invsee().open(viewer, fake);
    }

    // ------------------------------------------------------------------ remove

    private void remove(CommandSender sender, String name, boolean permanent) {
        boolean allowNpc = sender.hasPermission(PERM_NPC);
        // NPCs are decoration placed by admins; a normal player may kill fake players but not them.
        if (!allowNpc && manager.isNpc(name)) {
            Messages.send(sender, "remove-npc-no-permission");
            return;
        }
        boolean npc = manager.isOnlineNpc(name);
        if (manager.get(name) != null || npc) {
            String kind = npc ? " NPC " : "假人 ";
            manager.remove(name, permanent, null, allowNpc);
            Messages.send(sender, permanent ? "remove-deleted" : "remove-removed",
                    Messages.raw(npc ? "remove-kind-npc" : "remove-kind-fake"), name);
            return;
        }
        // Not in `list`: it can still be a leftover entity (a removal task that never ran), a
        // mannequin whose tracking was lost, or just a saved entry. Try the entity first, then the
        // store.
        if (manager.remove(name, permanent, null, allowNpc)) {
            Messages.send(sender, permanent ? "remove-deleted-not-listed" : "remove-removed-not-listed", name);
            return;
        }
        if (permanent) {
            if (manager.forgetPersisted(name)) {
                Messages.send(sender, "remove-deleted-offline", name);
            } else {
                Messages.send(sender, "no-such-fake-list", name);
            }
        } else if (manager.isPersisted(name)) {
            Messages.send(sender, "remove-was-offline", name);
        } else {
            Messages.send(sender, "no-such-fake-list", name);
        }
    }

    // -------------------------------------------------------------------- skin

    /**
     * {@code /sunplayer <name> skin [正版玩家名]}: swaps the fake's skin for another account's.
     *
     * <p>The texture is fetched from Mojang off-thread first; only when that succeeds is the live
     * entity touched, so a typo never leaves the fake wearing a broken skin. Without an argument the
     * override is cleared and the fake goes back to the skin that matches its own name.
     *
     * <p>The choice is written to {@code fake-players.yml}, so it also survives a restart.
     */
    private void skin(CommandSender sender, String name, String skinFrom) {
        if (this.manager.isNpc(name) && !sender.hasPermission(PERM_NPC)) {
            Messages.send(sender, "skin-npc-no-permission");
            return;
        }
        boolean online = this.manager.isOnline(name);
        boolean saved = this.manager.isPersisted(name);
        if (!online && !saved) {
            Messages.send(sender, "no-such-fake", name);
            return;
        }
        // Only the owner or an admin may repaint somebody else's fake.
        FakePlayerManager.Owner owner = this.manager.ownerOf(name);
        boolean allowed = owner == null
                || sender.hasPermission(PERM_ADMIN)
                || (sender instanceof Player player && owner.is(player));
        if (!allowed) {
            Messages.send(sender, "skin-not-owner",
                    owner.name() == null ? "" : Messages.raw("owner-name-suffix", owner.name()));
            return;
        }
        // No argument = back to the fake's own name.
        String target = skinFrom;
        if (target == null || target.isBlank()) {
            target = name;
        }
        if (!FakePlayerManager.NAME_PATTERN.matcher(target).matches() || target.length() > 16) {
            Messages.send(sender, "skin-invalid-name");
            return;
        }
        String requested = target;
        boolean reset = skinFrom == null || skinFrom.isBlank();
        Messages.send(sender, "skin-querying", requested);
        SkinResolver.lookupDetailed(this.plugin, requested, SkinResolver.ATTEMPTS_INTERACTIVE)
                .thenAccept(lookup -> {
            if (lookup.status() == SkinResolver.Status.ERROR) {
                // "Mojang did not answer" is not the same as "no such player"; never claim the latter.
                Messages.send(sender, "skin-query-error", requested);
                return;
            }
            if (lookup.status() != SkinResolver.Status.FOUND || lookup.skin() == null) {
                // A missing account is not an error worth touching the entity for.
                Messages.send(sender, "skin-not-found", requested);
                return;
            }
            SkinResolver.Skin skin = lookup.skin();
            String stored = reset ? null : requested;
            switch (this.manager.applySkin(name, skin, stored)) {
                case OK -> {
                    // Logged as well as answered: the reply goes to whoever typed the command, which
                    // may be a console that nobody is watching.
                    this.plugin.getLogger().info("已把 " + name + " 的皮肤换成 " + requested
                            + (reset ? "（恢复默认）" : "") + "（操作者 " + sender.getName() + "）");
                    Messages.send(sender, "skin-done", name, requested,
                            reset ? Messages.raw("skin-reset-suffix") : "");
                }
                case SAVED_OFFLINE -> Messages.send(sender, "skin-saved-offline", name);
                case UNSUPPORTED -> Messages.send(sender, "skin-failed");
                case NOT_FOUND -> Messages.send(sender, "no-such-fake", name);
            }
        });
    }

    // ------------------------------------------------------------------ renew

    /**
     * {@code /sunplayer <name> renew}: pushes the auto-remove deadline back.
     *
     * <p>Allowed for the fake's owner and for {@code sunplayer.admin}. A fake whose owner is
     * unknown (created from the console, or saved before owners were recorded) may be renewed by
     * anyone, so an ownerless fake can never get stuck counting down.
     */
    private void renew(CommandSender sender, String name) {
        if (!this.manager.autoRemoveEnabled()) {
            Messages.send(sender, "renew-not-enabled-long");
            return;
        }
        if (this.manager.get(name) == null && !this.manager.isPersisted(name)) {
            Messages.send(sender, "no-such-fake", name);
            return;
        }
        FakePlayerManager.Owner owner = this.manager.ownerOf(name);
        boolean allowed = owner == null
                || sender.hasPermission(PERM_ADMIN)
                || (sender instanceof Player player && owner.is(player));
        if (!allowed) {
            Messages.send(sender, "renew-not-owner",
                    owner.name() == null ? "" : Messages.raw("owner-name-suffix", owner.name()));
            return;
        }
        switch (this.manager.renew(name)) {
            case OK -> Messages.send(sender, "renew-ok", name, this.manager.remainingText(name));
            case NPC -> Messages.send(sender, "renew-npc", name);
            case DISABLED -> Messages.send(sender, "renew-not-enabled");
            case NOT_FOUND -> Messages.send(sender, "no-such-fake", name);
        }
    }

    // ------------------------------------------------------------------ actions

    /** Parsed repetition modifier for a Carpet-style action. */
    private record Timed(ActionPack.Mode mode, int interval, int next) {
    }

    private static Timed parseTimed(String[] args, int index) {
        if (index >= args.length) {
            return new Timed(ActionPack.Mode.ONCE, 1, index);
        }
        String token = args[index].toLowerCase(Locale.ROOT);
        return switch (token) {
            case "once" -> new Timed(ActionPack.Mode.ONCE, 1, index + 1);
            case "continuous" -> new Timed(ActionPack.Mode.CONTINUOUS, 1, index + 1);
            case "interval" -> {
                if (index + 1 >= args.length) {
                    throw new IllegalArgumentException("interval 后面要跟一个数字（tick）");
                }
                int ticks = Integer.parseInt(args[index + 1]);
                yield new Timed(ActionPack.Mode.INTERVAL, Math.max(1, ticks), index + 2);
            }
            default -> new Timed(ActionPack.Mode.ONCE, 1, index);
        };
    }

    private void action(CommandSender sender, FakePlayer fake, String[] args) {
        String cmd = args[1].toLowerCase(Locale.ROOT);
        ActionPack pack = fake.actions();
        // A bot's inventory is a copy of its owner's gear. Dropping it, then picking the items up,
        // would duplicate them just like invsee would — so the two transfer commands are refused.
        if ((cmd.equals("drop") || cmd.equals("dropstack"))
                && this.manager.isPvpBot(this.manager.bareNameOf(fake))) {
            Messages.send(sender, "pvpbot-drop-denied");
            return;
        }
        try {
            switch (cmd) {
                case "use" -> {
                    Timed timed = parseTimed(args, 2);
                    pack.use(timed.mode(), timed.interval());
                    Messages.send(sender, "action-use", describe(timed));
                }
                case "attack" -> {
                    Timed timed = parseTimed(args, 2);
                    pack.attack(timed.mode(), timed.interval());
                    Messages.send(sender, "action-attack", describe(timed));
                }
                case "mine" -> {
                    // Mining defaults to continuous: "mine once" would break one block and stop,
                    // which is almost never what someone typing `mine` expects.
                    Timed timed = args.length > 2
                            ? parseTimed(args, 2)
                            : new Timed(ActionPack.Mode.CONTINUOUS, 1, 2);
                    pack.mine(timed.mode(), timed.interval());
                    Messages.send(sender, "action-mine", describe(timed));
                }
                case "swing" -> {
                    Timed timed = parseTimed(args, 2);
                    pack.swing(timed.mode(), timed.interval());
                    Messages.send(sender, "action-swing", describe(timed));
                }
                case "drop" -> dropCommand(sender, fake, args);
                case "dropstack" -> {
                    if (fake.getMainHandItem().isEmpty()) {
                        Messages.send(sender, "action-drop-empty-hand");
                        return;
                    }
                    ItemStack stack = fake.getMainHandItem().copy();
                    fake.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    fake.drop(stack, false);
                    Messages.send(sender, "action-drop-all");
                }
                case "jump" -> {
                    pack.jump();
                    Messages.send(sender, "action-jumped");
                }
                case "move" -> {
                    if (args.length < 3) {
                        Messages.send(sender, "action-move-needs-direction");
                        return;
                    }
                    pack.move(args[2]);
                    Messages.send(sender, "action-moving", args[2]);
                }
                case "look" -> {
                    if (args.length < 4) {
                        Messages.send(sender, "action-look-needs");
                        return;
                    }
                    pack.look(Float.parseFloat(args[2]), Float.parseFloat(args[3]));
                    Messages.send(sender, "action-looked", args[2], args[3]);
                }
                case "turn" -> {
                    pack.turn(args.length >= 3 ? args[2] : "back");
                    Messages.send(sender, "action-turned");
                }
                case "sneak" -> {
                    pack.sneak(true);
                    Messages.send(sender, "action-sneak-on");
                }
                case "unsneak" -> {
                    pack.sneak(false);
                    Messages.send(sender, "action-sneak-off");
                }
                case "sprint" -> {
                    pack.sprint(true);
                    Messages.send(sender, "action-sprint-on");
                }
                case "unsprint" -> {
                    pack.sprint(false);
                    Messages.send(sender, "action-sprint-off");
                }
                case "stop" -> {
                    pack.stop();
                    Messages.send(sender, "action-stop");
                }
                case "hotbar" -> {
                    if (args.length < 3) {
                        Messages.send(sender, "action-hotbar-needs");
                        return;
                    }
                    int slot = Integer.parseInt(args[2]);
                    if (slot < 0 || slot > 8) {
                        Messages.send(sender, "action-hotbar-range");
                        return;
                    }
                    fake.getInventory().setSelectedSlot(slot);
                    Messages.send(sender, "action-hotbar", slot);
                }
                case "swaphands" -> {
                    ItemStack main = fake.getMainHandItem();
                    ItemStack off = fake.getOffhandItem();
                    fake.setItemInHand(InteractionHand.MAIN_HAND, off);
                    fake.setItemInHand(InteractionHand.OFF_HAND, main);
                    Messages.send(sender, "action-swaphands");
                }
                case "mount" -> mount(sender, fake);
                case "dismount" -> {
                    if (fake.isPassenger()) {
                        fake.stopRiding();
                        Messages.send(sender, "action-dismounted");
                    } else {
                        Messages.send(sender, "action-not-riding");
                    }
                }
                default -> Messages.send(sender, "action-unknown", cmd);
            }
        } catch (IllegalArgumentException e) {
            Messages.send(sender, "param-error", e.getMessage());
        }
    }

    private void dropCommand(CommandSender sender, FakePlayer fake, String[] args) {
        Timed timed = parseTimed(args, 2);
        String target = timed.next() < args.length ? args[timed.next()] : "mainhand";
        if (!fake.actions().hasItem(target)) {
            Messages.send(sender, "drop-empty", target);
            return;
        }
        fake.actions().drop(timed.mode(), timed.interval(), target);
        Messages.send(sender, "action-drop", describe(timed), target);
    }

    private void mount(CommandSender sender, FakePlayer fake) {
        Entity nearest = null;
        double best = 9.0;
        for (Entity entity : fake.level().getEntities(fake, fake.getBoundingBox().inflate(3.0), Entity::isPickable)) {
            // Riding something owned by another region is a cross-region write on Folia.
            if (ServerCompat.FOLIA) {
                try {
                    if (!Bukkit.isOwnedByCurrentRegion(entity.getBukkitEntity())) {
                        continue;
                    }
                } catch (Throwable ignored) {
                    continue;
                }
            }
            double distance = entity.distanceToSqr(fake);
            if (distance < best) {
                best = distance;
                nearest = entity;
            }
        }
        if (nearest == null) {
            Messages.send(sender, "mount-none");
            return;
        }
        fake.startRiding(nearest, true, true);
        Messages.send(sender, "mount-ok", nearest.getName().getString());
    }

    private static String describe(Timed timed) {
        return switch (timed.mode()) {
            case ONCE -> "(一次)";
            case CONTINUOUS -> "(持续)";
            case INTERVAL -> "(每 " + timed.interval() + " tick)";
        };
    }

    // ------------------------------------------------------------------- misc

    private void list(CommandSender sender) {
        boolean npcVisible = sender.hasPermission(PERM_NPC);
        List<String> offline = new ArrayList<>();
        for (String name : manager.offlineEntries()) {
            if (npcVisible || !manager.isNpc(name)) {
                offline.add(name);
            }
        }
        int fakes = manager.fakeCount();
        int npcs = npcVisible ? manager.npcCount() : 0;
        if (fakes == 0 && npcs == 0 && offline.isEmpty()) {
            Messages.send(sender, "list-empty", npcVisible ? Messages.raw("list-empty-npc-suffix") : "");
            return;
        }
        if (fakes > 0 || npcs > 0) {
            // Only fakes are compared against the cap; NPCs are decoration entities that occupy
            // neither a player slot nor a fake player budget, so they are listed after the limit.
            Messages.send(sender, "list-header", fakes, manager.maxFakePlayers(),
                    npcs > 0 ? Messages.raw("list-npc-suffix", npcs) : "");
        }
        // Fakes are real PlayerList entries, so they occupy a server slot like anybody else. Saying
        // it here explains the other "limit" admins run into: max-players in server.properties.
        int online = Bukkit.getOnlinePlayers().size();
        int slots = Bukkit.getMaxPlayers();
        if (slots > 0 && online >= slots) {
            Messages.send(sender, "list-slots-full", online, slots);
        }
        for (FakePlayer fake : manager.all()) {
            Location loc = fake.getBukkitEntity().getLocation();
            String bare = manager.bareNameOf(fake);
            boolean bot = this.manager.isPvpBot(bare);
            Component line = Component.text(" - ")
                    .append(Component.text(bot ? "[机器人] " : "[假人] ")
                            .color(bot ? NamedTextColor.RED : NamedTextColor.GRAY))
                    .append(Component.text(bare).color(NamedTextColor.WHITE))
                    .append(Component.text(String.format(" %s %.1f %.1f %.1f",
                            loc.getWorld() == null ? "?" : loc.getWorld().getName(),
                            loc.getX(), loc.getY(), loc.getZ())).color(NamedTextColor.GRAY));
            String remaining = manager.remainingText(bare);
            if (remaining != null) {
                line = line.append(Component.text(" 剩余 " + remaining).color(NamedTextColor.GREEN));
            }
            sender.sendMessage(line);
        }
        for (Npc npc : manager.allNpcs()) {
            if (!npcVisible) {
                break;
            }
            Location loc = npc.anchor();
            Component line = Component.text(" - ")
                    .append(Component.text("[NPC] ").color(NamedTextColor.GOLD))
                    .append(Component.text(npc.name()).color(NamedTextColor.WHITE))
                    .append(Component.text(String.format(" %s %.1f %.1f %.1f",
                            loc.getWorld() == null ? "?" : loc.getWorld().getName(),
                            loc.getX(), loc.getY(), loc.getZ())).color(NamedTextColor.GRAY));
            sender.sendMessage(line);
        }
        if (npcVisible && !manager.allNpcs().isEmpty()) {
            Messages.send(sender, "list-npc-note");
        }
        // Saved but not online: exactly what is missing after a failed (or not yet finished) revive.
        if (!offline.isEmpty()) {
            Messages.send(sender, "list-offline", String.join(", ", offline),
                    sender.hasPermission(PERM_ADMIN) ? Messages.raw("list-offline-admin-hint") : "");
        }
    }

    private void usage(CommandSender sender) {
        Messages.send(sender, "usage-header");
        Messages.send(sender, "usage-create");
        Messages.send(sender, "usage-action");
        Messages.send(sender, "usage-remove");
        Messages.send(sender, "usage-kill");
        Messages.send(sender, "usage-skin");
        Messages.send(sender, "usage-pvpbot");
        Messages.send(sender, "usage-pvpbot-kill");
        Messages.send(sender, "usage-noely");
        Messages.send(sender, "usage-pvpbot-note");
        if (sender.hasPermission(PERM_INVSEE)) {
            Messages.send(sender, "usage-invsee");
        }
        if (manager.autoRemoveEnabled()) {
            Messages.send(sender, "usage-renew", manager.autoRemoveMinutes());
        }
        Messages.send(sender, "usage-list");
        if (sender.hasPermission(PERM_ADMIN)) {
            Messages.send(sender, "usage-revive");
            Messages.send(sender, "usage-reload");
        }
        if (sender.hasPermission(PERM_NPC)) {
            Messages.send(sender, "usage-npc-mode");
            Messages.send(sender, "usage-npc-params");
        }
        Messages.send(sender, "usage-actions");
        Messages.send(sender, "usage-mine-note");
    }

    /**
     * Resolves the player whose position and game mode should be used.
     *
     * <p>Unwraps {@code /execute as <player> run ...}: the proxy is not a Player, but its callee is.
     */
    private static Player resolvePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        if (sender instanceof org.bukkit.command.ProxiedCommandSender proxied
                && proxied.getCallee() instanceof Player player) {
            return player;
        }
        return null;
    }

    /**
     * Context-aware tab completion.
     *
     * <p>The old version keyed everything off "does a fake with this name exist right now", so a
     * fake that had been {@code remove}d (persisted but offline) offered only the {@code --} NPC
     * flags and hid every action, which made {@code move}/{@code jump}/… look like they had
     * disappeared. Each argument position is now handled on its own: names first, then either
     * management + actions (known fake), management only (persisted fake), or the NPC flags
     * (unknown name, and only with {@code sunplayer.npc}).
     */
    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String[] args) {
        String[] safe = args == null ? new String[0] : args;
        // Some server implementations hand the completion an array with null holes (an empty
        // trailing argument, an alias with no arguments). Normalising first means a single null
        // can never turn into "An internal error occurred while attempting to tab-complete".
        for (int i = 0; i < safe.length; i++) {
            if (safe[i] == null) {
                safe[i] = "";
            }
        }
        try {
            return this.complete(sender, alias, safe);
        } catch (Throwable t) {
            // Tab completion must never throw: Bukkit wraps anything into a red internal error for
            // the player. Log the input once so the offending case can be reproduced, then suggest
            // nothing — the command itself still works.
            Bukkit.getLogger().log(Level.WARNING,
                    "[SunPlayer] tab 补全失败 args=" + Arrays.toString(safe) + "，已忽略这次补全", t);
            return List.of();
        }
    }

    private List<String> complete(CommandSender sender, String alias, String[] args) {
        String last = args.length == 0 ? "" : args[args.length - 1];
        if (last == null) {
            last = "";
        }
        List<String> out = new ArrayList<>();

        if (args.length <= 1) {
            out.add("list");
            if (sender.hasPermission(PERM_ADMIN)) {
                out.add("reload");
                out.add("revive");
            }
            List<String> names = visibleNames(sender);
            out.addAll(names);
            // Some players know their NPCs by the server-side name ("Bot_Shop"), because that is
            // what other plugins and the /sunplayer menu use. Once the typed text starts with the
            // configured prefix, offer the prefixed spelling instead of the bare one.
            String prefix = this.manager.prefix();
            if (!prefix.isEmpty() && last.regionMatches(true, 0, prefix, 0, prefix.length())) {
                out.removeAll(names);
                for (String name : names) {
                    // Do not offer "Bot_Bot_Shop" for a name that already carries the prefix.
                    out.add(name.regionMatches(true, 0, prefix, 0, prefix.length()) ? name : prefix + name);
                }
            }
            return filter(out, last);
        }

        // Still inside the NPC flag list: "/sunplayer X --npcmode ..."
        if (args[1].startsWith("--")) {
            if (sender.hasPermission(PERM_NPC)) {
                out.addAll(NPC_FLAGS);
            }
            return filter(out, last);
        }

        String name = this.manager.bareName(args[0]);
        FakePlayer fake = this.manager.get(name);

        // Bots belong to /pvpbot; do not offer actions the command would refuse anyway.
        if (this.manager.isPvpBot(name)) {
            return filter(out, last);
        }

        if (args.length == 2) {
            if (fake != null) {
                out.addAll(MANAGE);
                out.add("skin");
                if (sender.hasPermission(PERM_INVSEE)) {
                    out.add("invsee");
                }
                if (this.manager.autoRemoveEnabled()) {
                    out.add("renew");
                }
                out.addAll(ACTIONS);
            } else if (this.manager.isOnlineNpc(name)) {
                // An NPC is a mannequin: no action pack, but its skin can be swapped.
                // Hidden from non-admins: they cannot kill or repaint an NPC anyway.
                if (sender.hasPermission(PERM_NPC)) {
                    out.addAll(MANAGE);
                    out.add("skin");
                }
            } else if (this.manager.isPersisted(name)) {
                // An offline fake only makes sense to delete, repaint, or renew. A saved NPC is
                // still an NPC, so it is only offered to admins.
                if (!this.manager.isNpc(name) || sender.hasPermission(PERM_NPC)) {
                    out.addAll(MANAGE);
                    out.add("skin");
                    if (this.manager.autoRemoveEnabled()) {
                        out.add("renew");
                    }
                }
            } else if (sender.hasPermission(PERM_NPC)) {
                out.addAll(NPC_FLAGS);
            }
            return filter(out, last);
        }

        // args.length >= 3: the second argument is an action, complete its own parameters.
        if (args[1].equalsIgnoreCase("skin")) {
            // Nothing useful to suggest here — the argument is a Minecraft account name.
            return filter(out, last);
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "move" -> {
                if (args.length == 3) {
                    out.addAll(DIRECTIONS);
                }
            }
            case "turn" -> {
                if (args.length == 3) {
                    out.addAll(List.of("left", "right", "back"));
                }
            }
            case "hotbar" -> {
                if (args.length == 3) {
                    out.addAll(List.of("0", "1", "2", "3", "4", "5", "6", "7", "8"));
                }
            }
            case "look" -> {
                if (args.length == 3) {
                    out.add("0");
                } else if (args.length == 4) {
                    out.add("0");
                }
            }
            case "use", "attack", "swing" -> {
                if (args.length == 3) {
                    out.addAll(TIMED);
                }
            }
            case "mine" -> {
                if (args.length == 3) {
                    out.addAll(TIMED);
                }
            }
            case "drop" -> {
                // Both the repetition modifier and the slot name are valid right after "drop".
                if (args.length == 3) {
                    out.addAll(TIMED);
                    out.addAll(DROP_TARGETS);
                } else if (args.length == 4) {
                    out.addAll(DROP_TARGETS);
                }
            }
            default -> {
                // No parameters to suggest.
            }
        }
        return filter(out, last);
    }

    /**
     * Names a sender is allowed to see in tab completion.
     *
     * <p>NPCs are admin furniture: only {@code sunplayer.npc} sees them. Fake players stay visible
     * to everyone with {@code sunplayer.use}, because those are what a normal player creates.
     */
    private List<String> visibleNames(CommandSender sender) {
        List<String> all = this.manager.tabNames();
        List<String> out = new ArrayList<>(all.size());
        for (String name : all) {
            if (name == null || name.isBlank()) {
                continue;
            }
            // `/pvpbot` bots are not part of the fake-player command at all.
            if (FakePlayerManager.isPvpBotName(name)) {
                continue;
            }
            if (!sender.hasPermission(PERM_NPC) && this.manager.isNpc(name)) {
                continue;
            }
            out.add(name);
        }
        return out;
    }

    /** Case-insensitive prefix filter, matching what the client does with the suggestions. */
    private static List<String> filter(List<String> candidates, String typed) {
        String current = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>(candidates.size());
        for (String candidate : candidates) {
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).startsWith(current)) {
                out.add(candidate);
            }
        }
        return out;
    }
}
