package com.sunplayer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;

import java.util.Locale;
import java.util.UUID;

/**
 * PVP behaviour for one fake player: chase the owner, swing when the weapon is charged, strafe,
 * dodge and block with a shield. Uses every melee weapon plus bows, crossbows, tridents and spears,
 * eats and drinks potions when hurt and flees while the bottle goes down, keeps a totem of undying
 * in the offhand, throws splash potions at its own feet for buffs and at the owner for debuffs, and
 * only takes a bow out after the owner has kept their distance for a while.
 *
 * <p>0.14.0 借了成熟练习假人（PracticeBotPlus 那一类）的几个"看起来像高手"的点，但全部落在
 * 真玩家身上而不是假伤害上：读主人的挥砍动作抢他武器重新蓄力的空窗、命中的那一 tick 按疾跑拿
 * 原版的 +0.5 击退（疾跑撞击）、贴身时绕着对手转而不是直线怼脸，并且不在对手的受击无敌帧里
 * 白交刀。这些东西都只是"按下同样几个键"，伤害仍然全部由原版结算。
 *
 * <p>Everything runs from {@link FakePlayer#tick()} — {@link #beforeTick()} before the vanilla tick
 * (so the movement code sees the input) and {@link #afterTick()} after it (so the attack is measured
 * from the position the fake actually ended up at). No task, no cross-thread state.
 *
 * <p>Only the fake's owner is attacked, ever. The owner is the player who ran
 * {@code /sunplayer <name>}; a fake without an owner cannot enter this mode at all.
 */
public final class PvpMode {

    /** How the fake attacks with whatever is in its main hand. */
    private enum Weapon {
        /** Sword / axe / mace / fist: the normal {@code Player#attack} path. */
        MELEE,
        /** Anything with a piercing-weapon component (every spear): a stab with the item's own range. */
        SPEAR,
        BOW,
        CROSSBOW,
        TRIDENT;

        boolean ranged() {
            return this == BOW || this == CROSSBOW || this == TRIDENT;
        }
    }

    /**
     * What the fake wants in its main hand right now. Separate from {@link Weapon} because a sword
     * and an axe are both executed through the normal melee path, yet are picked for different jobs.
     */
    private enum Choice {
        FIST,
        SWORD,
        AXE,
        SPEAR,
        MACE,
        BOW,
        CROSSBOW,
        TRIDENT;

        boolean isRanged() {
            // A trident is a melee weapon here: throwing it would disarm the fake for the rest of
            // the fight, which is exactly the kind of "smart weapon choice" that loses duels.
            return this == BOW || this == CROSSBOW;
        }
    }

    /** 追到这么远就放弃（主人跑远了，假人站在原地看着，不再满世界找）。 */

    /**
     * 离开攻击范围超过这么多 tick 才算"重新接近"。击退造成的短暂出圈（一两次挥砍之间）不重新
     * 计反应时间，否则每一刀都要重新愣一下，节奏会比真人还慢。
     */
    private static final int REACQUIRE_GAP_TICKS = 6;

    /** 主人朝这个方向的锥形范围内才算"他在瞄我"，用于举起盾牌 / 提前躲闪。 */

    /** 血量低于这个比例时开始找吃的（满血 20 点时大约是 12 点）。 */

    /** 金苹果只在血量低于这个比例（急救）或没有普通食物时才吃，避免拿金苹果当面包啃。 */

    /** 吃完一口之后至少隔这么久才会再吃，避免一直举着食物。 */

    /** 一次进食 / 喝药最多等这么久（原版最长的食物也就 32 tick），超时说明状态卡住了。 */

    /** 边吃边逃：主人进入这个距离就往后跑。 */

    /** 副手槽位（0-8 快捷栏，9-35 背包，36-39 盔甲，40 副手）。 */
    private static final int OFFHAND_SLOT = 40;

    /** 图腾多久检查一次副手：太频繁是白算，太慢会在两次伤害之间来不及。 */

    /** 血量低于这个比例就先喝 / 扔治疗药水，再考虑食物（食物回得慢）。 */

    /** 药水的效果剩余时间低于这么多 tick 就补一瓶（0.13.3：快到时间自动再扔/再喝一次）。 */

    /** 两瓶药水之间的间隔，免得一口气把一背包药水全灌下去。 */

    /** 贴着主人这么近还给对面上 buff 药水是白扔；超过这个距离 debuff 也扔不到位。 */

    /** 远程武器喜欢的交战距离：低于这个距离就往后退，高于上限就追近。 */

    /**
     * 切远程武器的门槛（0.13.3）：主人必须连续这么远、而且没在往假人这边冲，才值得把弓拿出来。
     * 否则就是追人——以前的判断只看"这一刻够不够远"，主人在 9 格外停顿一下，假人就收刀拉弓，
     * 结果该追的时候不追。
     */
    /** 连续远离这么久（3 秒）才算"他在躲我"，只有这时才切远程武器。 */
    /** 接近速度超过这个数就不算"远离"：主人在往假人这边跑，那就先追。 */

    /** 距离被压到这个数以内，弓/弩/三叉戟就是负担了：射一发或者直接收起来换近战。 */

    /** 收弓之后这么久内不再拿远程武器，避免在阈值上来回换、每次换都白丢一次拉弓。 */

    /** 刚被打中后的这么多 tick 内不折腾武器（尤其是不要在贴身时开始拉弓）。 */

    /**
     * 读招（0.14.0）：主人挥出这一刀之后，武器要从零重新蓄力，这段时间就是抢刀的空窗。
     *
     * <p>以前假人只盯着"距离够不够、自己蓄满没有"，对主人的节奏一无所知——主人挥空一刀
     * 站着挨打，假人也跟着等满自己的蓄力。现在看到主人起手就在这段 tick 内压上去补刀。
     * 14 tick ≈ 一把剑从 0 蓄到满需要的时间，正好是他下一刀真正有威胁之前。
     */
    /** 还要他武器确实还是空的：蓄力低于这个比例才算「刚挥完、还在回气」。 */
    /** 主人起手后这么多 tick 内不闪避：现在是抢刀的时候，不是躲的时候。 */

    /**
     * 绕圈走位的方向保持时长：基数 + 抖动，再叠加这个难度的反应时间。
     *
     * <p>方向换得太勤（原来的 8-17 tick）看起来像原地抖；真人是一个方向绕一两秒，等对手
     * 跟枪跟不上再换边。
     */

    /**
     * 绕圈走位（0.14.0）：射程内按住一个半径绕圈，而不是一路顶进对手的碰撞箱。
     *
     * <p>第一次实测（0.14.0 未发布前的自测）就抓到了这个 bug：在射程内只把前进压到 0.45 是不够的，
     * 假人仍然会一点点往里挤，最后整场都贴在 1.1 格（自己的击退、暴击角度全被挤没了）。真人是
     * 「维持一个半径」——太近往外退、太远往里贴、刚好时纯横向。
     */
    /** 半径的容差：离目标半径这么近就只横向不再前后动。 */

    /** 疾跑撞击：原版要求蓄力 > 0.9 才给额外击退（{@code Player#attack} 的 flag1）。 */
    /** 没有别的理由时，高手也会偶尔用疾跑撞击把对手推开（连击/打断节奏）。 */
    /** {@link #ownerSwingAge} 的"不知道 / 没在挥"。 */
    private static final int NO_SWING = 99;
    /** 主人连续这么多 tick 都在受击无敌帧里，就不再等（多半是有别人在打他）。 */

    /**
     * 长矛是 1.21.11 的“动能武器”：右键举矛冲刺，靠 {@code KineticWeapon} 的射线造成伤害。
     * 矛的攻击距离是 2.0-4.5 格（{@code AttackRange}），太近反而戳不到，所以冲锋窗口取 1.9-5.5 格。
     */
    /** 只有退到这个距离以外才重新举矛（比放下距离高 0.3，避免在阈值上反复举放）。 */
    /** 一次举矛最多举这么久（1.5 秒），之后放下重新判断，避免一直举着不动。 */
    /** 放下矛之后这么久内不再举，防止距离在阈值上抖动时反复举放。 */
    /** 举矛时想保持的交战距离：矛在 2 格以内打不到，站太远又够不着。 */

    /**
     * 空战：主人用鞘翅/飞行时，假人有鞘翅就会起飞追；没鞘翅就只躲。
     * 滑翔靠原版 {@code LivingEntity#travelFallFlying} 的物理，假人只需要像客户端一样
     * 调整朝向（俯仰决定速度）并用烟花火箭加速。
     */
    /** 滑翔时低于这个速度就点烟花；拉开太远也点。 */
    /** 离地这么低就拉平，别一头栽进地里。 */

    /**
     * 重锤 + 风弹连招：对着脚下丢风弹把自己炸上天，下落时用重锤砸。
     * 重锤的 smash 伤害按摔落距离算（>1.5 格），假人没有客户端，摔落距离要自己补。
     */
    /** 弓 / 弩拉满需要的 tick 数（三叉戟按 12 算），用来估算"来得及射吗"。 */

    /** 背包槽位数：0-8 快捷栏，9-35 主背包，36-39 盔甲，40 副手。 */
    private static final int INVENTORY_SLOTS = 41;

    /**
     * 对外 4 个难度：1 新手（约一个月）、2 入门（约五个月）、3 资深（几年）、4 极限（接近外挂）。
     *
     * <p>0.12.7 把四个档整体按真人重新标定：加入"看到人之后愣一下再出手"的起手延迟、按难度
     * 递增的挥空率、不满蓄力出手、以及"必须贴得比原版距离更近"的出手距离。1 级不再是
     * "准星对准就四刀秒人"，而是会犹豫、会打空、会追不上的新手。
     */
    public enum Difficulty {
        EASY(1, "新手"),
        NORMAL(2, "入门"),
        MEDIUM(3, "资深"),
        HARD(4, "极限");

        private final int number;
        private final String label;
        private final int grade;

        Difficulty(int number, String label) {
            this.number = number;
            this.label = label;
            this.grade = number;
        }

        public int number() {
            return this.number;
        }

        public String label() {
            return this.label;
        }

        /** 强度档位（等于难度编号 1-4），只用于日志。 */
        public int grade() {
            return this.grade;
        }




        /** {@code "2 入门"} — what the command prints and what the log keeps. */
        public String display() {
            return this.number + " " + this.label;
        }

