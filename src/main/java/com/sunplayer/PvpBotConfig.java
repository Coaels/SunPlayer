package com.sunplayer;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;

/**
 * {@code pvpbot.yml}: every tunable of {@link PvpMode}, per difficulty 1-4.
 *
 * <p>The file is created from the bundled resource on first start and read again by
 * {@code /sunplayer reload}. Missing keys fall back to the built-in defaults below, which are the
 * numbers {@link PvpMode} used before this file existed — an old or partial file can never break
 * a bot. Bots that are already online keep the values they were created with; the next
 * {@code /pvpbot} picks up the new ones.
 */
public final class PvpBotConfig {

    /** Shared values that do not depend on the difficulty. */
    public record Common(
            double maxChaseDistance,
            double threatDot,
            float eatHealthFraction,
            float goldenAppleHealthFraction,
            int consumeCooldownTicks,
            int consumeTimeoutTicks,
            double eatFleeDistance,
            int totemCheckInterval,
            float potionHealHealthFraction,
            int potionRefreshTicks,
            int potionCooldownTicks,
            double potionThrowDistance,
            double rangedMinDistance,
            double rangedMaxDistance,
            double rangedEngageDistance,
            int rangedPatienceTicks,
            double rangedClosingTolerance,
            double rangedAbortDistance,
            int rangedLockoutTicks,
            int hurtLockoutTicks,
            int punishWindowTicks,
            float punishChargeMax,
            int swingDodgeLockoutTicks,
            int strafeHoldBaseTicks,
            int strafeHoldJitterTicks,
            double strafeCircleRadius,
            double strafeCircleTolerance,
            float sprintHitMinCharge,
            float sprintHitChance,
            int maxInvulnerableWaits,
            double spearMinDistance,
            double spearRaiseMinDistance,
            double spearRaiseDistance,
            int spearChargeTicks,
            int spearRaiseCooldownTicks,
            double spearSweetMin,
            double spearSweetMax,
            double aerialChaseDistance,
            double aerialBoostSpeed,
            double aerialBoostDistance,
            double aerialLevelHeight,
            int aerialTakeoffCooldownTicks,
            int aerialWindChargeCooldownTicks,
            double maceComboMinDistance,
            double maceComboMaxDistance,
            int maceJumpTicks,
            double bowDrawTicks,
            double crossbowDrawTicks,
            double tridentDrawTicks) {
    }

    /** Per-difficulty values. */
    public record Tuning(
            int reactionTicks,
            int attackDelay,
            int attackDelayJitter,
            float aimError,
            float missChance,
            float minCharge,
            float reachMargin,
            float dodgeChance,
            float blockChance,
            int swingRecovery,
            boolean sprint,
            boolean strafe,
            boolean jumpDodge,
            boolean kite,
            boolean critJump,
            int maceCooldown,
            boolean punishWindow,
            boolean sprintHit,
            int inventorySwapTicks,
            boolean elytra,
            int elytraBoostCooldownTicks,
            boolean spear) {
    }

    private static volatile PvpBotConfig current;

    private final Common common;
    private final Tuning[] levels = new Tuning[5];

    private PvpBotConfig(Common common, Tuning[] levels) {
        this.common = common;
        for (int i = 1; i <= 4; i++) {
            this.levels[i] = levels[i];
        }
    }

    /** The loaded file, or the built-in defaults when the plugin has not loaded one yet. */
    public static PvpBotConfig current() {
        PvpBotConfig loaded = current;
        return loaded != null ? loaded : defaults();
    }

    public Common common() {
        return this.common;
    }

    /** The values of difficulty 1-4; anything else falls back to the easiest. */
    public Tuning tuning(PvpMode.Difficulty difficulty) {
        int n = difficulty == null ? 1 : difficulty.number();
        Tuning t = n >= 1 && n <= 4 ? this.levels[n] : null;
        return t != null ? t : this.levels[1];
    }

    // ------------------------------------------------------------------ loading

    /** Reads {@code pvpbot.yml}, creating it from the bundled resource when it is missing. */
    public static synchronized void load(SunPlayerPlugin plugin) {
        try {
            File file = new File(plugin.getDataFolder(), "pvpbot.yml");
            if (!file.isFile()) {
                plugin.saveResource("pvpbot.yml", false);
            }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            current = new PvpBotConfig(readCommon(y), readLevels(y));
        } catch (Throwable t) {
            plugin.getLogger().warning("pvpbot.yml 读取失败，继续使用内置默认值: " + t);
            current = defaults();
        }
    }

    private static PvpBotConfig defaults() {
        Tuning[] levels = new Tuning[5];
        // 1 新手 ≈ 一个月
        levels[1] = new Tuning(16, 8, 6, 18.0F, 0.50F, 0.55F, 0.50F, 0.02F, 0.05F, 4,
                false, false, false, false, false, 200, false, false, 40, false, 20, true);
        // 2 入门 ≈ 五个月
        levels[2] = new Tuning(12, 4, 5, 11.0F, 0.35F, 0.62F, 0.35F, 0.08F, 0.15F, 2,
                true, false, false, false, false, 140, false, false, 28, false, 18, true);
        // 3 资深 ≈ 几年
        levels[3] = new Tuning(6, 2,2, 3.5F, 0.15F, 0.80F, 0.20F, 0.55F, 0.75F, 1,
                true, true, true, true, true, 90, true, true, 16, true, 16, true);
        // 4 极限
        levels[4] = new Tuning(3, 1, 1, 0.8F, 0.05F, 0.90F, 0.08F, 0.90F, 0.97F, 1,
                true, true, true, true, true, 45, true, true, 8, true, 12, true);
        return new PvpBotConfig(readCommon(new YamlConfiguration()), levels);
    }

    private static Common readCommon(YamlConfiguration y) {
        return new Common(
                d(y, "common.max-chase-distance", 64.0D),
                d(y, "common.threat-dot", 0.90D),
                prob(y, "common.eat-health-fraction", 0.6F),
                prob(y, "common.golden-apple-health-fraction", 0.35F),
                i(y, "common.consume-cooldown-ticks", 40),
                Math.max(1, i(y, "common.consume-timeout-ticks", 200)),
                d(y, "common.eat-flee-distance", 9.0D),
                Math.max(1, i(y, "common.totem-check-interval", 5)),
                prob(y, "common.potion-heal-health-fraction", 0.5F),
                i(y, "common.potion-refresh-ticks", 200),
                i(y, "common.potion-cooldown-ticks", 40),
                d(y, "common.potion-throw-distance", 9.0D),
                d(y, "common.ranged-min-distance", 6.0D),
                d(y, "common.ranged-max-distance", 14.0D),
                d(y, "common.ranged-engage-distance", 9.0D),
                i(y, "common.ranged-patience-ticks", 60),
                d(y, "common.ranged-closing-tolerance", 0.03D),
                d(y, "common.ranged-abort-distance", 4.0D),
                i(y, "common.ranged-lockout-ticks", 40),
                i(y, "common.hurt-lockout-ticks", 40),
                i(y, "common.punish-window-ticks", 14),
                prob(y, "common.punish-charge-max", 0.5F),
                i(y, "common.swing-dodge-lockout-ticks", 6),
                i(y, "common.strafe-hold-base-ticks", 10),
                i(y, "common.strafe-hold-jitter-ticks", 9),
                d(y, "common.strafe-circle-radius", 0.85D),
                d(y, "common.strafe-circle-tolerance", 0.35D),
                prob(y, "common.sprint-hit-min-charge", 0.9F),
                prob(y, "common.sprint-hit-chance", 0.35F),
                i(y, "common.max-invulnerable-waits", 12),
                d(y, "common.spear-min-distance", 1.9D),
                d(y, "common.spear-raise-min-distance", 2.2D),
                d(y, "common.spear-raise-distance", 5.5D),
                Math.max(1, i(y, "common.spear-charge-ticks", 30)),
                i(y, "common.spear-raise-cooldown-ticks", 6),
                d(y, "common.spear-sweet-min", 2.4D),
                d(y, "common.spear-sweet-max", 3.6D),
                d(y, "common.aerial-chase-distance", 64.0D),
                d(y, "common.aerial-boost-speed", 0.32D),
                d(y, "common.aerial-boost-distance", 14.0D),
                d(y, "common.aerial-level-height", 3.5D),
                Math.max(1, i(y, "common.aerial-takeoff-cooldown-ticks", 12)),
                i(y, "common.aerial-wind-charge-cooldown-ticks", 30),
                d(y, "common.mace-combo-min-distance", 2.0D),
                d(y, "common.mace-combo-max-distance", 7.0D),
                Math.max(1, i(y, "common.mace-jump-ticks", 30)),
                d(y, "common.bow-draw-ticks", 22.0D),
                d(y, "common.crossbow-draw-ticks", 27.0D),
                d(y, "common.trident-draw-ticks", 12.0D));
    }