        /**
         * Parses {@code 1..4}, the English names, or the Chinese names.
         *
         * @throws IllegalArgumentException with a user-facing message for anything else
         */
        public static Difficulty parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return NORMAL;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "1", "easy", "简单", "新手" -> EASY;
                case "2", "normal", "普通", "入门" -> NORMAL;
                case "3", "medium", "中等", "资深" -> MEDIUM;
                case "4", "hard", "困难", "极限" -> HARD;
                default -> throw new IllegalArgumentException(
                        "难度只能是 1-4（1=新手 2=入门 3=资深 4=极限）");
            };
        }

        /**
         * {@code 1..4} -> constant, without parsing a string; used when the save file is read back.
         *
         * <p>Anything outside 1-4 (a hand-edited file) falls back to the easiest difficulty
         * instead of throwing during start-up.
         */
        public static Difficulty of(int number) {
            return switch (number) {
                case 4 -> HARD;
                case 3 -> MEDIUM;
                case 2 -> NORMAL;
                default -> EASY;
            };
        }
    }

    private final FakePlayer player;
    private final ActionPack actions;
    private final Difficulty difficulty;
    /** Shared values from {@code pvpbot.yml} (captured when this bot was created). */
    private final PvpBotConfig.Common common;
    /** This difficulty's values from {@code pvpbot.yml} (captured when this bot was created). */
    private final PvpBotConfig.Tuning tuning;
    private final UUID ownerId;
    private final String ownerName;
    private final RandomSource random;
    /**
     * {@code /pvpbot ... --noely}: never glide. The bot does not inherit the owner's elytra and
     * {@link #equipGlider()} refuses to put one on, so an airborne owner is met with ground
     * dodging ({@link #dodgeAerial()}) instead of a chase.
     */
    /**
     * {@code /pvpbot ... --noely}: never inherit, equip or use an elytra. This is the only thing that
     * stops the owner's elytra from being copied.
     */
    private final boolean noElytra;
    /** Whether this difficulty uses an elytra to chase an airborne owner (pvpbot.yml elytra). */
    private final boolean elytraChase;

    /** The owner's server-side player, or {@code null} when not reachable this sense pass. */
    private Player owner;
    /** Whether the owner is online, alive and within chase distance. */
    private boolean engaged;
    private double distance;

    private float aimYaw;
    private float aimPitch;
    /** Ticks until the next sense pass (target position, aim, threats). */
    private int senseTicks;

    private boolean ownerCharged;
    private boolean ownerAimingAtMe;
    /** The owner is holding up a shield right now (arrows would be wasted on it, an axe disables it). */
    private boolean ownerBlocking;
    /** Ticks until the fake may swap its hotbar selection again (stops item flicker). */
    private int switchCooldown;
    /** Ticks during which a ranged weapon must not be taken out again (a draw was just dropped). */
    private int rangedLockout;
    /** Ticks since the fake last took damage; weapon experiments wait for this to run out. */
    private int hurtRecently;
    private int lastHurtTime;
    /**
     * Ticks during which the shield must stay down because an axe (or another weapon with a
     * "disable blocking" component) just hit it. Set from {@link #disableShield}, which
     * {@code FakePlayer#blockUsingItem} calls when a hit is blocked.
     */
    private int shieldDisabledTicks;
    /** How fast the gap is closing in blocks per tick (positive = the owner is coming at us). */
    private double closingSpeed;
    private double lastDistance = Double.MAX_VALUE;
    /** Ticks the fake has been trying to close in without actually moving. */
    private int stuckTicks;
    /** Ticks left of the "walk sideways + jump" dance used to get around a wall. */
    private int unstuckTicks;
    private float unstuckDir = 1.0F;

    private int dodgeTicks;
    private int dodgeCooldown;
    private float dodgeStrafe = 1.0F;
    private int strafeTicks = 12;
    private float strafeDir = 1.0F;

    private int attackCooldown;
    /**
     * Ticks the owner has been continuously inside reach with line of sight. The first swing is
     * only allowed once this passes {@link #windup}: a human does not attack on the very tick a
     * target walks into range, they notice, turn, and then click.
     */
    private int readyTicks;
    /** Ticks of "wind-up" required for the current target acquisition, see {@link #readyTicks}. */
    private int windup;
    /** Ticks the owner has been out of reach; a long gap means the next hit is a re-acquisition. */
    private int positionGap;
    /** Charge the next swing waits for, re-rolled between {@code minCharge} and 1.0 after each one. */
    private float swingChargeTarget = 1.0F;
    /** Swings that were thrown and missed (only for the debug line). */
    private long whiffs;
    private InteractionHand shieldHand;
    private boolean blocking;
    private boolean shieldUp;
    private long attacks;
    private long crits;
    /** Ticks this mode has run, so a debug log line can be spaced against real ticks. */
    private long ticks;

    /** Ticks left of the "hit and run" retreat after a swing (grades with {@code kite}). */
    private int kiteTicks;
    /** The spear is currently raised (right-click held down) and the kinetic ray runs each tick. */
    private boolean spearCharging;
    /** How long the spear has been up, so it is dropped and re-judged after a while. */
    private int spearChargeTicks;
    /** Ticks before the spear may be raised again after being dropped. */
    private int spearCooldown;

    /** 主人正在空中，假人需要一套空中应对。 */
    private boolean aerial;
    /** 假人正在用鞘翅滑翔。 */
    private boolean gliding;
    private int fireworkCooldown;
    private int windCooldown;
    private int takeoffCooldown;
    /** 防空：主人飞在天上而假人没有鞘翅时，横向躲闪的计时。 */
    private int aerialDodgeTicks;

    /** 重锤连招：风弹起跳后的剩余 tick，以及下一次连招的冷却。 */
    private int maceJumpTicks;
    private int maceCooldown;
    /** Whether this tick should press jump to set up a falling critical hit. */
    private boolean critJumpNow;
    /** A critical hit is being set up: waiting for the fake to be falling. */
    private boolean critPending;
    /** Safety valve so a jump into a ceiling cannot stall the attacks forever. */
    private int critWait;

    /** The held item decides how the fake attacks; refreshed every tick. */
    private Weapon weapon = Weapon.MELEE;
    /** Ticks the current bow / crossbow / trident has been charging. */
    private int rangedCharge;
    private int rangedCooldown;
    /** Arrows / tridents actually fired, only for the debug line and diagnostics. */
    private long shots;

    /**
     * Auto-consume state: a food item or a drinkable potion is being held down. Food and potions
     * share this state because the server only has one "using item" slot: a shield, a drawn bow,
     * a raised spear and a bottle all fight for the same spot.
     */
    private boolean consuming;
    private int consumeTicks;
    private int consumeCooldown;
    /** Display name of the food / potion being consumed, for the debug line. */
    private String consumingName = "";
    /** Hotbar slot that was selected before the meal, restored afterwards. */
    private int consumePreviousSelected = -1;
    /** Inventory slot the item was taken from; swapped back when the meal ends ({@code -1} = none). */
    private int consumeSwapSlot = -1;

    /** Ticks the owner has continuously been far away and not closing in; gates the bow (0.13.3). */
    private int farAwayTicks;
    /** Countdown between two offhand checks for a totem of undying. */
    private int totemCheckTicks;
    /** Ticks before another potion may be thrown (the drinking path has its own cooldown). */
    private int potionCooldown;
    /**
     * 主人这一刀挥出去之后过了多少 tick（0 = 这个 tick 刚起手，{@link #NO_SWING} = 没在挥或多
     * 长时间没挥）。每 tick 用 {@code LivingEntity#swinging} 的上升沿更新，就是真人看得见的那
     * 个"抬手的动作"——{@link #PUNISH_WINDOW_TICKS} 之内是他的武器重新蓄力的空窗。
     */
    private int ownerSwingAge = NO_SWING;
    /** 上一 tick 主人是否在挥，用来取上升沿。 */
    private boolean ownerSwingingLast;
    /**
     * 主人当前这一刀的蓄力比例（每 tick 实时读，不吃 {@code reactionTicks}）。
     *
     * <p>只看"他刚起手"是不够的：真人互砍时对手大概每 12-13 tick 就挥一刀，起手后 14 tick 的窗口
     * 几乎覆盖整场战斗，那样就把"进范围先愣一下"的起手延迟整个关掉了。真正能抢的空窗是他**武器
     * 还很空**的那几 tick，所以还要叠加 {@code ownerCharge} 的门槛。
     */
    private float ownerCharge = 1.0F;
    /** 主人还在受击无敌帧里：这一刀打上去会被原版吞掉。 */
    private boolean ownerInvulnerable;
    /** 连续因为无敌帧而没出手的 tick 数，见 {@link #this.common.maxInvulnerableWaits()}。 */
    private int invulnerableWaits;
    /** 疾跑撞击命中次数，只用于 debug 行。 */
    private long sprintHits;
    /** 读招抢刀的出手次数，只用于 debug 行。 */
    private long punishes;
    /** The loadout the fake inherited at the start of the mode, re-applied if it dies and respawns. */
    private final ItemStack[] loadout;
    /** Whether the first tick copies the owner's gear (only when the mode is opened, not on respawn). */
    private final boolean inheritOwner;
    /** Copying the owner's gear has to happen on the fake's own region thread, i.e. first tick. */
    private boolean loadoutReady;

    private int debugTicks = 20;

    /**
     * Pending "open the inventory and move an item" actions. Each one carries the absolute tick at
     * which it finishes; until then the fake cannot attack, which is the cost of rummaging through
     * its backpack (see {@link #swappingItem()}).
     */
    private long totemSwapAt;
    private int totemSwapSlot = -1;
    private long potionSwapAt;
    private int potionSwapSlot = -1;
    private boolean potionSwapAtOwner;
    private long consumeSwapPendingAt;
    private int consumeSwapPendingSlot = -1;

    PvpMode(FakePlayer player, ActionPack actions, Difficulty difficulty, UUID ownerId, String ownerName,
            boolean inheritOwner) {
        this(player, actions, difficulty, ownerId, ownerName, inheritOwner, false);
    }

    PvpMode(FakePlayer player, ActionPack actions, Difficulty difficulty, UUID ownerId, String ownerName,
            boolean inheritOwner, boolean noElytra) {
        this.player = player;
        this.actions = actions;
        this.difficulty = difficulty;
        this.common = PvpBotConfig.current().common();
        this.tuning = PvpBotConfig.current().tuning(difficulty);
        this.ownerId = ownerId;
        this.ownerName = ownerName;
        this.inheritOwner = inheritOwner;
        // elytra (pvpbot.yml) only decides whether this difficulty chases with it; copying the
        // owner's gear is unaffected, that is what --noely is for.
        this.noElytra = noElytra;
        this.elytraChase = this.tuning.elytra();
        this.random = player.getRandom();
        this.loadout = new ItemStack[INVENTORY_SLOTS];
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            this.loadout[slot] = ItemStack.EMPTY;
        }
        this.shieldHand = findShield(player);
        this.aimYaw = player.getYRot();
        this.aimPitch = player.getXRot();
        this.swingChargeTarget = this.tuning.minCharge()
                + this.random.nextFloat() * (1.0F - this.tuning.minCharge());
    }

    public Difficulty difficulty() {
        return this.difficulty;
    }

    /** Whether this bot was created with {@code --noely}: it never inherits or wears an elytra. */
    public boolean noElytra() {
        return this.noElytra;
    }

    /**
     * The value stored in the {@code pvp} field of the save file: difficulty in the low byte, the
     * no-elytra flag in {@link FakePlayerManager#PVP_NO_ELYTRA}.
     */
    public int savedPvpValue() {
        return this.difficulty.number() | (this.noElytra ? FakePlayerManager.PVP_NO_ELYTRA : 0);
    }

    /** Whether a shield (anything with the block-attacks component) is in either hand right now. */
    public boolean hasShield() {
        return this.shieldHand != null;
    }

    /** Full-charge time of the held weapon in ticks, e.g. 12.5 for a sword. */
    public double attackIntervalTicks() {
        return this.player.getCurrentItemAttackStrengthDelay();
    }

    /** How many times the fake has actually hit the owner since this mode started. */
    public long attacks() {
        return this.attacks;
    }

    /** Arrows / tridents / crossbow bolts fired since this mode started. */
    public long shots() {
        return this.shots;
    }

    // -------------------------------------------------------------- tick hooks

    /** Runs before the vanilla tick: decides where to look, whether to block, and how to move. */
    void beforeTick() {
        this.ticks++;
        // The vanilla kinetic weapon (spear) measures "how fast is the attacker moving" from the
        // movement a client reports with its packets. A fake sends none, so the value stays zero
        // and a raised spear would never satisfy the damage condition (relative speed >= 4.6).
        // Feeding the real delta movement puts the fake on the same footing as a player.
        try {
            this.player.setKnownMovement(this.player.getDeltaMovement());
        } catch (Throwable ignored) {
        }
        if (!this.loadoutReady) {
            // Must run on the fake's region thread: this writes the fake's inventory.
            if (this.inheritOwner) {
                // A bot revived by a restart may come back while its owner is still offline.
                // Keep trying instead of fighting empty-handed forever — the first tick where the
                // owner is reachable copies the gear, exactly like a fresh /pvpbot would.
                this.loadoutReady = this.inheritOwnerLoadout();
            } else {
                this.snapshotInventory();
                this.loadoutReady = true;
            }
            this.shieldHand = findShield(this.player);
        }
        if (this.senseTicks-- <= 0) {
            this.sense();
            this.senseTicks = this.tuning.reactionTicks() - 1;
            this.debugState();
        } else {
            // Where the owner is is not a decision, it is physics: a player always knows that much,
            // and only aiming / blocking / dodging are slowed down by the reaction delay. Keeping
            // the position fresh is what removes the "two hits, then a one-second stare" rhythm —
            // the fake used to need a whole sense pass to notice the owner had backed out of reach.
            this.trackPosition();
        }
        this.refreshWeapon();
        this.updateTimers();
        this.updateConsuming();
        if (this.consuming) {
            // Eat / drink and run: retreat from the owner while the bottle goes down.
            this.look();
            this.fleeWhileConsuming();
            return;
        }
        // Offhand safety net, then the bottles that are thrown rather than drunk. Both are skipped
        // while something is being used: a shield, a bow draw and a totem swap all want the same
        // hand, and yanking an item out of it cancels whatever the fake was doing.
        this.tickTotem();
        this.tickPotionThrow();
        if (!this.engaged) {
            // Owner is gone (offline, dead, other world, too far): stand still, keep looking forward.
            this.actions.pvpInput(0.0F, 0.0F, false, false);
            this.setBlocking(false);
            this.cancelSpear();
            this.aerial = false;
            this.farAwayTicks = 0;
            if (this.player.isFallFlying()) {
                // Still in the air: glide down instead of dropping out of the sky. If the owner is
                // simply out of chase range (a fast elytra chase overshoots it), keep steering at
                // them — otherwise the fake glides straight off into the horizon and never comes
                // back. With nobody to follow, put the nose down and land.
                this.gliding = true;
                Player target = this.lookupOwner();
                if (target != null) {
                    this.steerGlideTo(target);
                } else {
                    this.player.setXRot(45.0F);
                }
            } else {
                this.gliding = false;
            }
            this.dodgeTicks = 0;
            this.kiteTicks = 0;
            this.critJumpNow = false;
            this.critPending = false;
            this.ownerSwingAge = NO_SWING;
            this.ownerSwingingLast = false;
            this.ownerInvulnerable = false;
            this.invulnerableWaits = 0;
            this.cancelRanged();
            return;
        }

        if (this.switchCooldown > 0) {
            this.switchCooldown--;
        }
        // "Walking but not getting closer": used by move() to try a sidestep instead of standing
        // in front of a two-block wall forever. A ranged fake standing still at its preferred
        // distance is not stuck, so this only counts while it actually wants to close in.
        boolean wantsToClose = this.weapon.ranged()
                ? this.distance > this.common.rangedMaxDistance()
                : this.distance > this.attackReach() + 0.8D;
        double speedSqr = this.player.getDeltaMovement().horizontalDistanceSqr();
        if (wantsToClose && speedSqr < 0.0025D) {
            this.stuckTicks++;
        } else {
            this.stuckTicks = 0;
        }
        this.considerSwitch();
        this.look();
        if (this.weapon.ranged() && this.owner != null) {
            // A bow shot is aimed at release, so keep the crosshair on the owner every tick.
            this.aimAt(this.owner);
            this.look();
        }
        this.decideDodge();
        this.tickMaceCombo();
        this.tickSpear();
        this.tickAerial();
        this.ensureSafeLanding();
        this.setBlocking(this.shouldBlock());
        if (!this.weapon.ranged()) {
            this.prepareCrit();
        }
        this.move();
        if (this.dodgeCooldown > 0) {
            this.dodgeCooldown--;
        }
    }

    /**
     * Ages the weapon bookkeeping: how long ago the fake was hit, and how long ranged weapons are
     * off the table.
     *
     * <p>Getting hit is the cue that decides most of the "别在我脸上换弓" behaviour. A player who just
     * took a hit does not start drawing a bow at four blocks — they keep the sword out, trade, and
     * only go back to the bow once there is room again.
     */
    private void updateTimers() {
        if (this.rangedLockout > 0) {
            this.rangedLockout--;
        }
        if (this.shieldDisabledTicks > 0) {
            this.shieldDisabledTicks--;
        }
        if (this.spearCooldown > 0) {
            this.spearCooldown--;
        }
        // hurtTime is set to ~10 on the hit and counts down; an increase means "was just hit".
        if (this.player.hurtTime > this.lastHurtTime) {
            this.hurtRecently = this.common.hurtLockoutTicks();
        } else if (this.hurtRecently > 0) {
            this.hurtRecently--;
        }
        this.lastHurtTime = this.player.hurtTime;
    }

    /**
     * Sets up a falling critical hit, the way a try-hard player does it: jump right before the
     * weapon is charged, then hit on the way down for the 1.5x critical.
     *
     * <p>Vanilla refuses a crit while sprinting, so the sprint key is released for the jump; the
     * movement code turns it back on afterwards. Only the highest grades do this.
     */
    private void prepareCrit() {
        if (this.weapon == Weapon.SPEAR) {
            // Piercing weapons have their own damage path; jumping would only slow the stabs down.
            return;
        }
        if (!this.tuning.critJump() || this.critPending || this.critJumpNow) {
            return;
        }
        if (this.attackCooldown > 0 || this.kiteTicks > 0 || this.dodgeTicks > 0) {
            return;
        }
        if (!this.player.onGround()) {
            return;
        }
        if (!this.inMeleeReach()) {
            return;
        }
        if (this.player.getAttackStrengthScale(0.5F) < this.swingChargeTarget) {
            return;
        }
        if (this.tuning.sprintHit() && this.ceilingBlocksJump()) {
            // 头顶被挡：跳起来也拿不到下落暴击，白白浪费两个 tick。这一刀留给 {@link #afterTick()}
            // 里的疾跑撞击。
            return;
        }
        this.critPending = true;
        this.critWait = 14;
        this.critJumpNow = true;
        this.player.setSprinting(false);
    }

    /** Runs after the vanilla tick: swings when the weapon is charged and the owner is in reach. */
    void afterTick() {
        if (this.consuming) {
            return;
        }
        if (this.swappingItem()) {
            // "打开背包" 换物品的这段时间里腾不出手打架，这就是换图腾 / 扔药水的代价。
            return;
        }
        if (this.weapon.ranged()) {
            this.tickRanged();
            return;
        }
        if (this.attackCooldown > 0) {
            this.attackCooldown--;
            return;
        }
        boolean inPosition = this.engaged && this.owner != null
                && !this.owner.isCreative() && !this.owner.isSpectator() && this.owner.isAlive()
                // Measured live, not from the last sense pass: the cached distance is up to
                // reactionTicks (0.8 s on grade 1) old and the owner can back off several blocks in
                // that time, which used to let the fake land a second hit from four or five blocks.
                && this.inMeleeReach()
                && (this.weapon != Weapon.SPEAR || this.spearCanReach())
                // A real client only sends an attack when its crosshair ray hits the target, so a
                // wall stops every swing. Without this the fake punched (and stabbed) straight
                // through a sealed stone box, which is the "长矛穿墙" bug in its general form.
                && this.hasSight()
                && this.mayTouch(this.owner);
        if (!inPosition) {
            // Not a valid moment to swing: drop a pending crit instead of leaving the fake
            // hopping in place while it waits for a fall that is never going to be an attack.
            if (++this.positionGap >= REACQUIRE_GAP_TICKS) {
                this.readyTicks = 0;
            }
            this.critPending = false;
            return;
        }
        this.positionGap = 0;
        // 读招（0.14.0）：主人这一刀刚挥出去，他的武器要从零重新蓄力——这是唯一一个"该我打、
        // 不该我躲"的窗口。以前假人对这段节奏一无所知，永远按自己的蓄力节奏砍，主人挥空一刀
        // 之后还能站着回气。
        boolean punishWindow = this.punishWindow();
        if (!punishWindow && !this.critPending && this.ownerInvulnerable
                && ++this.invulnerableWaits <= this.common.maxInvulnerableWaits()) {
            // 主人还在受击无敌帧里（{@code invulnerableTime > 10} 时原版会把这一刀整个吞掉）。
            // 高手不会白交一刀：等他闪完再砍。低段位没这个纪律，照砍不误。
            // 万一别人（另一只假人、小怪）一直在他身上打，无敌帧就一直是满的——那也不能永远
            // 不砍，等够 {@link #MAX_INVULNERABLE_WAITS} tick 就照砍。
            return;
        }
        if (!this.ownerInvulnerable) {
            this.invulnerableWaits = 0;
        }
        if (++this.readyTicks == 1) {
            // Just got the owner in front of us: pick how long this difficulty needs to react.
            this.windup = this.tuning.attackDelay()
                    + (this.tuning.attackDelayJitter() > 0
                            ? this.random.nextInt(this.tuning.attackDelayJitter() + 1) : 0);
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 进入范围 t=" + this.ticks + " 起手=" + this.windup
                        + " 距离=" + String.format(Locale.ROOT, "%.2f", this.liveDistance()));
            }
        }
        if (this.readyTicks <= this.windup && !punishWindow) {
            // "看到"对手了，但手还没抬起来。这就是真人进入攻击范围后不会立刻出手的那零点几秒。
            // 例外是主人刚挥完刀：高手不会陪着对手一起愣，他压上去补这一刀。
            return;
        }
        if (this.player.getAttackStrengthScale(0.5F) < this.swingChargeTarget) {
            // Spam-clicking does not wait for a full charge: the target is re-rolled for every
            // swing between this difficulty's minimum and a full bar, so beginners hit softer.
            return;
        }
        // A real player misses: the crosshair is a little off, the click came early, the target
        // strafed. The fake used to hit with every single swing, which is the least human thing
        // it did, so a miss is rolled per swing and costs the same animation and cooldown.
        boolean whiff = this.random.nextFloat() < this.tuning.missChance();
        if (whiff) {
            this.whiffs++;
        }
        if (this.critPending) {
            this.critWait--;
            if (this.player.onGround() || this.critWait <= 0) {
                // Jumped into a ceiling / already landed: take the normal hit instead of waiting.
                this.critPending = false;
                this.player.fallDistance = 0.0F;
            } else if (this.player.getDeltaMovement().y >= 0.0D) {
                return; // still rising — the crit only counts on the way down
            } else if (this.player.fallDistance <= 0.0F) {
                // A real client reports its own fall distance with every movement packet, and the
                // server only tracks it from those packets. A fake player sends none, so
                // `fallDistance` stays 0 and vanilla refuses the critical (it requires > 0).
                // Emulate the value the client would have reported for a jump of this height.
                this.player.fallDistance = 0.3F;
            }
        }
        // A real client drops the shield before swinging; do the same so the next block is fresh.
        this.setBlocking(false);
        boolean fallingCrit = this.critPending
                && !this.player.onGround()
                && this.player.fallDistance > 0.0F
                && !this.player.isSprinting();
        // 疾跑撞击（0.14.0）：原版在"疾跑 + 蓄力 > 0.9"出手时额外给 0.5 击退
        // （{@code Player#attack}: {@code isSprinting() && flag} → {@code flag1} → 击退 +0.5），
        // 高手拿它把对手推出去、打断对方节奏、接下一套连击。以前假人只在 4.5 格外才开疾跑，
        // 真正贴身出手时永远是站着砍，所以每一刀都软绵绵的。
        // 和下落暴击互斥：原版暴击要求不疾跑，两个不能同时要。
        boolean sprintHit = !whiff
                && this.tuning.sprintHit()
                && this.weapon != Weapon.SPEAR
                && !this.critPending
                && this.player.getAttackStrengthScale(0.5F) >= this.common.sprintHitMinCharge()
                && (this.ceilingBlocksJump() || this.random.nextFloat() < this.common.sprintHitChance());
        if (sprintHit) {
            this.player.setSprinting(true);
            this.sprintHits++;
        }
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 出手 距离=" + String.format(Locale.ROOT, "%.2f", this.distance)
                    + "（实测 " + String.format(Locale.ROOT, "%.2f", this.liveDistance()) + "）"
                    + " 蓄力=" + String.format(Locale.ROOT, "%.2f", this.player.getAttackStrengthScale(0.5F))
                    + "/" + String.format(Locale.ROOT, "%.2f", this.swingChargeTarget)
                    + " t=" + this.ticks
                    + " 伤害=" + String.format(Locale.ROOT, "%.1f",
                            this.player.getAttributeValue(Attributes.ATTACK_DAMAGE))
                    + " 目标血=" + String.format(Locale.ROOT, "%.1f", this.owner.getHealth())
                    + " 挥空=" + whiff
                    + " 起手=" + this.windup
                    + " 预备=" + this.critPending
                    + " 空中=" + !this.player.onGround()
                    + " 下落=" + String.format(Locale.ROOT, "%.2f", this.player.fallDistance)
                    + " 疾跑=" + this.player.isSprinting()
                    + " 撞击=" + sprintHit
                    + " 抢刀=" + punishWindow
                    + " 暴击=" + fallingCrit);
        }
        if (this.player.getMainHandItem().is(Items.MACE)
                && !this.player.onGround() && !this.player.isFallFlying()
                && this.player.getDeltaMovement().y < 0.0D) {
            // The mace's smash is computed from the attacker's fall distance; a fake never has one
            // because it sends no movement packets. 1.6 is above the mace's 1.5 threshold.
            this.player.fallDistance = Math.max(this.player.fallDistance, 1.6F);
        }
        if (this.weapon == Weapon.SPEAR) {
            // Spears are "piercing weapons": a real client sends the STAB action, which casts a ray
            // and stabs whatever is along it. stabOwner() repeats that ray for the owner only, so a
            // wall stops the stab and the spear's own 2-4.5 block range decides the hit.
            if (!whiff) {
                this.stabOwner();
            }
        } else if (!whiff) {
            this.player.attack(this.owner);
        }
        if (punishWindow && this.readyTicks <= this.windup) {
            this.punishes++;
        }
        // Vanilla resets the attack-strength ticker in ServerGameMode#attack, which is the path a
        // real client's attack packet takes. A fake has no client and we call Player#attack
        // directly, so nothing reset it: getAttackStrengthScale() stayed at 1.0 and the fake
        // hammered attack() every other tick — the "twitchy, hits twice" feel — with the damage
        // only limited by the target's 10-tick hurt immunity. Reset it here so every swing has to
        // charge up exactly like a real player's.
        try {
            this.player.resetAttackStrengthTicker();
        } catch (Throwable t) {
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " 重置攻击冷却失败: " + t);
            }
        }
        this.player.swing(InteractionHand.MAIN_HAND);
        // A beginner stands there for a moment after a swing instead of clicking again the instant
        // the bar is full; the high grades are back in your face immediately.
        this.attackCooldown = Math.max(1, this.tuning.swingRecovery());
        // Every swing re-rolls how much charge it will wait for: a beginner releases early, a
        // try-hard waits for the full bar.
        this.swingChargeTarget = this.tuning.minCharge()
                + this.random.nextFloat() * (1.0F - this.tuning.minCharge());
        if (fallingCrit) {
            this.crits++;
        }
        // High grades back off while the weapon recharges instead of standing in the owner's face.
        this.kiteTicks = this.tuning.kite() ? 9 : 0;
        if (!whiff) {
            this.attacks++;
        }
    }

    /** Called when the mode is switched off; leaves the fake standing still and not blocking. */
    void cleanup() {
        this.setBlocking(false);
        this.cancelSpear();
        this.cancelConsumeUse();
        this.stopConsuming();
        this.cancelRanged();
        this.actions.pvpInput(0.0F, 0.0F, false, false);
        this.dodgeTicks = 0;
        this.kiteTicks = 0;
        this.critJumpNow = false;
        this.critPending = false;
        this.engaged = false;
        this.owner = null;
        this.aerial = false;
        this.gliding = false;
        this.farAwayTicks = 0;
        this.ownerSwingAge = NO_SWING;
        this.ownerSwingingLast = false;
        this.ownerInvulnerable = false;
        this.invulnerableWaits = 0;
        this.totemSwapSlot = -1;
        this.potionSwapSlot = -1;
        this.consumeSwapPendingSlot = -1;
    }

    // ------------------------------------------------------------ gear / weapons

    /**
     * Copies the owner's whole inventory (hotbar, main, armour, offhand) onto the fake.
     *
     * <p>Runs from the fake's tick. Deliberately goes through the Bukkit inventory rather than
     * {@code ((CraftPlayer) player).getHandle()}: Folia's {@code CraftEntity#getHandle()} performs a
     * tick-thread check on the <em>owner</em>, and if the owner happens to be in another region the
     * whole copy is aborted. Bukkit's inventory methods only touch the inventory container, which is
     * what "inherit the owner's gear" needs. The copied stacks are kept as the loadout, so a death +
     * respawn can put the same gear back.
     *
     * @return {@code true} when the owner was reachable and the copy ran; {@code false} when the
     *         owner is offline (the caller retries on the next tick)
     */
    private boolean inheritOwnerLoadout() {
        int copied = 0;
        boolean inherited = false;
        try {
            org.bukkit.entity.Player bukkit = Bukkit.getPlayer(this.ownerId);
            if (bukkit != null && bukkit.isOnline()) {
                var from = bukkit.getInventory();
                var to = this.player.getBukkitEntity().getInventory();
                for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
                    org.bukkit.inventory.ItemStack stack = from.getItem(slot);
                    if (this.noElytra && isElytraSlot(stack)) {
                        // --noely: whatever the owner wears or carries, the bot gets no elytra,
                        // so it cannot glide even after a respawn puts the loadout back.
                        to.setItem(slot, null);
                        continue;
                    }
                    if (stack == null || stack.isEmpty()) {
                        to.setItem(slot, null);
                    } else {
                        to.setItem(slot, stack.clone());
                        copied++;
                    }
                }
                to.setHeldItemSlot(from.getHeldItemSlot());
                inherited = true;
                if (FakeConnection.debugMessages) {
                    Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                            + " 继承了主人 " + this.ownerName + " 的物品 " + copied + " 件（含盔甲）"
                            + (this.noElytra ? "，已跳过鞘翅" : ""));
                }
            }
        } catch (Throwable t) {
            // The owner vanished mid-copy or the inventory was refused: keep the current gear.
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " 继承主人 " + this.ownerName + " 的物品失败: " + t);
            }
        }
        this.snapshotInventory();
        return inherited;
    }

    /**
     * Whether this stack is a glider that {@code --noely} must not hand over.
     *
     * <p>Every slot counts, not just the chest slot: the owner's elytra normally sits in a hotbar
     * or backpack slot (that is where {@code /give} puts it), and {@link #equipGlider()} would move
     * it onto the chest at the first sign of a flying owner. Filtering it at the copy step is what
     * makes the bot unable to glide even after a respawn restores the loadout.
     */
    private static boolean isElytraSlot(org.bukkit.inventory.ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return LivingEntity.canGlideUsing(org.bukkit.craftbukkit.inventory.CraftItemStack
                    .asNMSCopy(stack), EquipmentSlot.CHEST);
        } catch (Throwable t) {
            // CraftItemStack not reachable: fall back to a plain type check.
            return stack.getType() == org.bukkit.Material.ELYTRA;
        }
    }

    /** Remembers the fake's current inventory as the loadout that a respawn restores. */
    private void snapshotInventory() {
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            ItemStack stack = this.player.getInventory().getItem(slot);
            this.loadout[slot] = stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
        }
    }

    /** Re-reads the main hand so a weapon handed over mid-fight is used immediately. */
    private void refreshWeapon() {
        ItemStack stack = this.player.getMainHandItem();
        if (stack.isEmpty()) {
            this.weapon = Weapon.MELEE;
            return;
        }
        if (stack.has(DataComponents.PIERCING_WEAPON)) {
            this.weapon = this.tuning.spear() ? Weapon.SPEAR : Weapon.MELEE;
        } else if (stack.is(Items.BOW)) {
            this.weapon = this.hasAmmo(stack) ? Weapon.BOW : Weapon.MELEE;
        } else if (stack.is(Items.CROSSBOW)) {
            this.weapon = CrossbowItem.isCharged(stack) || this.hasAmmo(stack)
                    ? Weapon.CROSSBOW : Weapon.MELEE;
        } else {
            // Tridents are swung, never thrown: a thrown trident leaves the fake empty-handed in
            // the middle of a duel.
            this.weapon = Weapon.MELEE;
        }
    }

    private boolean hasAmmo(ItemStack weaponStack) {
        try {
            return !this.player.getProjectile(weaponStack).isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------- weapon choice

    /**
     * Picks what the fake should hold right now, and swaps it in only when the swap is free.
     *
     * <p>Every swap costs something: a bow draw is thrown away, a charged swing is missed, and for
     * a tick the fake is not blocking. That is exactly how a bot used to die — it spent the fight
     * in its inventory. So the rules are defensive first:
     *
     * <ul>
     *   <li>getting hit / getting rushed pulls a ranged weapon out of the hand immediately, and
     *       blocks ranged weapons for {@link #RANGED_LOCKOUT_TICKS};</li>
     *   <li>swapping between two melee weapons waits for the swing cooldown, so a ready hit is
     *       never traded for a hotbar swap;</li>
     *   <li>taking a bow out needs enough room to finish the draw before the owner arrives
     *       ({@link #safeDrawDistance()}), otherwise it is the sword again;</li>
     *   <li>a nearly finished draw is released instead of cancelled, so the swap still deals
     *       damage.</li>
     * </ul>
     */
    private void considerSwitch() {
        if (this.owner == null) {
            return;
        }
        Choice before = this.currentChoice();
        Choice want = this.chooseWeapon();
        if (want == before) {
            return;
        }
        // Empty hands are never a "wait for the swing" state. A firework rocket, a wind charge or
        // an empty bucket left over from the aerial code is not a weapon, so the swap must not be
        // held back by the swing window: that is the "降落后只会赤手空拳" symptom.
        boolean emptyHanded = before == Choice.FIST;
        boolean leavingRanged = before.isRanged() && !want.isRanged();
        // Dropping a bow for a sword is an emergency and never waits. Everything else has to fit
        // into a window where nothing is lost.
        if (!emptyHanded && !leavingRanged && this.switchCooldown > 0) {
            return;
        }
        if (!emptyHanded && !leavingRanged && !want.isRanged() && !this.meleeSwitchWindow()) {
            return;
        }
        if (!this.hasUsable(want)) {
            return;
        }
        this.switchCooldown = leavingRanged ? 10 : 6;
        if (this.findChoice(want, 0, 8) < 0) {
            // 要用的武器在背包里而不是快捷栏：开背包拿出来的时间也要算上。
            this.switchCooldown = Math.max(this.switchCooldown, this.tuning.inventorySwapTicks());
        }
        if (leavingRanged) {
            this.rangedLockout = this.common.rangedLockoutTicks();
        }
        this.abandonRanged();
        if (!this.switchTo(want)) {
            return;
        }
        this.refreshWeapon();
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 换武器 " + before + " -> " + want
                    + " 距离=" + String.format(Locale.ROOT, "%.2f", this.distance)
                    + " 接近=" + String.format(Locale.ROOT, "%.2f", this.closingSpeed)
                    + " 主人举盾=" + this.ownerBlocking
                    + " 受击=" + this.hurtRecently);
        }
    }

    private Choice chooseWeapon() {
        Choice current = this.currentChoice();
        double d = this.distance;
        // The mace's falling smash is worth far more than a sword swing, and the wind-charge
        // launch only works with the mace already in hand — take it out whenever either is on.
        // A raised shield still needs the axe first, so the mace never preempts a shield break.
        if (!this.ownerBlocking && this.hasUsable(Choice.MACE) && this.maceOpportunity()) {
            return Choice.MACE;
        }
        if (this.ownerBlocking) {
            // Arrows are blocked and a spear thrust is blocked too; only an axe disables the shield.
            if (this.hasUsable(Choice.AXE)) {
                return Choice.AXE;
            }
            if (d <= 4.5D && this.spearUsable()) {
                return Choice.SPEAR;
            }
        } else {
            boolean sight = this.hasSight();
            // 0.13.3: 远程武器不再是"这一刻够远就换"，而是"他已经躲了一阵子"。
            // farAwayTicks 只在主人连续待在 RANGED_ENGAGE_DISTANCE 以外、而且没往假人这边冲
            // 的时候累加；一靠近或者一冲过来就清零。所以主人正常拉扯、贴身对砍的时候，假人
            // 会一直用近战追人，只有对方真的跑到远处躲着（3 秒）才拉弓。
            boolean farEnough = this.farAwayTicks >= this.common.rangedPatienceTicks();
            // A draw takes 20+ ticks. Only take the bow out when the owner cannot be on top of the
            // fake before the arrow leaves; a drawing bot that gets rushed is a free kill.
            double safe = this.safeDrawDistance();
            boolean keepRanged = current.isRanged() && sight
                    && this.rangedLockout <= 0
                    && this.farAwayTicks > 0
                    && d >= this.keepRangedDistance();
            boolean takeRanged = sight
                    && this.rangedLockout <= 0
                    && this.hurtRecently <= 0
                    && farEnough
                    && d >= safe
                    && this.canRetreat();
            if (keepRanged || takeRanged) {
                if (this.hasUsable(Choice.BOW)) {
                    return Choice.BOW;
                }
                if (this.hasUsable(Choice.CROSSBOW)) {
                    return Choice.CROSSBOW;
                }
            }
            // The spear reaches further than a sword; keep it while inside that band instead of
            // bouncing between the two at the exact threshold.
            double spearDistance = current == Choice.SPEAR ? 2.8D : 3.6D;
            if (d >= spearDistance && this.spearUsable()) {
                return Choice.SPEAR;
            }
        }
        if (this.hasUsable(Choice.SWORD)) {
            return Choice.SWORD;
        }
        if (this.hasUsable(Choice.AXE)) {
            return Choice.AXE;
        }
        if (this.hasUsable(Choice.TRIDENT)) {
            return Choice.TRIDENT;
        }
        if (this.hasUsable(Choice.MACE)) {
            return Choice.MACE;
        }
        if (this.spearUsable()) {
            return Choice.SPEAR;
        }
        return Choice.FIST;
    }

    /** Whether a mace swing would be a smash (or the wind-charge launch is available). */
    private boolean maceOpportunity() {
        if (this.maceJumpTicks > 0) {
            return true;
        }
        if (!this.player.onGround()) {
            return this.player.getDeltaMovement().y < 0.0D
                    && this.owner != null
                    && this.player.getY() > this.owner.getY() + 1.0D
                    && this.distance <= 4.5D;
        }
        return this.maceCooldown <= 0
                && this.findItem(Items.WIND_CHARGE) != null
                && this.distance >= this.common.maceComboMinDistance()
                && this.distance <= this.common.maceComboMaxDistance();
    }

    /**
     * Two melee weapons are swapped while the swing is recharging, never instead of a ready hit:
     * hotbar fumbling is what made the fake lose fights it was winning. Out of reach there is
     * nothing to lose, so the swap is always allowed there.
     */
    private boolean meleeSwitchWindow() {
        if (this.distance > this.attackReach() + 0.5D) {
            return true;
        }
        // A weapon that cannot land right now must not hold the hand hostage: a spear at point
        // blank (below its 2-block minimum) or a swing through a wall never spends the charge, so
        // waiting for "attack strength < 0.85" would leave the fake stuck with the wrong item
        // forever. That is the "有时候他不会自动切换剑" symptom.
        if (!this.hasSight()) {
            return true;
        }
        if (this.weapon == Weapon.SPEAR && !this.spearCanReach()) {
            return true;
        }
        return this.player.getAttackStrengthScale(0.5F) < 0.85F;
    }

    /**
     * How far away the owner has to be for a full draw to finish before contact.
     *
     * <p>Sword reach plus a couple of blocks, plus whatever ground the owner covers during the draw
     * at its current approach speed. A bow pulled at six blocks against a sprinting player is a
     * dead bot.
     */
    private double safeDrawDistance() {
        double draw = switch (this.weapon) {
            case CROSSBOW -> this.common.crossbowDrawTicks();
            case TRIDENT -> this.common.tridentDrawTicks();
            default -> this.common.bowDrawTicks();
        };
        double closing = Math.max(0.0D, this.closingSpeed);
        double needed = this.attackReach() + 1.5D + closing * draw;
        return Math.max(6.5D, Math.min(14.0D, needed));
    }

    /** Below this distance the ranged weapon in hand has become a liability. */
    private double keepRangedDistance() {
        double closing = Math.max(0.0D, this.closingSpeed);
        return Math.min(9.0D, this.common.rangedAbortDistance() + closing * 24.0D);
    }

    /** Room to back off while drawing; a wall right behind the fake makes a bow pointless. */
    private boolean canRetreat() {
        return this.canWalk(-1.0D);
    }

    private Choice currentChoice() {
        return this.classify(this.player.getMainHandItem());
    }

    private Choice classify(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Choice.FIST;
        }
        if (stack.is(Items.BOW)) {
            return Choice.BOW;
        }
        if (stack.is(Items.CROSSBOW)) {
            return Choice.CROSSBOW;
        }
        if (stack.is(Items.TRIDENT)) {
            return Choice.TRIDENT;
        }
        if (stack.has(DataComponents.PIERCING_WEAPON)) {
            return Choice.SPEAR;
        }
        if (stack.is(Items.MACE)) {
            return Choice.MACE;
        }
        if (stack.is(ItemTags.SWORDS)) {
            return Choice.SWORD;
        }
        if (stack.is(ItemTags.AXES)) {
            return Choice.AXE;
        }
        return Choice.FIST;
    }

    /** Whether a spear may be picked at all (pvpbot.yml: difficulty.<n>.spear). */
    private boolean spearUsable() {
        return this.tuning.spear() && this.hasUsable(Choice.SPEAR);
    }

    private boolean hasUsable(Choice choice) {
        return this.findChoice(choice, 0, 8) >= 0 || this.findChoice(choice, 9, 35) >= 0;
    }

    /**
     * Finds a slot holding something that can fill {@code choice}. Bows and crossbows only count
     * when they have ammunition (or a crossbow is already charged).
     */
    private int findChoice(Choice choice, int from, int to) {
        var inventory = this.player.getInventory();
        for (int slot = from; slot <= to && slot < INVENTORY_SLOTS; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty() || this.classify(stack) != choice) {
                continue;
            }
            if (choice == Choice.BOW && !this.hasAmmo(stack)) {
                continue;
            }
            if (choice == Choice.CROSSBOW
                    && !CrossbowItem.isCharged(stack) && !this.hasAmmo(stack)) {
                continue;
            }
            return slot;
        }
        return -1;
    }

    /**
     * Moves the wanted item into the main hand. A hotbar slot is preferred (that is what a real
     * player can reach); otherwise the item is swapped out of the main inventory into the currently
     * selected hotbar slot. Never touches the offhand, so the shield stays where it is.
     */
    private boolean switchTo(Choice want) {
        var inventory = this.player.getInventory();
        int current = inventory.getSelectedSlot();
        int hotbar = this.findChoice(want, 0, 8);
        if (hotbar >= 0) {
            if (hotbar != current) {
                inventory.setSelectedSlot(hotbar);
            }
            return true;
        }
        int storage = this.findChoice(want, 9, 35);
        if (storage < 0) {
            return false;
        }
        ItemStack desired = inventory.getItem(storage);
        ItemStack previous = inventory.getItem(current);
        inventory.setItem(current, desired);
        inventory.setItem(storage, previous.isEmpty() ? ItemStack.EMPTY : previous);
        inventory.setSelectedSlot(current);
        return true;
    }

    /** Line of sight to the owner, used to stop the fake shooting arrows into a wall. */
    private boolean hasSight() {
        if (this.owner == null) {
            return false;
        }
        try {
            return this.player.hasLineOfSight(this.owner);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Melee reach of the held item: a spear's attack-range component is longer than the default
     * entity interaction range, so the fake has to start swinging earlier when it holds one.
     */
    private double attackReach() {
        double reach = this.player.entityInteractionRange();
        try {
            reach = Math.max(reach, this.player.entityAttackRange().maxRange());
        } catch (Throwable ignored) {
            // Older item set without an attack range: keep the vanilla value.
        }
        return reach;
    }

    /**
     * Distance to the owner measured right now, instead of {@link #distance}, which only refreshes
     * once every {@code reactionTicks} ticks.
     */
    private double liveDistance() {
        if (this.owner == null) {
            return Double.MAX_VALUE;
        }
        try {
            return this.player.distanceTo(this.owner);
        } catch (Throwable t) {
            return this.distance;
        }
    }

    /**
     * Whether the owner is inside the held item's reach <em>at this instant</em>.
     *
     * <p>Same measurement a client's attack ray makes: from the fake's eyes to the owner's hitbox,
     * so the far edge of the box still counts and a target several blocks away never does. Vanilla
     * does not re-check melee distance on the server (the client is trusted with it), so this is the
     * only thing between the fake and a reach hack — hence the live measurement: the cached
     * {@link #distance} is up to 14 ticks old, and in that window a knocked-back owner moves far
     * enough that the fake swung a second time from five blocks away.
     */
    private boolean inMeleeReach() {
        if (this.owner == null) {
            return false;
        }
        try {
            // reachMargin is "how far inside the vanilla reach this difficulty insists on being":
            // a beginner swings only when the target is properly in their face, not balanced on
            // the far edge of a 3-block reach, which is what made every hit look like a reach hack.
            double reach = this.attackReach() - this.tuning.reachMargin() + 0.05D;
            double toBox = this.owner.getBoundingBox()
                    .distanceToSqr(this.player.getEyePosition(1.0F));
            return toBox <= reach * reach;
        } catch (Throwable t) {
            // A fork without these accessors: fall back to the centre distance of this sense pass.
            return this.distance <= this.attackReach() - this.tuning.reachMargin();
        }
    }

    /** One tick of bow / crossbow / trident handling: draw, aim, release, cooldown. */
    private void tickRanged() {
        if (!this.engaged || this.owner == null
                || this.owner.isCreative() || this.owner.isSpectator() || !this.owner.isAlive()
                || !this.mayTouch(this.owner)) {
            this.cancelRanged();
            this.critPending = false;
            return;
        }
        if (this.rangedCooldown > 0) {
            this.rangedCooldown--;
            return;
        }
        ItemStack stack = this.player.getMainHandItem();
        if (stack.isEmpty()) {
            this.cancelRanged();
            return;
        }
        if (this.itemOnCooldown(stack)) {
            // The server put this bow / crossbow / trident on cooldown. Drawing it anyway would
            // bypass the same gate ServerPlayerGameMode#useItem applies to a real player.
            this.cancelRanged();
            this.rangedLockout = this.common.rangedLockoutTicks();
            return;
        }
        if (this.player.isUsingItem()) {
            this.rangedCharge++;
            int needed = Math.max(1, switch (this.weapon) {
                case BOW -> 20;
                case CROSSBOW -> CrossbowItem.getChargeDuration(stack, this.player);
                case TRIDENT -> 10;
                default -> 0;
            });
            // The owner got too close to keep drawing: a player lets the arrow go and pulls the
            // sword, instead of finishing a draw while being hit. A half-charged arrow still hurts;
            // a cancelled one does nothing, so only cancel when the shot is too weak to matter.
            boolean rushed = this.distance < this.keepRangedDistance()
                    || (this.player.hurtTime > 0 && this.distance < 5.5D);
            if (this.rangedCharge >= needed) {
                this.releaseShot(needed);
            } else if (rushed) {
                if (this.rangedCharge >= this.releaseCharge()) {
                    this.releaseShot(needed);
                } else {
                    this.cancelRanged();
                    this.rangedLockout = this.common.rangedLockoutTicks();
                }
            }
            return;
        }
        if (this.weapon == Weapon.CROSSBOW && CrossbowItem.isCharged(stack)) {
            // A charged crossbow fires on the next "use", exactly like a real right click.
            this.player.gameMode.useItem(this.player, (ServerLevel) this.player.level(),
                    stack, InteractionHand.MAIN_HAND);
            this.rangedCooldown = 10;
            this.shots++;
            return;
        }
        this.player.startUsingItem(InteractionHand.MAIN_HAND);
        this.rangedCharge = 0;
    }

    /** Lets the arrow / bolt / trident go. */
    private void releaseShot(int needed) {
        int remaining = this.player.getUseItemRemainingTicks();
        this.player.releaseUsingItem();
        this.rangedCooldown = this.weapon == Weapon.CROSSBOW ? 10 : 8;
        this.shots++;
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 远程 武器=" + this.weapon + " 距离="
                    + String.format(Locale.ROOT, "%.2f", this.distance)
                    + " 蓄力=" + this.rangedCharge + "/" + needed
                    + " 剩余=" + remaining
                    + " 偏航=" + String.format(Locale.ROOT, "%.1f", this.player.getYRot())
                    + " 俯仰=" + String.format(Locale.ROOT, "%.1f", this.player.getXRot())
                    + " 已射=" + this.shots);
        }
    }

    /**
     * Partial charge that is still worth firing. A bow at 60% does real damage; a crossbow does
     * nothing at all until it is fully charged, so it keeps its full charge time.
     */
    private int releaseCharge() {
        return switch (this.weapon) {
            case CROSSBOW -> Math.max(1, CrossbowItem.getChargeDuration(
                    this.player.getMainHandItem(), this.player));
            case TRIDENT -> 6;
            default -> 12;
        };
    }

    /**
     * Puts a ranged weapon away: a nearly finished draw is released first, because that arrow is
     * already paid for and the swap has to happen either way.
     */
    private void abandonRanged() {
        if (this.weapon.ranged() && this.player.isUsingItem()
                && this.rangedCharge >= this.releaseCharge()) {
            this.releaseShot(this.releaseCharge());
            return;
        }
        this.cancelRanged();
    }

    /** Drops a draw without firing (target gone, mode stopped, food started). */
    private void cancelRanged() {
        if (this.player.isUsingItem() && this.weapon.ranged()) {
            this.player.stopUsingItem();
        }
        this.rangedCharge = 0;
        this.rangedCooldown = 0;
    }

    /**
     * Hits the owner with the held spear's piercing weapon component.
     *
     * <p>{@code PiercingWeapon#attack} runs the whole ray and hits every entity in it; the fake is
     * only ever allowed to hit its owner, so the per-entity stab is called directly with the same
     * arguments the component uses. {@link #spearCanReach()} repeats the component's own block clip
     * first: a spear that only takes {@code Player#attack} reach into account stabbed straight
     * through walls, which vanilla never does (the stab is a ray that a block stops).
     */
    private void stabOwner() {
        try {
            PiercingWeapon piercing = this.player.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
            if (piercing == null) {
                this.player.attack(this.owner);
                return;
            }
            if (!this.spearCanReach()) {
                // Wall in the way, or the owner is closer than the spear's 2-block minimum reach.
                return;
            }
            float damage = (float) this.player.getAttributeValue(Attributes.ATTACK_DAMAGE);
            this.player.stabAttack(EquipmentSlot.MAINHAND, this.owner, damage, true,
                    piercing.dealsKnockback(), piercing.dismounts());
            this.player.onAttack();
            this.player.lungeForwardMaybe();
            piercing.makeSound(this.player);
        } catch (Throwable t) {
            this.player.attack(this.owner);
        }
    }

    /**
     * Whether a spear stab would actually reach the owner right now.
     *
     * <p>Uses the vanilla ray/clip, so the 2.0-4.5 block {@code AttackRange} and any block between
     * the two are respected — the same test {@code PiercingWeapon#attack} performs before it stabs.
     */
    private boolean spearCanReach() {
        if (this.owner == null) {
            return false;
        }
        try {
            var hits = ProjectileUtil.getHitEntitiesAlong(this.player, this.player.entityAttackRange(),
                    entity -> entity == this.owner, ClipContext.Block.COLLIDER);
            if (hits.right().isEmpty()) {
                return false;
            }
            for (var hit : hits.right().get()) {
                if (hit.getEntity() == this.owner) {
                    return true;
                }
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    /**
     * Whether the item in hand is on a cooldown a real client would obey.
     *
     * <p>Every item use in this class calls {@code startUsingItem} directly, which skips the vanilla
     * {@code ServerPlayerGameMode#useItem} gate that checks {@code Player#getCooldowns()}. A server
     * rule (or a {@code use_cooldown} component) therefore had no effect on the fake: it kept eating
     * bread on a 15-second cooldown, kept drawing bows and kept raising a just-disabled shield.
     */
    private boolean itemOnCooldown(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return this.player.getCooldowns().isOnCooldown(stack);
        } catch (Throwable t) {
            // A fork without the cooldown API: behave like a client that has no cooldown information.
            return false;
        }
    }

    /**
     * Raises and lowers the spear. A spear is a kinetic weapon: holding right-click runs a damage
     * ray every tick, and the ray only hurts while the attacker is actually moving fast enough
     * ({@code KineticWeapon.Condition}, 4.6 blocks/s for damage). So the fake charges in with the
     * spear up, then drops it to stab when the charge window is over or the target is too close.
     */
    private void tickSpear() {
        if (!this.tuning.spear()) {
            return;
        }
        if (this.weapon != Weapon.SPEAR) {
            this.cancelSpear();
            return;
        }
        ItemStack stack = this.player.getMainHandItem();
        KineticWeapon kinetic = stack.isEmpty() ? null : stack.get(DataComponents.KINETIC_WEAPON);
        if (kinetic == null || this.owner == null || this.consuming
                || !this.owner.isAlive() || this.owner.isCreative() || this.owner.isSpectator()) {
            this.cancelSpear();
            return;
        }
        // The kinetic ray starts at the eyes and follows the head rotation: keep facing the owner.
        this.aimAt(this.owner);
        this.look();
        boolean sight = this.hasSight();
        boolean usable = !this.itemOnCooldown(stack);
        if (this.spearCharging) {
            this.spearChargeTicks++;
            boolean tooClose = this.distance < this.common.spearMinDistance();
            boolean tooFar = this.distance > (this.gliding ? 16.0D : this.common.spearRaiseDistance() + 1.5D);
            if (!this.player.isUsingItem() || !sight || tooClose || tooFar || !usable
                    || this.spearChargeTicks > this.common.spearChargeTicks()) {
                this.cancelSpear();
            }
            return;
        }
        if (this.spearCooldown > 0 || !sight || !usable) {
            return;
        }
        double raiseMin = this.gliding ? this.common.spearMinDistance() : this.common.spearRaiseMinDistance();
        double raiseMax = this.gliding ? 12.0D : this.common.spearRaiseDistance();
        if (this.distance < raiseMin || this.distance > raiseMax) {
            return;
        }
        this.setBlocking(false);
        this.player.startUsingItem(InteractionHand.MAIN_HAND);
        this.spearCharging = true;
        this.spearChargeTicks = 0;
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp spear-up dist=" + String.format(Locale.ROOT, "%.2f", this.distance));
        }
    }

    /** Drops the spear and starts the short break before it may be raised again. */
    private void cancelSpear() {
        if (this.spearCharging) {
            if (this.player.isUsingItem()) {
                this.player.stopUsingItem();
            }
            this.spearCharging = false;
            this.spearChargeTicks = 0;
            this.spearCooldown = this.common.spearRaiseCooldownTicks();
        }
    }

    // ---------------------------------------------------------------- aerial

    /**
     * One tick of "the owner is flying": take off with the elytra, chase, boost with fireworks,
     * couch the spear in the air, or (without an elytra) dodge the dive.
     *
     * <p>Called from {@link #beforeTick()} after the spear and before {@link #move()}, because the
     * gliding physics read the fake's rotation and delta movement.
     */
    private void tickAerial() {
        if (this.fireworkCooldown > 0) {
            this.fireworkCooldown--;
        }
        if (this.windCooldown > 0) {
            this.windCooldown--;
        }
        if (this.takeoffCooldown > 0) {
            this.takeoffCooldown--;
        }
        if (this.aerialDodgeTicks > 0) {
            this.aerialDodgeTicks--;
        }
        if (this.gliding && (!this.player.isFallFlying() || this.player.onGround())) {
            this.gliding = false;
        }
        if (this.owner == null) {
            this.aerial = false;
            return;
        }
        boolean ownerAir = this.ownerAirborne();
        this.aerial = ownerAir;
        if (!ownerAir) {
            if (this.gliding) {
                // The owner landed: come down *onto* them. A fixed dive pitch converts all the
                // height into speed and the fake sails past the owner — the "降落后飞走/不回来"
                // symptom — so keep the nose pointed at the owner (who is below: that is already
                // a nose-down aim) and stop burning fireworks. The glide then spirals down onto
                // the landing spot instead of overshooting it.
                this.steerGlide(false);
            }
            return;
        }
        boolean hasGlider = LivingEntity.canGlideUsing(
                this.player.getItemBySlot(EquipmentSlot.CHEST), EquipmentSlot.CHEST);
        if (this.noElytra) {
            // --noely is absolute: an elytra put on the bot by hand (or left over from before the
            // flag existed) is taken off, so the bot never takes off no matter where it came from.
            if (hasGlider) {
                this.stripElytra();
            }
            this.dodgeAerial();
            return;
        }
        if (!this.elytraChase) {
            // This difficulty keeps the elytra it copied but does not chase with it.
            this.dodgeAerial();
            return;
        }
        if (!hasGlider) {
            // An elytra sitting anywhere in the inventory is worth nothing: the glide check only
            // looks at the equipment slots. Put it on the chest before giving up on flight.
            hasGlider = this.equipGlider();
        }
        if (!hasGlider) {
            this.dodgeAerial();
            return;
        }
        if (!this.gliding) {
            if (this.player.onGround()) {
                // A client cannot open the elytra from the ground; jump first, then glide.
                if (this.takeoffCooldown <= 0) {
                    this.player.setDeltaMovement(this.player.getDeltaMovement().add(0.0D, 0.85D, 0.0D));
                    this.player.hurtMarked = true;
                    this.takeoffCooldown = this.common.aerialTakeoffCooldownTicks();
                }
                return;
            }
            if (this.player.tryToStartFallFlying()) {
                this.gliding = true;
                this.fireworkCooldown = 0;
            }
            return;
        }
        // Gliding: keep the nose on the owner, level out near the ground, boost when slow.
        this.steerGlide(this.player.getY() - this.owner.getY() > 6.0D);
        if (this.fireworkCooldown <= 0 && this.needsBoost()) {
            this.boostGlide();
        }
        // A wind charge thrown from the air knocks the owner out of the sky.
        if (this.windCooldown <= 0 && !this.player.isUsingItem()
                && this.distance > 3.0D && this.distance < 22.0D && this.hasSight()) {
            this.throwWindCharge(this.owner);
        }
    }

    /**
     * Moves an elytra from the inventory onto the chest slot, swapping whatever was worn.
     *
     * <p>The server's glide check ({@code LivingEntity#canGlideUsing}) only inspects equipment
     * slots, so an elytra in the backpack never lets the fake fly — exactly what happened before
     * this: the owner's elytra was inherited into a normal inventory slot and the bot stayed on
     * the ground. The chest item goes back into the slot the elytra came from.
     *
     * @return {@code true} when the chest slot now holds something that can glide
     */
    private boolean equipGlider() {
        if (this.noElytra) {
            // --noely: never take an elytra out of the inventory. The caller falls through to
            // dodgeAerial(), so an airborne owner is met on the ground rather than chased.
            return false;
        }
        try {
            var inventory = this.player.getInventory();
            for (int slot = 0; slot < 36; slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (stack.isEmpty() || !LivingEntity.canGlideUsing(stack, EquipmentSlot.CHEST)) {
                    continue;
                }
                ItemStack chest = this.player.getItemBySlot(EquipmentSlot.CHEST);
                this.player.setItemSlot(EquipmentSlot.CHEST, stack.copy());
                inventory.setItem(slot, chest.isEmpty() ? ItemStack.EMPTY : chest);
                this.switchCooldown = Math.max(this.switchCooldown, 6);
                if (FakeConnection.debugMessages) {
                    Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                            + " pvp equip-elytra slot=" + slot);
                }
                return LivingEntity.canGlideUsing(
                        this.player.getItemBySlot(EquipmentSlot.CHEST), EquipmentSlot.CHEST);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Takes a glider off the chest slot for {@code --noely} and stops any glide in progress.
     *
     * <p>Also clears the firework / wind-charge cooldowns: after this the bot is a ground fighter,
     * and a leftover cooldown would only delay its next dodge.
     */
    private void stripElytra() {
        try {
            ItemStack chest = this.player.getItemBySlot(EquipmentSlot.CHEST);
            if (chest.isEmpty()) {
                return;
            }
            // Put the item back in the first free inventory slot instead of deleting it.
            var inventory = this.player.getInventory();
            boolean returned = false;
            for (int slot = 0; slot < 36; slot++) {
                if (inventory.getItem(slot).isEmpty()) {
                    inventory.setItem(slot, chest.copy());
                    returned = true;
                    break;
                }
            }
            this.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            if (this.gliding) {
                this.gliding = false;
                this.player.stopFallFlying();
            }
            this.switchCooldown = Math.max(this.switchCooldown, 6);
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 禁用鞘翅：已脱下胸甲槽的滑翔物（放回背包: " + returned + "）");
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * One tick of the mace/wind-charge combo: throw a wind charge at the fake's own feet to get
     * launched into the air, then let the mace's falling smash land on the owner.
     *
     * <p>Only runs on the ground and outside the elytra path; the wind charge itself is the same
     * vanilla item a player uses, so the knockback is the real explosion, not a teleport.
     */
    private void tickMaceCombo() {
        if (this.maceCooldown > 0) {
            this.maceCooldown--;
        }
        if (this.maceJumpTicks > 0) {
            this.maceJumpTicks--;
        }
        if (!this.engaged || this.owner == null || this.consuming || this.gliding) {
            return;
        }
        if (this.owner.isCreative() || this.owner.isSpectator() || !this.owner.isAlive()) {
            return;
        }
        if (this.maceJumpTicks > 0) {
            // In the air after the launch: keep the crosshair on the owner so the smash connects.
            this.aimAt(this.owner);
            this.look();
            return;
        }
        if (this.maceCooldown > 0 || !this.hasUsable(Choice.MACE)) {
            return;
        }
        if (this.distance < this.common.maceComboMinDistance() || this.distance > this.common.maceComboMaxDistance()) {
            return;
        }
        if (this.player.isFallFlying() || this.gliding) {
            return;
        }
        if (!this.player.onGround() && this.player.getDeltaMovement().y < -0.4D) {
            // Already falling fast: let the smash happen instead of wasting a rocket.
            return;
        }
        int windSlot = this.findItemSlot(Items.WIND_CHARGE);
        if (windSlot < 0 || this.itemOnCooldown(this.player.getInventory().getItem(windSlot))) {
            return;
        }
        try {
            // A client aiming straight down throws the charge into its own feet; the explosion
            // launches the thrower upward, which is the whole point of the combo. WindChargeItem
            // consumes the main-hand stack, so the charge must be selected while it is thrown and
            // the mace selected again right after.
            this.selectSlot(windSlot);
            this.player.setYRot(this.aimYaw);
            this.player.setYHeadRot(this.aimYaw);
            this.player.setXRot(90.0F);
            this.player.gameMode.useItem(this.player, (ServerLevel) this.player.level(),
                    this.player.getMainHandItem(), InteractionHand.MAIN_HAND);
            // Put the mace back, whether it lives in the hotbar or in the backpack (switchTo
            // handles the storage swap). Without this the hand keeps the leftover wind charge.
            this.switchTo(Choice.MACE);
            this.refreshWeapon();
            this.maceJumpTicks = this.common.maceJumpTicks();
            this.maceCooldown = this.tuning.maceCooldown();
            this.kiteTicks = 0;
            this.dodgeTicks = 0;
            this.cancelSpear();
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp mace-launch dist=" + String.format(Locale.ROOT, "%.2f", this.distance));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Selects a hotbar slot, swapping a storage item in first when needed.
     *
     * <p>Item use reads the main hand, so anything that "uses a stack" (wind charge, firework)
     * must be in the hand rather than merely in the backpack.
     */
    private void selectSlot(int slot) {
        var inventory = this.player.getInventory();
        if (slot < 0 || slot >= INVENTORY_SLOTS) {
            return;
        }
        if (slot <= 8) {
            inventory.setSelectedSlot(slot);
            return;
        }
        int current = inventory.getSelectedSlot();
        ItemStack desired = inventory.getItem(slot);
        ItemStack previous = inventory.getItem(current);
        inventory.setItem(current, desired);
        inventory.setItem(slot, previous.isEmpty() ? ItemStack.EMPTY : previous);
        inventory.setSelectedSlot(current);
    }

    /** Whether the owner is flying or clearly above the fake without standing on the ground. */
    private boolean ownerAirborne() {
        if (this.owner == null) {
            return false;
        }
        try {
            if (this.owner.isFallFlying() || this.owner.getAbilities().flying) {
                return true;
            }
            if (this.owner.onGround() || this.owner.isPassenger()) {
                return false;
            }
            return this.owner.getY() - this.player.getY() > 8.0D;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Points the elytra at the owner.
     *
     * <p>Elytra flight is steered entirely by the look direction on the server: pitching down
     * dives and gains speed, pitching up climbs and bleeds it. The fake therefore has to aim with
     * a pilot's pitch, not with the combat pitch used on the ground.
     */
    private void steerGlide(boolean dive) {
        this.steerGlideTo(this.owner, dive);
    }

    /** Steers the glide at a target (used while the owner is out of chase range but still online). */
    private void steerGlideTo(Player target) {
        this.steerGlideTo(target, false);
    }

    private void steerGlideTo(Player target, boolean dive) {
        if (target == null) {
            return;
        }
        try {
            Vec3 eye = this.player.getEyePosition(1.0F);
            Vec3 to = target.getEyePosition(1.0F);
            double dx = to.x - eye.x;
            double dy = to.y - eye.y;
            double dz = to.z - eye.z;
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
            float error = this.tuning.aimError() * 0.5F;
            float pitch;
            if (dive) {
                pitch = 25.0F;
            } else {
                // Aim at the owner: above -> nose up (negative pitch), below -> dive a little.
                pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(horizontal, 0.5D)));
            }
            if (this.player.getY() - this.groundHeight() < this.common.aerialLevelHeight()) {
                pitch = Math.min(pitch, -12.0F); // flare out before touching the ground
            }
            this.player.setYRot(yaw + (this.random.nextFloat() * 2.0F - 1.0F) * error);
            this.player.setXRot(Math.max(-80.0F, Math.min(70.0F, pitch)));
            this.player.setYHeadRot(this.player.getYRot());
        } catch (Throwable ignored) {
        }
    }

    /** Ground height under the fake, for the flare-out check (best effort, capped at 12 blocks). */
    private double groundHeight() {
        try {
            ServerLevel level = (ServerLevel) this.player.level();
            BlockPos pos = this.player.blockPosition();
            for (int dy = 0; dy <= 12; dy++) {
                BlockPos at = pos.below(dy);
                BlockState state = level.getBlockState(at);
                if (!state.getCollisionShape(level, at).isEmpty()
                        || !state.getFluidState().isEmpty()) {
                    return at.getY() + 1.0D;
                }
            }
        } catch (Throwable ignored) {
        }
        return this.player.getY() - 12.0D;
    }

    private boolean needsBoost() {
        double speed = this.player.getDeltaMovement().horizontalDistance();
        return speed < this.common.aerialBoostSpeed()
                || this.distance > this.common.aerialBoostDistance()
                || this.player.getY() - this.owner.getY() > 8.0D
                || this.player.horizontalCollision;
    }

    /** Right-clicks a firework rocket while gliding: vanilla spawns the attached rocket and boosts. */
    private void boostGlide() {
        int slot = this.findItemSlot(Items.FIREWORK_ROCKET);
        if (slot < 0) {
            return;
        }
        var inventory = this.player.getInventory();
        if (this.itemOnCooldown(inventory.getItem(slot))) {
            return;
        }
        int previous = inventory.getSelectedSlot();
        try {
            // FireworkRocketItem#use reads the stack in the given hand, not the one it is called
            // on: a rocket sitting in the backpack did nothing at all, and the "air-boost" log
            // lied about it. Put the rocket in the hand first and give the hand back afterwards.
            this.selectSlot(slot);
            this.player.gameMode.useItem(this.player, (ServerLevel) this.player.level(),
                    this.player.getMainHandItem(), InteractionHand.MAIN_HAND);
            this.fireworkCooldown = this.tuning.elytraBoostCooldownTicks();
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp air-boost dist=" + String.format(Locale.ROOT, "%.1f", this.distance));
            }
        } catch (Throwable ignored) {
        } finally {
            this.restoreSelected(slot, previous);
        }
    }

    /**
     * Puts the previously held hotbar slot back after {@link #selectSlot(int)} was used for a
     * short item use (a firework rocket, a water bucket). For a storage slot the swap is undone,
     * which returns the weapon to the hand instead of leaving the helper item in it.
     */
    private void restoreSelected(int usedSlot, int previousSelected) {
        if (usedSlot < 0 || usedSlot >= INVENTORY_SLOTS) {
            return;
        }
        try {
            if (usedSlot <= 8) {
                if (previousSelected >= 0 && previousSelected <= 8) {
                    this.player.getInventory().setSelectedSlot(previousSelected);
                }
            } else {
                this.selectSlot(usedSlot);
                if (previousSelected >= 0 && previousSelected <= 8) {
                    this.player.getInventory().setSelectedSlot(previousSelected);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Throws a wind charge at the owner (used while gliding and as anti-air). */
    private void throwWindCharge(Player target) {
        int slot = this.findItemSlot(Items.WIND_CHARGE);
        var inventory = this.player.getInventory();
        if (slot < 0 || this.itemOnCooldown(inventory.getItem(slot))) {
            return;
        }
        int previous = inventory.getSelectedSlot();
        try {
            // WindChargeItem#use consumes whatever is in the main hand, not the stack that was
            // passed in — so the charge has to actually be selected first, or the bot eats its
            // weapon instead (that is also how the mace kept vanishing).
            this.selectSlot(slot);
            this.aimAt(target);
            this.look();
            this.player.gameMode.useItem(this.player, (ServerLevel) this.player.level(),
                    this.player.getMainHandItem(), InteractionHand.MAIN_HAND);
            this.windCooldown = this.common.aerialWindChargeCooldownTicks();
        } catch (Throwable ignored) {
        } finally {
            // Give the hand back: otherwise the fake lands still holding a wind charge instead of
            // a weapon ("降落后只会赤手空拳").
            this.restoreSelected(slot, previous);
        }
    }

    /**
     * The owner is flying and the fake has no elytra: do not jump into the air, dodge the dives.
     *
     * <p>Stays under the owner's flight path but keeps moving sideways, raises the shield when a
     * dive gets close and throws a wind charge when the owner comes back into range.
     */
    private void dodgeAerial() {
        if (this.aerialDodgeTicks <= 0) {
            this.aerialDodgeTicks = 10 + this.random.nextInt(10);
            this.strafeDir = -this.strafeDir;
        }
        if (this.distance < 7.0D && this.owner != null && this.owner.getY() > this.player.getY() + 2.0D) {
            // A dive is coming: sidestep and get the shield up.
            this.startDodge(0.9F);
        }
        if (this.windCooldown <= 0 && this.distance > 4.0D && this.distance < 18.0D && this.hasSight()) {
            this.throwWindCharge(this.owner);
        }
    }

    /**
     * Fall-damage insurance for the moments the fake is not gliding (knocked into the air, elytra
     * broke, jumped off a ledge). A water bucket under the feet resets the fall, and a slow-falling
     * potion would too; without either the fake just takes the landing.
     */
    private void ensureSafeLanding() {
        if (this.player.onGround() || this.player.isFallFlying() || this.gliding) {
            return;
        }
        if (this.player.fallDistance < 3.0F) {
            return;
        }
        if (this.player.hasEffect(MobEffects.SLOW_FALLING)) {
            return;
        }
        int bucketSlot = this.findItemSlot(Items.WATER_BUCKET);
        if (bucketSlot < 0) {
            return;
        }
        var inventory = this.player.getInventory();
        if (this.itemOnCooldown(inventory.getItem(bucketSlot))) {
            return;
        }
        int previous = inventory.getSelectedSlot();
        try {
            ServerLevel level = (ServerLevel) this.player.level();
            BlockPos feet = BlockPos.containing(this.player.getX(), this.player.getY(), this.player.getZ());
            BlockPos ground = null;
            for (int dy = 0; dy <= 6; dy++) {
                BlockPos at = feet.below(dy);
                BlockState state = level.getBlockState(at);
                if (!state.getFluidState().isEmpty()) {
                    return; // already falling into water
                }
                if (!state.getCollisionShape(level, at).isEmpty()) {
                    ground = at;
                    break;
                }
            }
            if (ground == null) {
                return;
            }
            BlockPos water = ground.above();
            BlockHitResult hit = new BlockHitResult(Vec3.atBottomCenterOf(water), Direction.UP, ground, false);
            // Same rule as the firework: BucketItem#useOn reads the hand, and a successful pour
            // puts the empty bucket into that hand. Select the bucket first, then give the hand back.
            this.selectSlot(bucketSlot);
            this.player.gameMode.useItemOn(this.player, level, this.player.getMainHandItem(),
                    InteractionHand.MAIN_HAND, hit);
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp water-land fall=" + String.format(Locale.ROOT, "%.1f", this.player.fallDistance));
            }
        } catch (Throwable ignored) {
        } finally {
            this.restoreSelected(bucketSlot, previous);
        }
    }

    /** First inventory slot holding {@code item}, or {@code null}. */
    private ItemStack findItem(Item item) {
        int slot = this.findItemSlot(item);
        return slot < 0 ? null : this.player.getInventory().getItem(slot);
    }

    /** Inventory slot (0-40) holding {@code item}, or {@code -1}. */
    private int findItemSlot(Item item) {
        var inventory = this.player.getInventory();
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                return slot;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- auto-eat

    /**
     * Starts eating below {@link #EAT_HEALTH_FRACTION} of max health and ends the meal when the
     * vanilla use state ends. Food is picked by nutrition (golden apples first when badly hurt) and
     * moved into the selected hotbar slot, because a fake cannot open its inventory.
     *
     * <p>0.13.3: 喝药水和吃东西共用这一个状态，因为服务端只有"正在使用物品"这一个槽：盾牌、
     * 拉弓、举矛和喝药水抢的是同一个位置。药水优先——瞬间治疗是战斗中唯一来得及的回血手段，
     * buff 药水在效果快消失时也要主动补。
     */
    private void updateConsuming() {
        if (this.consuming) {
            if (this.player.isDeadOrDying() || this.player.isRemoved()) {
                this.stopConsuming();
                return;
            }
            if (!this.player.isUsingItem()) {
                if (FakeConnection.debugMessages) {
                    Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                            + " pvp 用完 " + this.consumingName + "，血量="
                            + String.format(Locale.ROOT, "%.1f", this.player.getHealth()));
                }
                this.stopConsuming();
                this.consumeCooldown = this.common.consumeCooldownTicks();
                return;
            }
            if (++this.consumeTicks > this.common.consumeTimeoutTicks()) {
                this.cancelConsumeUse();
                this.stopConsuming();
                this.consumeCooldown = this.common.consumeCooldownTicks();
            }
            return;
        }
        if (this.consumeSwapPendingSlot >= 0) {
            // 决定吃东西 / 喝药之后要花 inventory-swap-ticks 从背包里拿出来。
            if (this.ticks < this.consumeSwapPendingAt) {
                return;
            }
            int ready = this.consumeSwapPendingSlot;
            this.consumeSwapPendingSlot = -1;
            this.startConsuming(ready);
            return;
        }
        if (this.consumeCooldown > 0) {
            this.consumeCooldown--;
            return;
        }
        if (this.player.isDeadOrDying()) {
            return;
        }
        // 1. 药水：低血量先喝治疗，安全的时候补 buff。
        int potion = this.chooseDrinkSlot();
        if (potion >= 0) {
            this.beginConsumeSwap(potion);
            return;
        }
        // 2. 食物：饿了才吃。
        if (this.player.getHealth() > this.player.getMaxHealth() * this.common.eatHealthFraction()) {
            return;
        }
        this.beginConsumeSwap(this.chooseFoodSlot());
    }

    /**
     * 决定吃 / 喝之后先"开背包"：等 {@code inventory-swap-ticks} 再真正换进主手。
     *
     * <p>零延迟时直接换，保持老行为（也是 pvpbot.yml 里把这一项设成 0 的效果）。
     */
    private void beginConsumeSwap(int slot) {
        if (slot < 0 || slot >= INVENTORY_SLOTS) {
            this.consumeCooldown = this.common.consumeCooldownTicks();
            return;
        }
        int swap = this.tuning.inventorySwapTicks();
        if (swap <= 0) {
            this.startConsuming(slot);
            return;
        }
        this.consumeSwapPendingSlot = slot;
        this.consumeSwapPendingAt = this.ticks + swap;
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 打开背包拿食物/药水（槽位 " + slot + "，" + swap + " tick 后使用）");
        }
    }

    /** True while an inventory swap is in progress and the fake therefore cannot attack. */
    private boolean swappingItem() {
        return (this.totemSwapSlot >= 0 && this.ticks < this.totemSwapAt)
                || (this.potionSwapSlot >= 0 && this.ticks < this.potionSwapAt)
                || (this.consumeSwapPendingSlot >= 0 && this.ticks < this.consumeSwapPendingAt);
    }

    /**
     * Moves the item in {@code slot} into the selected hotbar slot and starts using it.
     *
     * @param slot food or drinkable-potion slot, or {@code -1} when nothing is worth consuming
     */
    private void startConsuming(int slot) {
        this.consumeSwapPendingSlot = -1;
        if (slot < 0 || slot >= INVENTORY_SLOTS) {
            // Nothing edible / drinkable (or every candidate was on cooldown): stop retrying
            // every tick.
            this.consumeCooldown = this.common.consumeCooldownTicks();
            return;
        }
        ItemStack candidate = this.player.getInventory().getItem(slot);
        if (candidate.isEmpty() || this.itemOnCooldown(candidate)
                || !(candidate.has(DataComponents.FOOD) || candidate.is(Items.POTION))) {
            // The server put this item on cooldown (a 15-second bread rule, a use_cooldown
            // component, …). A real client's right click does nothing, so the fake must not use it.
            this.consumeCooldown = this.common.consumeCooldownTicks();
            return;
        }
        this.setBlocking(false);
        this.cancelRanged();
        this.cancelSpear();
        if (this.player.isUsingItem()) {
            this.player.stopUsingItem();
        }
        var inventory = this.player.getInventory();
        int selected = inventory.getSelectedSlot();
        this.consumePreviousSelected = selected;
        this.consumeSwapSlot = -1;
        if (slot >= 0 && slot <= 8) {
            // Food / potion is already in the hotbar: just select it.
            inventory.setSelectedSlot(slot);
        } else {
            // It sits in the main inventory / offhand: swap it into the selected hotbar slot and
            // remember where it came from, so the weapon goes back into the hand afterwards.
            ItemStack item = inventory.getItem(slot);
            ItemStack previous = inventory.getItem(selected);
            inventory.setItem(selected, item);
            inventory.setItem(slot, previous.isEmpty() ? ItemStack.EMPTY : previous);
            inventory.setSelectedSlot(selected);
            this.consumeSwapSlot = slot;
        }
        ItemStack held = this.player.getMainHandItem();
        if (held.isEmpty() || !(held.has(DataComponents.FOOD) || held.is(Items.POTION))) {
            this.consumeCooldown = this.common.consumeCooldownTicks();
            return;
        }
        this.player.startUsingItem(InteractionHand.MAIN_HAND);
        this.consuming = true;
        this.consumeTicks = 0;
        this.consumingName = held.getHoverName().getString();
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 开始用 " + this.consumingName + " 槽位=" + selected
                    + " 血量=" + String.format(Locale.ROOT, "%.1f", this.player.getHealth())
                    + " 距离=" + String.format(Locale.ROOT, "%.2f", this.distance));
        }
    }

    /**
     * Best edible slot in the inventory, or {@code -1}.
     *
     * <p>Normal food (bread, meat, …) is used first; golden apples are kept for emergencies
     * (health below {@link #GOLDEN_APPLE_HEALTH_FRACTION}) or when nothing normal can be eaten
     * (full hunger and only always-edible food is allowed). Harmful food is the very last resort.
     */
    private int chooseFoodSlot() {
        FoodData data = this.player.getFoodData();
        var inventory = this.player.getInventory();
        boolean critical = this.player.getHealth()
                <= this.player.getMaxHealth() * this.common.goldenAppleHealthFraction();
        int bestNormal = -1;
        int bestNormalScore = Integer.MIN_VALUE;
        int bestGolden = -1;
        int bestGoldenScore = Integer.MIN_VALUE;
        int bestHarmful = -1;
        int bestHarmfulScore = Integer.MIN_VALUE;
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            if (slot >= 36 && slot <= 39) {
                continue; // armour slots never hold food
            }
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty() || this.itemOnCooldown(stack)) {
                // On a cooldown a real right click does nothing, so this food is not a candidate.
                continue;
            }
            FoodProperties food = stack.get(DataComponents.FOOD);
            if (food == null || food.nutrition() <= 0) {
                continue;
            }
            if (!data.needsFood() && !food.canAlwaysEat()) {
                continue;
            }
            int score = food.nutrition() * 2 + (int) (food.saturation() * 2);
            boolean golden = stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
            boolean harmful = stack.is(Items.ROTTEN_FLESH) || stack.is(Items.SPIDER_EYE)
                    || stack.is(Items.POISONOUS_POTATO) || stack.is(Items.PUFFERFISH);
            if (golden) {
                if (score > bestGoldenScore) {
                    bestGoldenScore = score;
                    bestGolden = slot;
                }
            } else if (harmful) {
                if (score > bestHarmfulScore) {
                    bestHarmfulScore = score;
                    bestHarmful = slot;
                }
            } else if (score > bestNormalScore) {
                bestNormalScore = score;
                bestNormal = slot;
            }
        }
        if (critical && bestGolden >= 0) {
            return bestGolden;
        }
        if (bestNormal >= 0) {
            return bestNormal;
        }
        if (bestGolden >= 0) {
            return bestGolden;
        }
        return bestHarmful;
    }

    /** Backs away from the owner while the bottle / food goes down, then stands still when safe. */
    private void fleeWhileConsuming() {
        float forward = 0.0F;
        float strafe = 0.0F;
        boolean jump = false;
        if (this.engaged && this.owner != null && this.distance < this.common.eatFleeDistance()) {
            if (this.canWalk(-1.0D)) {
                forward = -1.0F;
            }
            strafe = this.strafeDir * 0.45F;
        }
        if (forward != 0.0F && this.player.horizontalCollision) {
            jump = true;
        }
        if (this.player.isInWater() || this.player.isInLava()) {
            jump = true;
        }
        this.actions.pvpInput(forward, strafe, jump, false);
    }

    /** Ends the consuming state without touching the use state (the caller owns that). */
    private void stopConsuming() {
        this.consuming = false;
        this.consumeTicks = 0;
        this.consumingName = "";
        this.restoreAfterConsuming();
    }

    /**
     * Puts the weapon / previous hotbar slot back once the meal is over.
     *
     * <p>Without this the food (or the empty bottle the potion left behind) would stay in the main
     * hand after being used — the swap into the selected slot replaced whatever was held — and the
     * fake would keep punching with an apple.
     */
    private void restoreAfterConsuming() {
        var inventory = this.player.getInventory();
        int selected = inventory.getSelectedSlot();
        if (this.consumeSwapSlot >= 0 && this.consumeSwapSlot != selected
                && this.consumeSwapSlot < INVENTORY_SLOTS) {
            ItemStack used = inventory.getItem(selected);
            ItemStack original = inventory.getItem(this.consumeSwapSlot);
            inventory.setItem(selected, original.isEmpty() ? ItemStack.EMPTY : original);
            inventory.setItem(this.consumeSwapSlot, used.isEmpty() ? ItemStack.EMPTY : used);
        }
        if (this.consumePreviousSelected >= 0 && this.consumePreviousSelected <= 8) {
            inventory.setSelectedSlot(this.consumePreviousSelected);
        }
        this.consumeSwapSlot = -1;
        this.consumePreviousSelected = -1;
    }

    private void cancelConsumeUse() {
        if (this.player.isUsingItem()) {
            this.player.stopUsingItem();
        }
    }

    // --------------------------------------------------------------- auto-potion

    /** 这瓶药水是对自己有用、对对手有用，还是（混合 / 无效果）别碰。 */
    private enum PotionRole {
        SELF,
        HOSTILE,
        NONE
    }

    private static PotionRole potionRole(ItemStack stack) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return PotionRole.NONE;
        }
        boolean beneficial = false;
        boolean harmful = false;
        for (MobEffectInstance instance : contents.getAllEffects()) {
            if (instance.getEffect().value().isBeneficial()) {
                beneficial = true;
            } else {
                harmful = true;
            }
        }
        if (beneficial && !harmful) {
            return PotionRole.SELF;
        }
        // 混合药水（自定义的、带副作用的）不拿来赌：喝错一瓶比不喝更亏。
        return harmful && !beneficial ? PotionRole.HOSTILE : PotionRole.NONE;
    }

    /** 这瓶药水里有没有某个效果（例如瞬间治疗药水只有它）。 */
    private static boolean hasPotionEffect(ItemStack stack, Holder<MobEffect> effect) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return false;
        }
        for (MobEffectInstance instance : contents.getAllEffects()) {
            if (instance.getEffect().value() == effect.value()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 这瓶药水是不是全是瞬间效果（瞬间治疗 / 瞬间伤害）。
     *
     * <p>瞬间效果没有持续时间，所以 {@link #potionWorthwhile} 永远说"值得用"——满血时喝治疗药水
     * 就是纯浪费。补 buff 的那一轮因此把这类药水排除掉，只有血量低时才轮到它们。
     */
    private static boolean potionAllInstant(ItemStack stack) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return false;
        }
        boolean any = false;
        for (MobEffectInstance instance : contents.getAllEffects()) {
            any = true;
            if (!instance.getEffect().value().isInstantenous()) {
                return false;
            }
        }
        return any;
    }

    /**
     * 这瓶药水现在值不值得用：身上没有这个效果，或者效果快没了（{@link #POTION_REFRESH_TICKS}）。
     *
     * <p>{@code subject} 是要吃效果的人——给自己上 buff 时是假人，给对手扔 debuff 时是主人。
     */
    private boolean potionWorthwhile(ItemStack stack, LivingEntity subject, boolean beneficial) {
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null) {
            return false;
        }
        for (MobEffectInstance wanted : contents.getAllEffects()) {
            MobEffect effect = wanted.getEffect().value();
            if (effect.isBeneficial() != beneficial) {
                continue;
            }
            if (effect.isInstantenous()) {
                // 瞬间治疗 / 瞬间伤害没有持续时间，每次用都有意义。
                return true;
            }
            MobEffectInstance have;
            try {
                have = subject.getEffect(wanted.getEffect());
            } catch (Throwable t) {
                // 在 Folia 上读别的区域里的对手可能失败：宁可扔一瓶也别永远不扔。
                return true;
            }
            if (have == null) {
                return true;
            }
            if (have.getDuration() > this.common.potionRefreshTicks()) {
                continue; // 这个效果还够久，不用补
            }
            if (have.getAmplifier() > wanted.getAmplifier()) {
                continue; // 身上是更强的，别用弱的覆盖
            }
            return true;
        }
        return false;
    }

    /**
     * 找出一个适合现在用的药水槽位，{@code -1} 表示没有。
     *
     * @param drinkable  {@code true} 找可饮用的（{@code POTION}），{@code false} 找溅射的
     *                   （{@code SPLASH_POTION}）
     * @param role       这瓶是要给自己的还是给对手的
     * @param beneficial {@code true} 只看有益效果，{@code false} 只看有害效果
     * @param subject    效果落在谁身上
     * @param healOnly   只看带瞬间治疗的药水
     * @param skipInstant 跳过纯瞬间药水（补 buff 时用，别拿治疗药水当水喝）
     */
    private int findPotion(boolean drinkable, PotionRole role, boolean beneficial,
                           LivingEntity subject, boolean healOnly, boolean skipInstant) {
        if (subject == null) {
            return -1;
        }
        var inventory = this.player.getInventory();
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            if (slot >= 36 && slot <= 39) {
                continue; // armour slots never hold potions
            }
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty() || this.itemOnCooldown(stack)) {
                continue;
            }
            if (drinkable ? !stack.is(Items.POTION) : !stack.is(Items.SPLASH_POTION)) {
                continue;
            }
            if (potionRole(stack) != role) {
                continue;
            }
            if (healOnly && !hasPotionEffect(stack, MobEffects.INSTANT_HEALTH)) {
                continue;
            }
            if (skipInstant && potionAllInstant(stack)) {
                continue;
            }
            if (!this.potionWorthwhile(stack, subject, beneficial)) {
                continue;
            }
            return slot;
        }
        return -1;
    }

    /** 现在该喝哪瓶药水；{@code -1} 表示不喝。 */
    private int chooseDrinkSlot() {
        boolean low = this.player.getHealth()
                <= this.player.getMaxHealth() * this.common.potionHealHealthFraction();
        if (low) {
            // 先救命：瞬间治疗比任何 buff 都值钱。
            int heal = this.findPotion(true, PotionRole.SELF, true, this.player, true, false);
            if (heal >= 0) {
                return heal;
            }
        }
        // buff 药水要站定 1.6 秒才喝完，贴脸乱战的时候先用刀，除非血量已经很低。
        boolean calm = !this.engaged || this.distance >= 5.0D;
        if (!calm && !low) {
            return -1;
        }
        return this.findPotion(true, PotionRole.SELF, true, this.player, false, true);
    }

    /** 该往自己脚下扔哪瓶溅射药水；{@code -1} 表示不扔。 */
    private int chooseSelfSplashSlot() {
        boolean low = this.player.getHealth()
                <= this.player.getMaxHealth() * this.common.potionHealHealthFraction();
        if (low) {
            int heal = this.findPotion(false, PotionRole.SELF, true, this.player, true, false);
            if (heal >= 0) {
                return heal;
            }
        }
        return this.findPotion(false, PotionRole.SELF, true, this.player, false, true);
    }

    /** 该往对手身上扔哪瓶 debuff 药水；{@code -1} 表示不扔。 */
    private int chooseOwnerSplashSlot() {
        if (!this.engaged || this.owner == null
                || this.distance > this.common.potionThrowDistance() || !this.hasSight()) {
            return -1;
        }
        return this.findPotion(false, PotionRole.HOSTILE, false, this.owner, false, false);
    }

    /**
     * 扔药水：先考虑削对手（缓慢、虚弱、中毒…），再考虑给自己上 buff。
     *
     * <p>投掷和饮用分开：溅射药水一 tick 就出手，不用站着；饮用要在原地喝 1.6 秒，交给
     * {@link #updateConsuming()}。
     */
    private void tickPotionThrow() {
        if (this.potionCooldown > 0) {
            this.potionCooldown--;
            return;
        }
        if (!this.engaged || this.owner == null || this.player.isUsingItem()) {
            // 拉弓、举盾、喝药水的时候腾不出手扔瓶子。
            return;
        }
        if (this.potionSwapSlot >= 0) {
            // 上次决定扔药水后"开背包换物品"的时间还没走完。
            if (this.ticks < this.potionSwapAt) {
                return;
            }
            int ready = this.potionSwapSlot;
            boolean atOwner = this.potionSwapAtOwner;
            this.potionSwapSlot = -1;
            if (ready < 0 || ready >= INVENTORY_SLOTS
                    || !this.player.getInventory().getItem(ready).is(Items.SPLASH_POTION)) {
                return;
            }
            if (this.throwPotion(ready, atOwner)) {
                this.potionCooldown = this.common.potionCooldownTicks();
            }
            return;
        }
        int slot = this.chooseOwnerSplashSlot();
        boolean atOwner = slot >= 0;
        if (!atOwner) {
            slot = this.chooseSelfSplashSlot();
        }
        if (slot < 0) {
            return;
        }
        int swap = this.tuning.inventorySwapTicks();
        if (swap > 0) {
            this.potionSwapSlot = slot;
            this.potionSwapAtOwner = atOwner;
            this.potionSwapAt = this.ticks + swap;
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 打开背包拿药水（槽位 " + slot + "，" + swap + " tick 后扔）");
            }
            return;
        }
        if (!this.throwPotion(slot, atOwner)) {
            return;
        }
        this.potionCooldown = this.common.potionCooldownTicks();
    }

    /**
     * 把第 {@code slot} 格的溅射药水扔出去：{@code atOwner} 时瞄准主人，否则对着脚下砸（溅自己）。
     *
     * @return {@code true} 当药水真的离手了
     */
    private boolean throwPotion(int slot, boolean atOwner) {
        var inventory = this.player.getInventory();
        int selected = inventory.getSelectedSlot();
        boolean moved = slot != selected;
        if (moved) {
            ItemStack potion = inventory.getItem(slot);
            ItemStack previous = inventory.getItem(selected);
            inventory.setItem(selected, potion);
            inventory.setItem(slot, previous.isEmpty() ? ItemStack.EMPTY : previous);
            inventory.setSelectedSlot(selected);
        }
        ItemStack held = this.player.getMainHandItem();
        if (held.isEmpty() || !held.is(Items.SPLASH_POTION)) {
            this.undoPotionSwap(selected, slot, moved);
            return false;
        }
        String name = held.getHoverName().getString();
        // 投掷物按出手那一瞬间的朝向飞：打对手就瞄人，给自己上 buff 就低头砸脚。
        if (atOwner) {
            this.aimAt(this.owner);
            this.player.setYRot(this.aimYaw);
            this.player.setXRot(this.aimPitch);
            this.player.setYHeadRot(this.aimYaw);
        } else {
            this.player.setXRot(85.0F);
        }
        boolean thrown;
        try {
            // 和真客户端一样走 ServerPlayerGameMode#useItem：生成投掷物、扣掉物品、
            // 触发 PlayerLaunchProjectileEvent、遵守物品冷却，全在这一条路径里。
            this.player.gameMode.useItem(this.player, (ServerLevel) this.player.level(),
                    held, InteractionHand.MAIN_HAND);
            thrown = true;
        } catch (Throwable t) {
            thrown = false;
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 扔药水失败: " + t);
            }
        }
        // 视角还回去：下一次 look() 会重新对准主人。
        this.player.setYRot(this.aimYaw);
        this.player.setXRot(this.aimPitch);
        this.player.setYHeadRot(this.aimYaw);
        this.undoPotionSwap(selected, slot, moved);
        if (thrown && FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 扔药水 " + (atOwner ? "给主人" : "给自己")
                    + " 药水=" + name
                    + " 距离=" + String.format(Locale.ROOT, "%.2f", this.distance)
                    + " 血量=" + String.format(Locale.ROOT, "%.1f", this.player.getHealth()));
        }
        return thrown;
    }

    /** 把临时换到主手的药水换回原槽位（药水可能已经被消耗掉，此时原槽位留空）。 */
    private void undoPotionSwap(int selected, int slot, boolean moved) {
        if (!moved) {
            return;
        }
        var inventory = this.player.getInventory();
        ItemStack potion = inventory.getItem(selected);
        ItemStack original = inventory.getItem(slot);
        inventory.setItem(selected, original.isEmpty() ? ItemStack.EMPTY : original);
        inventory.setItem(slot, potion.isEmpty() ? ItemStack.EMPTY : potion);
        inventory.setSelectedSlot(selected);
    }

    // -------------------------------------------------------------------- totem

    /**
     * 把不死图腾换到副手（0.13.3）。
     *
     * <p>原版的死亡保护只检查两只手（{@code LivingEntity#checkTotemDeathProtection} 遍历
     * {@code InteractionHand.values()}），背包里的图腾不会触发。假人不会开背包，所以这里替它
     * 把图腾挪到副手：
     * <ul>
     *   <li>副手已经是图腾：不动；</li>
     *   <li>副手是盾牌：不动——盾和副手图腾抢同一个格子，有盾的流派优先保盾；</li>
     *   <li>手上 / 背包里有图腾：整组换进副手，原来的副手物品换回那个槽位，不凭空丢东西。</li>
     * </ul>
     */
    private void tickTotem() {
        if (this.totemCheckTicks > 0) {
            this.totemCheckTicks--;
            return;
        }
        this.totemCheckTicks = this.common.totemCheckInterval();
        if (this.player.isDeadOrDying() || this.player.isUsingItem()) {
            // 换手会打断正在喝的东西 / 拉开的弓 / 举起的盾。
            return;
        }
        var inventory = this.player.getInventory();
        ItemStack offhand = inventory.getItem(OFFHAND_SLOT);
        if (!offhand.isEmpty() && offhand.is(Items.TOTEM_OF_UNDYING)) {
            this.totemSwapSlot = -1;
            return;
        }
        if (!offhand.isEmpty() && offhand.has(DataComponents.BLOCKS_ATTACKS)) {
            this.totemSwapSlot = -1;
            return;
        }
        if (this.totemSwapSlot >= 0) {
            // 上一次"开背包换图腾"的时间还没走完。
            if (this.ticks < this.totemSwapAt) {
                return;
            }
            int ready = this.totemSwapSlot;
            this.totemSwapSlot = -1;
            if (ready < 0 || ready >= INVENTORY_SLOTS || ready == OFFHAND_SLOT
                    || (ready >= 36 && ready <= 39)
                    || !inventory.getItem(ready).is(Items.TOTEM_OF_UNDYING)) {
                return;
            }
            this.moveTotemToOffhand(ready);
            return;
        }
        int slot = this.findItemSlot(Items.TOTEM_OF_UNDYING);
        if (slot < 0 || slot == OFFHAND_SLOT || (slot >= 36 && slot <= 39)) {
            return;
        }
        int swap = this.tuning.inventorySwapTicks();
        if (swap > 0) {
            this.totemSwapSlot = slot;
            this.totemSwapAt = this.ticks + swap;
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 打开背包换图腾（槽位 " + slot + "，" + swap + " tick 后到位）");
            }
            return;
        }
        this.moveTotemToOffhand(slot);
    }

    /** Performs the totem swap (no delay); only called once the inventory time has elapsed. */
    private void moveTotemToOffhand(int slot) {
        var inventory = this.player.getInventory();
        ItemStack offhand = inventory.getItem(OFFHAND_SLOT);
        if (slot < 0 || slot >= INVENTORY_SLOTS || slot == OFFHAND_SLOT) {
            return;
        }
        if (!inventory.getItem(slot).is(Items.TOTEM_OF_UNDYING)) {
            return;
        }
        ItemStack totem = inventory.getItem(slot).copy();
        inventory.setItem(OFFHAND_SLOT, totem);
        inventory.setItem(slot, offhand.isEmpty() ? ItemStack.EMPTY : offhand.copy());
        // 副手里的东西变了，盾牌可能在手上而不是副手了。
        this.shieldHand = findShield(this.player);
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 图腾换到副手（来自槽位 " + slot + "）");
        }
    }

    // ---------------------------------------------------------------- sensing

    /** The owner's server-side handle when they are online and alive, or {@code null}. */
    private Player lookupOwner() {
        try {
            org.bukkit.entity.Player bukkit = Bukkit.getPlayer(this.ownerId);
            if (bukkit == null || !bukkit.isOnline()) {
                return null;
            }
            Player handle = ((CraftPlayer) bukkit).getHandle();
            return handle.isRemoved() || !handle.isAlive() ? null : handle;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Refreshes only the owner's distance on the ticks between two full sense passes.
     *
     * <p>Everything the reaction delay is meant to blunt (aim, shield, dodge, weapon choice) still
     * waits for {@link #sense()}; the position itself does not, because otherwise the fake judged
     * reach on a distance up to {@code reactionTicks} old: it hit a retreating owner from five
     * blocks and then stood still for a second until the next pass noticed the gap.
     */
    private void trackPosition() {
        if (!this.engaged || this.owner == null) {
            return;
        }
        try {
            this.distance = this.player.distanceTo(this.owner);
        } catch (Throwable ignored) {
            // Another region owns the owner right now: keep the last known distance.
        }
        this.updateFarAway();
        this.trackOwnerSwing();
    }

    /**
     * 每 tick 读一次主人的"挥砍动作"：{@code LivingEntity#swinging} 的上升沿就是这一刀起手的时刻。
     *
     * <p>这是真人打架时唯一看得见、也唯一要读的东西——对手抬手了，接下来十几 tick 他的武器都在
     * 重新蓄力，那就是我的空窗。不经过 {@code sense()} 的反应延迟，因为这是"看"而不是"反应"，
     * 和 {@link #trackPosition()} 里刷新的距离同一个道理；真正的决断（压上去、抢刀）仍然由
     * {@link #afterTick()} 按难度分档去用。
     *
     * <p>{@code hurtTime} 顺手一起读：受击无敌帧是"这一刀会被原版吞掉"的信号，见 {@link #afterTick()}。
     */
    private void trackOwnerSwing() {
        if (!this.engaged || this.owner == null) {
            this.ownerSwingAge = NO_SWING;
            this.ownerSwingingLast = false;
            this.ownerInvulnerable = false;
            return;
        }
        boolean swinging;
        int hurtTime;
        float charge;
        try {
            swinging = this.owner.swinging;
            hurtTime = this.owner.hurtTime;
            charge = this.owner.getAttackStrengthScale(0.5F);
        } catch (Throwable t) {
            return;
        }
        if (swinging && !this.ownerSwingingLast) {
            this.ownerSwingAge = 0;
        } else if (this.ownerSwingAge < NO_SWING) {
            this.ownerSwingAge++;
        }
        this.ownerSwingingLast = swinging;
        this.ownerInvulnerable = hurtTime > 0;
        this.ownerCharge = charge;
    }

    /** 主人这一刀刚挥完、武器还空着：这是我能抢刀的空窗（见 {@link #this.common.punishWindowTicks()}）。 */
    private boolean punishWindow() {
        return this.tuning.punishWindow()
                && this.ownerSwingAge <= this.common.punishWindowTicks()
                && this.ownerCharge < this.common.punishChargeMax();
    }

    /**
     * 头顶是不是被挡着——挡着就跳不起来，也就没有下落暴击。
     *
     * <p>原版起跳只能升高约 1.25 格，脑袋（1.8 格）上面再加一整块方块时根本没有下落距离。以前
     * {@link #prepareCrit()} 在矿洞/室内照样起跳，白等两个 tick 再改回普通攻击；现在这种地方
     * 直接改成疾跑撞击。
     */
    private boolean ceilingBlocksJump() {
        try {
            ServerLevel level = (ServerLevel) this.player.level();
            return !level.getBlockState(this.player.blockPosition().above(2)).isAir();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Counts how long the owner has been "away for good": far enough that a bow is worth drawing,
     * in sight, and not coming towards the fake.
     *
     * <p>0.13.3: 这个计数器就是"追人还是打远程"的唯一依据。以前每次 sense 都只看当前距离，
     * 主人退到 10 格喘口气，假人就收刀拉弓；几秒后主人再贴回来，假人才开始追——看起来就像
     * 该追的时候不追。现在要连续 {@link #RANGED_PATIENCE_TICKS} 都满足条件才算数。
     *
     * <p>Runs every tick (from {@link #trackPosition()}), so the timer is in real ticks and not in
     * {@code reactionTicks} units — a grade-1 bot should not need four seconds just because it
     * reacts slowly.
     */
    private void updateFarAway() {
        if (!this.engaged || this.owner == null
                || this.distance < this.common.rangedEngageDistance()
                || this.closingSpeed > this.common.rangedClosingTolerance()
                || !this.hasSight()) {
            this.farAwayTicks = 0;
            return;
        }
        if (this.farAwayTicks < this.common.rangedPatienceTicks()) {
            this.farAwayTicks++;
        }
    }

    private void sense() {
        // Kept before the reset below: the approach speed is measured against the previous pass.
        double previousDistance = this.lastDistance;
        this.owner = null;
        this.engaged = false;
        this.ownerBlocking = false;
        this.distance = Double.MAX_VALUE;
        // Owner gone / too far: forget the approach trend. A stale "he is sprinting at me" would
        // otherwise survive the break and keep the bow in the bag forever.
        this.lastDistance = Double.MAX_VALUE;
        this.closingSpeed = 0.0D;
        this.farAwayTicks = 0;
        this.ownerSwingAge = NO_SWING;
        this.ownerSwingingLast = false;
        this.ownerInvulnerable = false;
        try {
            org.bukkit.entity.Player bukkit = Bukkit.getPlayer(this.ownerId);
            if (bukkit == null || !bukkit.isOnline()) {
                return;
            }
            Player handle = ((CraftPlayer) bukkit).getHandle();
            if (handle.isRemoved() || !handle.isAlive() || handle.isSpectator()) {
                return;
            }
            if (handle.level() != this.player.level()) {
                return;
            }
            double range = this.player.distanceTo(handle);
            if (range > this.common.maxChaseDistance()) {
                return;
            }
            this.owner = handle;
            // How fast the gap is closing: a sprinting owner covers ~0.28 blocks per tick, so this
            // is what tells the fake "there is no time to draw a bow, keep the sword out".
            double cadence = Math.max(1, this.tuning.reactionTicks());
            double delta = previousDistance == Double.MAX_VALUE
                    ? 0.0D : (previousDistance - range) / cadence;
            this.closingSpeed = this.closingSpeed * 0.35D + delta * 0.65D;
            this.lastDistance = range;
            this.distance = range;
            this.engaged = true;
            this.aimAt(handle);
            this.ownerCharged = handle.getAttackStrengthScale(0.5F) >= 0.9F;
            this.ownerAimingAtMe = this.looksAtMe(handle);
            this.ownerBlocking = handle.isBlocking();
            // Restarts the "he keeps his distance" clock this pass; the ticks in between are
            // counted by trackPosition().
            this.updateFarAway();
            // 挥砍动作也是每 tick 的东西：这一趟顺便把上一 tick 到这一趟之间的上升沿捡回来。
            this.trackOwnerSwing();
            // Re-detect every pass: gear can be moved between the hands (an inherited loadout, a
            // food item swapped into the hotbar) and a stale shield slot would block air.
            this.shieldHand = findShield(this.player);
        } catch (Throwable t) {
            // Reading another entity off its region thread is only unsafe, it does not throw on
            // Paper; on Folia it may. Either way a missed sense pass just means "wait".
            if (FakeConnection.debugMessages) {
                Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                        + " pvp 感知主人失败: " + t);
            }
            this.owner = null;
            this.engaged = false;
        }
    }

    /** Points the fake at the owner's eyes, with a difficulty-dependent aiming error. */
    private void aimAt(Player target) {
        Vec3 eye = this.player.getEyePosition(1.0F);
        Vec3 to = target.getEyePosition(1.0F);
        double dx = to.x - eye.x;
        double dy = to.y - eye.y;
        double dz = to.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(horizontal, 1.0E-4D))));
        float error = this.tuning.aimError();
        this.aimYaw = yaw + (this.random.nextFloat() * 2.0F - 1.0F) * error;
        float shakyPitch = pitch + (this.random.nextFloat() * 2.0F - 1.0F) * error * 0.5F;
        this.aimPitch = Math.max(-90.0F, Math.min(90.0F, shakyPitch));
    }

    /** Whether the owner is roughly facing the fake, i.e. an attack may be coming. */
    private boolean looksAtMe(Player target) {
        Vec3 view = target.getViewVector(1.0F);
        Vec3 toMe = this.player.getEyePosition(1.0F).subtract(target.getEyePosition(1.0F));
        double length = toMe.length();
        if (length < 1.0E-4D) {
            return true;
        }
        return view.normalize().dot(toMe.scale(1.0D / length)) > this.common.threatDot();
    }

    private void look() {
        this.player.setYRot(this.aimYaw);
        this.player.setXRot(this.aimPitch);
        this.player.setYHeadRot(this.aimYaw);
    }

    // ------------------------------------------------------------------ dodge

    private void decideDodge() {
        if (this.dodgeTicks > 0 || this.dodgeCooldown > 0) {
            return;
        }
        // Being hit is the one cue that needs no reaction delay or dice roll: every difficulty
        // reacts to a hit, only the higher ones react well.
        if (this.player.hurtTime >= 9) {
            this.startDodge(0.55F + this.tuning.dodgeChance() * 0.45F);
            return;
        }
        if (this.tuning.punishWindow() && this.ownerSwingAge <= this.common.swingDodgeLockoutTicks()) {
            // 他这一刀刚挥出去：现在是我的空窗，压上去补刀比躲有意义（见 afterTick 的抢刀）。
            return;
        }
        if (this.owner == null || !this.ownerCharged || !this.ownerAimingAtMe) {
            return;
        }
        if (this.distance > 4.5D) {
            return;
        }
        if (this.distance > this.attackReach()) {
            // 自己的攻击距离之外：他也打不到我，闪避纯属白费时间（还会一直往外飘）。
            // Folia 实测里出现过这种情况——主人武器一直是满蓄力（攻击包没生效），假人在 4.5 格
            // 处一路闪避，45 秒一次都没出手。正确的选择是贴进去，而不是在两人都够不到的距离上跳舞。
            return;
        }
        if (this.random.nextFloat() < this.tuning.dodgeChance() * 0.5F) {
            this.startDodge(this.tuning.dodgeChance());
        }
    }

    /** Starts a short sideways hop; {@code chance} also decides whether it happens at all. */
    private void startDodge(float chance) {
        if (this.random.nextFloat() > chance) {
            return;
        }
        this.dodgeTicks = 5 + this.random.nextInt(4);
        this.dodgeStrafe = this.random.nextBoolean() ? 1.0F : -1.0F;
        // A short pause stops the top grades from chaining dodges into permanent vibration.
        this.dodgeCooldown = 6;
    }

    // ----------------------------------------------------------------- shield

    /**
     * Marks the shield as disabled for a few seconds.
     *
     * <p>Called from {@code FakePlayer#blockUsingItem}, i.e. from the vanilla damage path, when a
     * hit against the raised shield came from a weapon whose {@code Weapon} component disables
     * blocking (an axe: 5 s). The vanilla implementation additionally puts an item cooldown on the
     * shield, and {@link #shieldBroken()} honours that too — this timer is the part the fake
     * controls itself, so the shield stays down even if a fork does not tick that cooldown the way
     * vanilla does.
     */
    public void disableShield(float seconds) {
        int ticks = Math.max(20, Math.round(seconds * 20.0F));
        this.shieldDisabledTicks = Math.max(this.shieldDisabledTicks, ticks);
        this.setBlocking(false);
        if (FakeConnection.debugMessages) {
            Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                    + " pvp 盾牌被破：" + ticks + " tick 内不能再举盾");
        }
    }

    /**
     * Raises the shield while the owner is close and either winding up or already looking at us.
     *
     * <p>Deliberately raised before the owner's swing lands: a shield only blocks after its block
     * delay, so reacting to the hit itself would always be one or two ticks late.
     */
    private boolean shouldBlock() {
        if (this.shieldHand == null || this.consuming || this.weapon.ranged() || this.spearCharging) {
            // A bow/crossbow/trident draw, a raised spear and a shield share the same "using item"
            // state, so only one of them can be up at a time.
            return false;
        }
        if (this.shieldBroken()) {
            // An axe just knocked the shield out of the fake's hands for a few seconds. A real
            // client would refuse to raise it again; so does the fake now.
            return false;
        }
        if (this.owner == null || this.distance > 6.0D) {
            return false;
        }
        boolean threat = this.ownerCharged || this.ownerAimingAtMe;
        if (!threat) {
            return false;
        }
        if (this.blocking) {
            // Keep it up: dropping and re-raising costs the block delay every time.
            return this.distance <= 6.0D;
        }
        return this.random.nextFloat() < this.tuning.blockChance();
    }

    private void setBlocking(boolean value) {
        if (value && (this.shieldBroken() || this.spearCharging)) {
            // Never re-raise a shield the server marked as disabled, and never fight the raised
            // spear for the single "using item" slot.
            value = false;
        }
        this.blocking = value;
        if (value) {
            if (this.shieldHand != null && !this.player.isUsingItem()) {
                this.player.startUsingItem(this.shieldHand);
                this.shieldUp = true;
            }
        } else if (this.shieldUp) {
            this.player.stopUsingItem();
            this.shieldUp = false;
        }
        if (this.shieldUp && !this.player.isUsingItem()) {
            // Something (a plugin, an item change) dropped the use state behind our back.
            this.shieldUp = false;
        }
    }

    /**
     * Whether the shield is currently "broken" (an axe or mace disabled it).
     *
     * <p>1.21.11 implements shield disabling as an item cooldown on the shield stack
     * ({@code BlocksAttacks#disable} calls {@code Player#getCooldowns().addCooldown(shield, ticks)})
     * plus {@code stopUsingItem()}. A real client sees the cooldown and simply cannot use the item,
     * but this class calls {@code startUsingItem} directly, which has no such check — so the fake
     * kept raising a shield the server had just disabled, and every incoming hit stayed blocked.
     * Reading the cooldown map puts the fake back on the vanilla rule.
     */
    private boolean shieldBroken() {
        if (this.shieldDisabledTicks > 0) {
            return true;
        }
        if (this.shieldHand == null) {
            return false;
        }
        ItemStack stack = this.player.getItemInHand(this.shieldHand);
        if (stack.isEmpty()) {
            return true;
        }
        try {
            return this.player.getCooldowns().isOnCooldown(stack);
        } catch (Throwable t) {
            // A fork without the cooldown API: fail open rather than never blocking at all.
            return false;
        }
    }

    // --------------------------------------------------------------- movement

    /**
     * 挑这次绕圈的方向：优先往对手准星的反方向绕。
     *
     * <p>{@code strafeDir = +1} 在 {@link ActionPack#pvpInput} 里是"按 A"（左）。假人的 yaw 一直
     * 对着主人，所以按左时的世界方向正好是 {@code (dz, -dx)}（{@code dx,dz} = 主人 - 假人），
     * 也就是绕着主人转一圈的切线。
     *
     * <p>主人的视线在这个切线方向上的分量（{@code lead}）说明他的准星已经跟到哪一侧了：跟到左边
     * 就从右边绕，让他一直得回头追——这就是真人"反向绕圈"的感觉。他正对着假人（{@code lead}
     * 接近 0）时随便挑一边。
     */
    private float chooseStrafeDir() {
        float dir = this.random.nextBoolean() ? 1.0F : -1.0F;
        if (this.owner == null || !this.engaged) {
            return dir;
        }
        try {
            Vec3 toOwner = new Vec3(
                    this.owner.getX() - this.player.getX(), 0.0D,
                    this.owner.getZ() - this.player.getZ());
            double length = toOwner.length();
            if (length < 1.0E-4D) {
                return dir;
            }
            toOwner = toOwner.scale(1.0D / length);
            // 按左时的世界方向。
            Vec3 left = new Vec3(toOwner.z, 0.0D, -toOwner.x);
            Vec3 view = this.owner.getViewVector(1.0F);
            Vec3 viewFlat = new Vec3(view.x, 0.0D, view.z);
            double viewLength = viewFlat.length();
            if (viewLength < 1.0E-4D) {
                return dir;
            }
            double lead = viewFlat.scale(1.0D / viewLength).dot(left);
            if (Math.abs(lead) > 0.15D) {
                return lead > 0.0D ? -1.0F : 1.0F;
            }
        } catch (Throwable ignored) {
            // Cross-region read on Folia: fall back to a random side.
        }
        return dir;
    }

    private void move() {
        float forward = 0.0F;
        float strafe = 0.0F;
        boolean sprint = false;
        boolean jump = false;

        if (--this.strafeTicks <= 0) {
            // 绕圈走位（0.14.0）：方向保持一段（难度越高越稳），到点再挑边。以前是固定 8-17 tick
            // 随机翻转，看起来像原地抖腿，不像在对手身边绕圈。
            this.strafeTicks = this.common.strafeHoldBaseTicks() + this.random.nextInt(this.common.strafeHoldJitterTicks())
                    + this.tuning.reactionTicks();
            this.strafeDir = this.chooseStrafeDir();
        }

        if (this.unstuckTicks > 0) {
            // Sliding along a wall while jumping: gets around two-block obstacles and fences
            // instead of pressing forward into them until the owner walks away.
            this.unstuckTicks--;
            strafe = this.unstuckDir;
            forward = 0.8F;
            jump = this.unstuckTicks % 4 == 0;
            if (this.player.isInWater() || this.player.isInLava()) {
                jump = true;
            }
            this.actions.pvpInput(forward, strafe, jump, true);
            return;
        }
        if (this.stuckTicks > 16) {
            this.stuckTicks = 0;
            this.unstuckTicks = 12;
            this.unstuckDir = this.random.nextBoolean() ? 1.0F : -1.0F;
            this.actions.pvpInput(0.8F, this.unstuckDir, true, true);
            return;
        }

        if (this.weapon.ranged()) {
            // Bow / crossbow / trident: hold the sweet spot, back off when the owner closes in.
            // While a draw is in progress there is no time to stand still, so the retreat starts
            // one step earlier than the plain "hold" distance.
            double hold = this.player.isUsingItem()
                    ? Math.max(this.common.rangedMinDistance(), this.keepRangedDistance() + 1.5D)
                    : this.common.rangedMinDistance();
            if (this.distance < hold) {
                if (this.canWalk(-1.0D)) {
                    forward = -1.0F;
                }
                sprint = true;
            } else if (this.distance > this.common.rangedMaxDistance()) {
                forward = 1.0F;
                sprint = this.tuning.sprint() && this.distance > this.common.rangedMaxDistance() + 4.0D;
            }
            if (this.tuning.strafe()) {
                strafe = this.strafeDir * 0.4F;
            }
            if (forward > 0.0F && !this.canWalk(1.0D)) {
                // Two-block wall ahead: sidle around it instead of stopping dead.
                forward = 0.25F;
                strafe = this.strafeDir;
                jump = true;
            }
            if (this.player.horizontalCollision) {
                jump = true;
            }
            if (this.player.isInWater() || this.player.isInLava()) {
                jump = true;
            }
            this.actions.pvpInput(forward, strafe, jump, sprint);
            return;
        }

        boolean punishWindow = this.punishWindow();

        if (this.dodgeTicks > 0) {
            this.dodgeTicks--;
            strafe = this.dodgeStrafe;
            forward = -0.2F;
            if (this.tuning.jumpDodge() && this.dodgeTicks == 6) {
                jump = true;
            }
        } else if (this.kiteTicks > 0) {
            // Hit and run: back off while the weapon recharges, then close in again. Only a step,
            // and never further out than the attack window this difficulty insists on — the old
            // 3.6-block threshold walked a high-grade bot out of its own reach (2.97 for grade 4),
            // so every second swing turned into a walk-back and the "cheat-like" grades ended up
            // clicking slower than the beginner.
            this.kiteTicks--;
            if (punishWindow) {
                // 他刚交完刀，武器还在从零蓄力：这时候退开是把空窗还给他。压上去补刀。
                if (this.distance > 1.1D) {
                    forward = 1.0F;
                }
                if (this.tuning.strafe() && this.distance < 6.0D) {
                    strafe = this.strafeDir * 0.7F;
                }
            } else {
                if (this.distance < 2.55D && this.canWalk(-1.0D)) {
                    forward = -1.0F;
                }
                if (this.tuning.strafe() && this.distance < 6.0D) {
                    strafe = this.strafeDir * 0.5F;
                }
            }
        } else {
            if (this.weapon == Weapon.SPEAR) {
                // A spear cannot hit anything closer than ~2 blocks (AttackRange.min_reach = 2.0)
                // and stops reaching at 4.5. Sit in the window where both the stab and the raised
                // spear's kinetic ray connect, instead of hugging the owner like a sword fighter.
                if (this.distance > this.common.spearSweetMax()) {
                    forward = 1.0F;
                } else if (this.distance < this.common.spearSweetMin() && this.canWalk(-1.0D)) {
                    forward = -0.6F;
                }
            } else {
                double reach = this.attackReach() - this.tuning.reachMargin();
                if (this.distance > reach - 0.25D) {
                    forward = 1.0F;
                    sprint = this.tuning.sprint() && this.distance > 4.5D;
                } else if (this.distance < 1.1D) {
                    forward = -0.4F;
                }
            }
            if (this.tuning.strafe() && this.distance < 6.0D) {
                boolean inBand = this.distance <= this.attackReach() - this.tuning.reachMargin() + 0.1D;
                if (inBand) {
                    // 已进射程：横向拉满绕着他转，前后只做半径修正（见 STRAFE_CIRCLE_RADIUS）。
                    strafe = this.strafeDir;
                    double circle = this.attackReach() * this.common.strafeCircleRadius();
                    if (this.distance < circle - this.common.strafeCircleTolerance()) {
                        forward = this.canWalk(-1.0D) ? -0.45F : 0.0F;
                    } else if (this.distance > circle + this.common.strafeCircleTolerance()) {
                        forward = 0.7F;
                    } else {
                        forward = 0.0F;
                    }
                } else {
                    strafe = this.strafeDir * 0.5F;
                }
                if (!this.ownerAimingAtMe) {
                    // 他没在看我：绕圈没意义，走直线追上去。但**已经进射程就不要再推**，否则假人
                    // 会一路顶进对手的碰撞箱里（0.14.0 实测：对手站着不动时贴到 0.7 格，整个人糊在
                    // 脸上，正好把自己的击退和暴击角度都搞没了）。
                    strafe *= 0.25F;
                    if (!inBand) {
                        forward = 1.0F;
                    }
                }
            }
        }

        if (this.spearCharging) {
            // The kinetic damage condition needs the fake to be moving fast enough: a raised spear
            // that walks in slowly deals no damage at all, so a charge is always a sprint. Once the
            // target is inside the spear's minimum reach the charge stops pushing and backs off —
            // a spear that keeps hugging does no damage at all (min_reach = 2 blocks).
            sprint = true;
            if (this.distance > this.common.spearSweetMin()) {
                forward = Math.max(forward, 0.85F);
            }
        }
        if (this.maceJumpTicks > 0) {
            // Launched by the wind charge: keep drifting onto the owner so the falling smash lands.
            sprint = true;
            if (this.distance > 1.6D) {
                forward = Math.max(forward, 0.9F);
            }
        }

        if (this.critJumpNow) {
            // Set up by prepareCrit(): jump now, swing on the way down.
            this.critJumpNow = false;
            jump = true;
        }
        if (forward > 0.0F && this.player.horizontalCollision) {
            jump = true;
        }
        if (forward > 0.0F && !this.canWalk(1.0D)) {
            // Two-block wall ahead: sidle around it instead of stopping dead.
            forward = 0.25F;
            strafe = this.strafeDir;
            jump = true;
        }
        if (this.owner != null
                && this.owner.getY() - this.player.getY() > 1.5D
                && this.player.onGround()) {
            // The owner is on a ledge / pillar: jump at the wall instead of staring at it.
            jump = true;
        }
        if (this.player.isInWater() || this.player.isInLava()) {
            jump = true;
        }

        this.actions.pvpInput(forward, strafe, jump, sprint);
    }

    /**
     * Whether the block one step in the given direction is somewhere a player would walk into.
     *
     * <p>Only guards against the two things that make a chasing bot look broken: walking into a
     * two-block wall forever, and walking off a cliff into the void. A one-block step is allowed —
     * the vanilla movement code hits it, {@code horizontalCollision} goes true, and the fake jumps.
     *
     * @param sign {@code 1} for the direction the fake is facing, {@code -1} for backing up
     */
    private boolean canWalk(double sign) {
        Vec3 dir = Vec3.directionFromRotation(0.0F, this.player.getYRot());
        BlockPos ahead = BlockPos.containing(
                this.player.getX() + dir.x * 0.9D * sign,
                this.player.getY(),
                this.player.getZ() + dir.z * 0.9D * sign);
        if (!this.actions.mayTouch(ahead)) {
            return true; // another region: cannot look, and refusing to move would freeze the chase
        }
        ServerLevel level = (ServerLevel) this.player.level();
        BlockState at = level.getBlockState(ahead);
        BlockState above = level.getBlockState(ahead.above());
        // Only a real two-block wall should stop the chase. Bamboo, grass, flowers, snow layers and
        // other thin plants have small collision boxes and are exactly what a bot must push through
        // instead of freezing in a bamboo forest. Fences/walls stay walls (they cannot be jumped).
        if (blocksMovement(level, ahead, at) && blocksMovement(level, ahead.above(), above)) {
            return false;
        }
        if (at.getFluidState().getType() == Fluids.LAVA) {
            return false;
        }
        if (at.is(Blocks.FIRE) || at.is(Blocks.CACTUS) || at.is(Blocks.POWDER_SNOW)) {
            return false;
        }
        BlockState below = level.getBlockState(ahead.below());
        if (below.isAir()
                && level.getBlockState(ahead.below(2)).isAir()
                && level.getBlockState(ahead.below(3)).isAir()) {
            return false; // a drop of three blocks or more
        }
        return true;
    }

    /**
     * Whether a block actually blocks walking for a player-sized body.
     *
     * <p>Thin shapes (bamboo, grass, flowers, snow layers, carpets) are walk-through in practice;
     * treating them as walls is what made the fake freeze in a bamboo forest. Fences, fence gates
     * and walls have thin shapes too but cannot be jumped over, so they stay walls.
     */
    private static boolean blocksMovement(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir()) {
            return false;
        }
        if (state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.WALLS)) {
            return true;
        }
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return false;
        }
        var box = shape.bounds();
        return box.maxX - box.minX >= 0.6D && box.maxZ - box.minZ >= 0.6D;
    }

    // ------------------------------------------------------------------ utils

    /** Anything with the block-attacks component can block, so custom shields work too. */
    private static InteractionHand findShield(Player player) {
        ItemStack offhand = player.getOffhandItem();
        if (!offhand.isEmpty() && offhand.has(DataComponents.BLOCKS_ATTACKS)) {
            return InteractionHand.OFF_HAND;
        }
        ItemStack mainhand = player.getMainHandItem();
        if (!mainhand.isEmpty() && mainhand.has(DataComponents.BLOCKS_ATTACKS)) {
            return InteractionHand.MAIN_HAND;
        }
        return null;
    }

    /** Folia guard for touching another entity from this region thread (always true on Paper). */
    private boolean mayTouch(Player target) {
        if (!ServerCompat.FOLIA) {
            return true;
        }
        try {
            return Bukkit.isOwnedByCurrentRegion(target.getBukkitEntity());
        } catch (Throwable t) {
            return false;
        }
    }

    private void debugState() {
        if (!FakeConnection.debugMessages) {
            return;
        }
        if (--this.debugTicks > 0) {
            return;
        }
        this.debugTicks = 20;
        String target = this.engaged && this.owner != null
                ? String.format(Locale.ROOT, "主人 %s 距离=%.2f 蓄力=%.2f 瞄我=%s",
                this.ownerName, this.distance,
                this.owner.getAttackStrengthScale(0.5F), this.ownerAimingAtMe)
                : "主人不在追猎范围";
        Bukkit.getLogger().info("[SunPlayer][debug] 假人 " + this.player.getGameProfile().name()
                + " pvp 难度=" + this.difficulty.display()
                + "（内部 " + this.difficulty.grade() + " 档）"
                + " 出手=" + this.attacks + " 挥空=" + this.whiffs
                + " " + target
                + " 武器=" + this.weapon
                + " 接近=" + String.format(Locale.ROOT, "%.2f", this.closingSpeed)
                + " 远离=" + this.farAwayTicks + "/" + this.common.rangedPatienceTicks()
                + " 远程封锁=" + this.rangedLockout
                + " 受击=" + this.hurtRecently
                + " 血量=" + String.format(Locale.ROOT, "%.1f", this.player.getHealth())
                + " 进食=" + (this.consuming ? this.consumingName : "否")
                + " 副手=" + describeOffhand()
                + " 举矛=" + (this.spearCharging ? Integer.toString(this.spearChargeTicks) : "否")
                + " air=" + (this.aerial ? (this.gliding ? "glide" : "avoid") : "no")
                + " mace=" + this.maceJumpTicks
                + " eat=" + (this.consuming ? "yes" : "no")
                + " 格挡=" + this.blocking
                + " 盾破=" + this.shieldBroken()
                + " 躲闪=" + (this.dodgeTicks > 0)
                + " 拉扯=" + (this.kiteTicks > 0)
                + " 读招=" + (this.ownerSwingAge >= NO_SWING ? "-" : Integer.toString(this.ownerSwingAge))
                + " 抢刀=" + this.punishes
                + " 撞击=" + this.sprintHits
                + " 无敌帧=" + this.ownerInvulnerable
                + " 暴击=" + (this.critPending || this.critJumpNow) + "/" + this.crits
                + " 已攻击=" + this.attacks
                + " 已射=" + this.shots);
    }

    /** 副手拿着什么，只用于 debug 行（图腾有没有换上去一眼能看出来）。 */
    private String describeOffhand() {
        try {
            ItemStack offhand = this.player.getInventory().getItem(OFFHAND_SLOT);
            return offhand.isEmpty() ? "空" : offhand.getHoverName().getString();
        } catch (Throwable t) {
            return "?";
        }
    }
}