    private static Tuning[] readLevels(YamlConfiguration y) {
        Tuning[] levels = defaults().levels;
        int[] reaction = {0, 16, 12, 6, 3};
        int[] delay = {0, 8, 4, 2, 1};
        int[] jitter = {0, 6, 5, 2, 1};
        float[] aim = {0, 18.0F, 11.0F, 3.5F, 0.8F};
        float[] miss = {0, 0.50F, 0.35F, 0.15F, 0.05F};
        float[] charge = {0, 0.55F, 0.62F, 0.80F, 0.90F};
        float[] reach = {0, 0.50F, 0.35F, 0.20F, 0.08F};
        float[] dodge = {0, 0.02F, 0.08F, 0.55F, 0.90F};
        float[] block = {0, 0.05F, 0.15F, 0.75F, 0.97F};
        int[] recovery = {0, 4, 2, 1, 1};
        int[] mace = {0, 200, 140, 90, 45};
        int[] swap = {0, 40, 28, 16, 8};
        int[] boost = {0, 20, 18, 16, 12};
        for (int n = 1; n <= 4; n++) {
            String p = "difficulty." + n + ".";
            levels[n] = new Tuning(
                    Math.max(1, y.getInt(p + "reaction-ticks", reaction[n])),
                    i(y, p + "attack-delay", delay[n]),
                    i(y, p + "attack-delay-jitter", jitter[n]),
                    f(y, p + "aim-error", aim[n]),
                    prob(y, p + "miss-chance", miss[n]),
                    prob(y, p + "min-charge", charge[n]),
                    f(y, p + "reach-margin", reach[n]),
                    prob(y, p + "dodge-chance", dodge[n]),
                    prob(y, p + "block-chance", block[n]),
                    Math.max(1, i(y, p + "swing-recovery", recovery[n])),
                    y.getBoolean(p + "sprint", levels[n].sprint()),
                    y.getBoolean(p + "strafe", levels[n].strafe()),
                    y.getBoolean(p + "jump-dodge", levels[n].jumpDodge()),
                    y.getBoolean(p + "kite", levels[n].kite()),
                    y.getBoolean(p + "crit-jump", levels[n].critJump()),
                    i(y, p + "mace-cooldown-ticks", mace[n]),
                    y.getBoolean(p + "punish-window", levels[n].punishWindow()),
                    y.getBoolean(p + "sprint-hit", levels[n].sprintHit()),
                    i(y, p + "inventory-swap-ticks", swap[n]),
                    y.getBoolean(p + "elytra", levels[n].elytra()),
                    Math.max(1, y.getInt(p + "elytra-boost-cooldown-ticks", boost[n])),
                    y.getBoolean(p + "spear", levels[n].spear()));
        }
        return levels;
    }

    private static int i(YamlConfiguration y, String path, int fallback) {
        return Math.max(0, y.getInt(path, fallback));
    }

    private static double d(YamlConfiguration y, String path, double fallback) {
        double value = y.getDouble(path, fallback);
        return Double.isFinite(value) ? value : fallback;
    }

    private static float f(YamlConfiguration y, String path, float fallback) {
        double value = y.getDouble(path, fallback);
        return Double.isFinite(value) ? (float) value : fallback;
    }

    private static float prob(YamlConfiguration y, String path, float fallback) {
        float value = f(y, path, fallback);
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
