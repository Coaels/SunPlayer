# SunPlayer

这个插件能在服务器里凭空生成一个“玩家”。它会挂机、保持区块加载、会被水冲走、被活塞推动、被打、也会掉东西，行为跟真玩家没什么区别。也可以把它摆成 NPC：玩家点一下，就执行你设置好的命令。

现在还有 pvp 机器人模式。

一个 jar 包，Paper 和 Folia 都能直接跑，没有前置插件。

---

## 特性

- **行为接近真玩家**：会被水冲走、被活塞推、能触发事件、能进计分板、能被 `/ban`
- **挂机不掉线**：假人所在区块一直保持加载，种田、炼药、刷怪机不会停
- **动作齐全**：左键、右键、挥手、丢弃、跳跃、移动、转向、潜行、疾跑、换手、骑乘
- **点击式 NPC**：摆一个假人，玩家点它就触发你指定的命令
- **正版皮肤**：自动使用该名字对应的正版皮肤，取不到就用 Steve
- **不占用同名真人的名额**：假人在服务端使用独立名字，与同名真人完全隔离
- **挂机限时**：可以限制每个假人的最长在线时间，到期自动删除
- **持久化**：重启后自动恢复，不用重新召唤
- **pvp 机器人模式**：命令创建 4 个等级的 pvp 机器人，可以和你对打

---

## 安装

1. 服务器需要 **Paper 或 Folia 1.21.11**，以及 **Java 21**
2. 把 `SunPlayer.jar` 放进 `plugins/` 文件夹
3. 重启服务器

---

## 快速开始

在游戏里执行：

```
/sunplayer Steve
```

一个叫 Steve 的假人就会出现在你脚下，游戏模式跟你当前的一样。

---

## 命令

| 命令 | 说明 |
|---|---|
| `/sunplayer <名字>` | 在你站的位置生成假人 |
| `/sunplayer <名字> <动作>` | 指挥假人做事 |
| `/sunplayer <名字> remove` | 让假人下线（重启后会自动回来） |
| `/sunplayer <名字> kill` | 彻底删除假人（连存档一起） |
| `/sunplayer <名字> renew` | 重置挂机计时 |
| `/sunplayer list` | 查看所有在线假人与 NPC |
| `/sunplayer reload` | 重载配置文件 |
| `/sunplayer revive` | 恢复没有成功上线的假人 |
| `/pvpbot [<等级(1~4)>] [--noely] \| kill` | 创建 pvp 机器人（会继承你的装备）；加 `--noely` 不用鞘翅；`kill` 杀死所有 pvp 机器人 |

命令里只写名字本身就行，不用管前缀。

---

## 动作

| 动作 | 写法 |
|---|---|
| 右键 / 使用 | `use [once\|continuous\|interval <秒>]` |
| 左键 / 攻击 | `attack [once\|continuous\|interval <秒>]` |
| 挥手 | `swing [once\|continuous\|interval <秒>]` |
| 丢弃物品 | `drop [once\|continuous\|interval <秒>] [mainhand\|offhand\|<0-40>]` |
| 丢整组 | `dropstack` |
| 跳跃 | `jump` |
| 移动 | `move <forward\|backward\|left\|right>` |
| 视角 | `look <yaw> <pitch>` |
| 转身 | `turn <left\|right\|back>` |
| 潜行 / 站起 | `sneak` / `unsneak` |
| 疾跑 / 停止疾跑 | `sprint` / `unsprint` |
| 停止所有动作 | `stop` |
| 切换快捷栏 | `hotbar <0-8>` |
| 交换主副手 | `swaphands` |
| 骑乘 / 下坐骑 | `mount` / `dismount` |
| 设置皮肤 | `skin <player_name>` |
示例：

```
/sunplayer Steve
/sunplayer Steve attack continuous
/sunplayer Steve move forward
/sunplayer Steve stop
```

---

## NPC 模式

把假人摆成 NPC，玩家点击时执行命令：

```
/sunplayer <名字> --npcmode --command <命令> [参数...]
```

| 参数 | 说明 | 默认 |
|---|---|---|
| `--npcmode` | 开启 NPC 模式（必需） | — |
| `--command <命令,命令>` | 点击时执行的命令，逗号分隔 | 无 |
| `--left` / `--right` / `--both` | 哪种点击触发 | `--both` |
| `--look` | 始终面向最近的玩家 | 关 |
| `--look-range <格>` | 面向距离 | 8 |
| `--cooldown <tick>` | 同一玩家的点击冷却 | 10 |
| `--as-console` | 用控制台权限执行命令 | 关 |
| `--delay` | 更精确的冷却控制，单位 ms | / |

示例：

```
/sunplayer Merchant --npcmode --command tell @s 欢迎光临,title @s title {"text":"商店"} --look
/sunplayer Guard --npcmode --left --command effect give @s minecraft:slowness 5 1
```

命令里的 `@s` 指向点击者本人，坐标和朝向也是他的。

NPC 不会移动、不会受伤、不占玩家位。参数在创建后无法修改，要改就先 `kill` 再重建。

---

## PvP 机器人

```
/pvpbot             生成 1 级机器人
/pvpbot 3           生成 3 级机器人
/pvpbot 2 --noely   生成 2 级机器人，不用鞘翅
/pvpbot kill        删除你的所有机器人
```

机器人会复制你当前的背包（包括盔甲），只追你一个人，死亡不掉落、不再重生。你退出服务器时它们跟着下线，重新 `/pvpbot` 即可。

### `--noely`：不用鞘翅

默认情况下机器人会继承你背包里的鞘翅，你飞在天上时它也会起飞追你。加上 `--noely` 之后：

- 不继承你背包里任何位置的鞘翅（不只是胸甲槽）
- 不会自己把鞘翅穿到胸甲槽
- 被人手动塞了鞘翅也会立刻脱掉
- 你飞在天上时，它改为在地面横向躲闪，并用风弹把你打下来

`--noely` 可以和等级以任意顺序写，也可以不写等级：`/pvpbot --noely` 就是 1 级不用鞘翅。

这个状态会存进存档，重启后机器人还是不用鞘翅。

### 图腾和药水

- **图腾**：背包里有不死图腾就自动换到副手（原版只认手上的图腾）。副手已经有盾牌时不动——盾和副手图腾抢同一个格子，优先保盾。
- **扔药水**：溅射的迅捷 / 力量等 buff 低头砸自己脚下，效果剩不到 10 秒会自动补一瓶；缓慢 / 虚弱 / 中毒这类 debuff 在 9 格内瞄准你扔；血量一半以下先扔 / 喝治疗药水。
- **喝药水**：可饮用的药水会站定喝掉（喝完把武器换回手上），边喝边往后退。贴身乱战时只有低血量才会停下来喝。

### 追人还是打远程

机器人默认**追人**。只有你连续 3 秒都待在 9 格以外、而且没往它那边冲，它才会把弓拿出来；你一压进 9 格，它立刻收弓换近战贴上来。

### 它会读你的招

3-4 级的机器人会盯着你的挥手动作：

- 你每挥出一刀，武器都要从零重新蓄力——那十几 tick 它不会陪你一起愣，会直接压上来补刀
- 你还在受击无敌帧里（闪红的时候），它不会白交一刀，等你闪完再砍（低等级没这个纪律）
- 你刚交完刀的那一下它不闪避，因为那是它该打的时候
- 命中的那一 tick 它会按疾跑，吃原版「疾跑撞击」的额外击退，把你推出去；头顶有方块跳不起来的
  时候它不去浪费一次起跳暴击，改用疾跑撞击

### 走位

贴身之后它会绕着你转，而不是直线怼脸；转向时会往你准星的反方向绕，让你一直得回头追。你没在看
它的时候它会走直线追上来。

### 假人的 tag

每个假人默认带一个 `isfakeplayer` 的记分板 tag，方便用选择器一把抓住它们：

```
/kill @e[tag=isfakeplayer]
/execute as @e[tag=isfakeplayer] run say 我是假人
```

在 `config.yml` 里改：

```yaml
fake-player-tag:
  enabled: true
  tag: "isfakeplayer"
```

`/sunplayer reload` 立即生效（在线假人身上的旧 tag 会先摘掉）；关掉或配了个用不了的 tag
（空、带空格、以 `!` 开头）会自动禁用。NPC 用的是另一个 `sunplayer_npc` tag，不受影响。

---

### pvpbot.yml：机器人的全部参数

`/pvpbot` 的行为参数都在 `plugins/SunPlayer/pvpbot.yml` 里（首次启动自动生成），改完 `/sunplayer reload`；
已经生成的机器人保持创建时的数值，之后新生成的才生效。文件分两块：

```yaml
common:
  eat-health-fraction: 0.6          # 血量低于这个比例开始吃 / 喝
  potion-cooldown-ticks: 40         # 两瓶药水间隔
  spear-charge-ticks: 30
  aerial-boost-speed: 0.32          # 滑翔速度低于它才点烟花

difficulty:
  1:
    reaction-ticks: 16              # 反应时间（tick），越大越迟钝
    aim-error: 18.0                 # 瞄准误差（度）
    miss-chance: 0.50               # 挥空率
    inventory-swap-ticks: 40        # 开背包换物品要多久
    elytra: false                   # 这一档能不能用鞘翅追人
    spear: true
  2: { ... }
  3: { ... }
  4: { ... }
```

每档难度各自有：反应时间、起手延迟与抖动、瞄准误差、挥空率、最低蓄力、出手距离、闪避/举盾概率、砍后硬直、
是否疾跑/绕圈/跳劈/拉扯/暴击跳、重锤冷却、抢刀、疾跑撞击；以及换物品时间 `inventory-swap-ticks`、
是否用鞘翅 `elytra`、烟花冷却 `elytra-boost-cooldown-ticks`、是否用长矛 `spear`。
每档的 `elytra` 只决定「会不会用鞘翅追人」：鞘翅本身照常从主人背包复制，只有 `/pvpbot --noely` 才是
不继承、不装备。默认 1-2 档 `false`（复制了但在地面躲）、3-4 档 `true`；想全开就把 1、2 档改成 `true`。

**换物品时间**：换不死图腾、扔溅射药水、开始吃喝之前会先等 `inventory-swap-ticks`，这段时间不能攻击，
等同于打开了背包；从背包（不在快捷栏）里换武器也会多等这么久。设为 `0` = 立刻换（老行为）。

---

## 保护插件（WorldGuard 等）

假人会像真人一样报告移动，所以 WorldGuard 的 `entry` / `exit`（禁止进入区域）、领地类插件、
移动类反作弊都能正常拦住它：

```yaml
protection:
  move-events: true   # 关闭 = 假人不再上报移动，会无视这类保护
```

之前假人是自己在服务端里走路的，不派发 `PlayerMoveEvent`，于是「禁止进入」的区域拦不住它，
它还能走进被保护的领地里挖方块。现在每 tick 的位移和转身都会派发该事件：事件被取消就拉回原处
并清掉速度，事件被改写目标点（WorldGuard 就是这么把人挡在区域外的）就移动到目标点。

方块破坏 / 放置本来就走原生路径（`BlockBreakEvent` / `BlockPlaceEvent` 都会发），一直受保护插件管辖。

---

## 挂机限时

在 `config.yml` 里限制假人的最长挂机时间：

```yaml
auto-remove:
  minutes: 120        # 最多挂 2 小时，0 = 关闭
  warn-minutes: 1     # 删除前 1 分钟提醒主人
```

- 每个假人独立计时，重启后继续计时
- 快到期时会私聊创建者，并附带可点击的 `renew` 续时链接
- 到期后假人被彻底删除，重启也不会复活
- NPC 不受这个限制

---

## 权限

| 权限 | 默认 | 作用 |
|---|---|---|
| `sunplayer.use` | 所有人 | 生成假人、发送动作、`remove`、`kill`、`renew`、`list` |
| `sunplayer.npc` | 仅 OP | 使用 NPC 模式及全部 NPC 参数 |
| `sunplayer.admin` | 仅 OP | 以上全部，并可给别人的假人续时、重载配置 |

---

## 配置

```yaml
max-fake-players: 20   # 全服假人上限
view-distance: 2       # 假人视距（区块）

naming:
  fake-prefix: "Bot_"  # 假人服务端名字前缀

auto-remove:
  minutes: 0           # 假人最多挂几分钟，0 = 关闭
  warn-minutes: 1      # 删除前几分钟提醒主人

compat:
  prevent-plugin-kicks: true   # 防止其他插件误踢假人
  authme-force-login: true     # 安装 AuthMe 时自动免登录
  remove-on-death: true        # 假人被打死后自动删除

protection:
  move-events: true            # 假人上报 PlayerMoveEvent（WorldGuard 等保护插件靠它拦人）
```

改完配置执行 `/sunplayer reload` 即可生效，在线假人不受影响。

---

## 消息（message.yml）

`plugins/SunPlayer/message.yml`（首次启动自动生成）里是所有玩家能看到的提示，支持 `&` 颜色代码和
`{0}` `{1}` 这样的参数：

```yaml
prefix: "&6[SunPlayer] &r"
messages:
  no-permission: "&c你没有权限使用假人。"
  create-success: "&a已生成假人 {0}（服务端名 {1}）"
  pvpbot-created: "&a已生成 {0}（服务端名 {1}），只追 {2}；装备复制你当前的背包"
```

删掉某一项会用内置文案；文件存在但写错时只会警告一次并回退内置文案，不会影响命令。改完 `/sunplayer reload`。
`/sunplayer list` 每行里的 `[假人]/[机器人]` 标签和坐标是拼装出来的，不在这份文件里。

---

## 实用小贴士

- 假人占玩家位，NPC 不占。`max-fake-players` 建议按「服务器总人数 − 预期真人数」来设
- `view-distance` 建议设为 2，能明显降低内存占用
- 关闭正版验证（`online-mode=false`）的服务器也能正常使用
- 假人不加载玩家背包与成就数据，每次生成都是干净的新玩家

---

## 常见问题

**重启后假人没回来？**
先执行 `/sunplayer list`，底部会列出没有恢复的假人名字，再执行 `/sunplayer revive` 重试。

**假人会跟同名真人冲突吗？**
不会。假人在服务端有独立名字，与同名真人完全隔离。

**骑在假人身上的玩家/生物，假人被删掉后会卡住吗？**
不会。删除假人（或 NPC）前会先把骑乘关系拆干净：骑乘者正常下车、自己骑的东西也会先下来，所以不会出现「悬空、动不了、只能重进」的情况。

**换皮肤偶尔提示「找不到正版玩家」，可这个人明明存在？**
这是 Mojang 接口限流，不是名字写错了。`api.mojang.com` 对同一 IP 会间歇性返回 429（实测有时一半请求都被挡），旧版本把它当成「查无此人」直接报错。现在会自动退避重试（换皮肤最多等约 14 秒），仍然失败时会明确说「接口限流或超时，稍后再试」，不会再冤枉正确的名字。查询成功的结果会缓存 30 分钟，所以连续换同一个名字不会反复打接口。

---

---

## SunPlayer

**Fake player plugin, supports Paper / Folia 1.21.11**

Summons a "player" out of thin air on your server. It will sit AFK, keep chunks loaded, get pushed around, take hits, and drop items, just like a real player. You can also set it up as an NPC: a player clicks it once, and it runs whatever command you configured.

There is also a PvP bot mode now.

One jar, runs directly on both Paper and Folia, no dependencies.

---

## Features

- **Behaves like a real player**: gets swept away by water, pushed by pistons, fires events, appears on scoreboards, and can be `/ban`ned
- **No AFK disconnect**: the chunks the fake player is in stay loaded, so farms, brewing stands, and mob grinders keep running
- **Full set of actions**: left click, right click, swing, drop, jump, move, turn, sneak, sprint, swap hands, mount
- **Clickable NPC**: place a fake player and have it run your command when a player clicks it
- **Official skins**: automatically uses the official skin for that name, falls back to Steve if unavailable
- **No name conflicts**: the fake player uses its own separate server-side name, fully isolated from real players with the same name
- **AFK time limit**: cap how long each fake player can stay online, auto-removed when it expires
- **Persistence**: restores automatically after restart, no need to summon again
- **PvP bot mode**: create one of 4 tiers of PvP bots via command and fight them

---

## Installation

1. Server needs **Paper or Folia 1.21.11** and **Java 21**
2. Drop `SunPlayer.jar` into the `plugins/` folder
3. Restart the server

---

## Quick Start

Run this in game:

```
/sunplayer Steve
```

A fake player named Steve spawns at your feet, using your current game mode.

---

## Commands

| Command | Description |
|---|---|
| `/sunplayer <name>` | Spawn a fake player at your position |
| `/sunplayer <name> <action>` | Command the fake player to do something |
| `/sunplayer <name> remove` | Take the fake player offline (it comes back after restart) |
| `/sunplayer <name> kill` | Permanently delete the fake player (including its save data) |
| `/sunplayer <name> renew` | Reset the AFK timer |
| `/sunplayer list` | List all online fake players and NPCs |
| `/sunplayer reload` | Reload the config file |
| `/sunplayer revive` | Recover fake players that failed to come online |
| `/pvpbot [<tier(1~4)>] [--noely] \| kill` | Create a PvP bot (inherits your gear); `--noely` disables the elytra; `kill` removes all PvP bots |

Just write the plain name in commands, you don't need to worry about prefixes.

---

## Actions

| Action | Syntax |
|---|---|
| Right click / use | `use [once\|continuous\|interval <seconds>]` |
| Left click / attack | `attack [once\|continuous\|interval <seconds>]` |
| Swing arm | `swing [once\|continuous\|interval <seconds>]` |
| Drop item | `drop [once\|continuous\|interval <seconds>] [mainhand\|offhand\|<0-40>]` |
| Drop stack | `dropstack` |
| Jump | `jump` |
| Move | `move <forward\|backward\|left\|right>` |
| Look | `look <yaw> <pitch>` |
| Turn | `turn <left\|right\|back>` |
| Sneak / stand up | `sneak` / `unsneak` |
| Sprint / stop sprinting | `sprint` / `unsprint` |
| Stop all actions | `stop` |
| Switch hotbar slot | `hotbar <0-8>` |
| Swap main/off hand | `swaphands` |
| Mount / dismount | `mount` / `dismount` |
| SetSkin | `skin <player_name>` |

Examples:

```
/sunplayer Steve
/sunplayer Steve attack continuous
/sunplayer Steve move forward
/sunplayer Steve stop
```

---

## NPC Mode

Turn a fake player into an NPC that runs a command when clicked:

```
/sunplayer <name> --npcmode --command <command> [arguments...]
```

| Parameter | Description | Default |
|---|---|---|
| `--npcmode` | Enable NPC mode (required) | — |
| `--command <cmd,cmd>` | Commands to run on click, comma-separated | none |
| `--left` / `--right` / `--both` | Which click triggers it | `--both` |
| `--look` | Always face the nearest player | off |
| `--look-range <blocks>` | Facing distance | 8 |
| `--cooldown <ticks>` | Per-player click cooldown | 10 |
| `--as-console` | Run the command with console permission | off |
| `--delay` | Finer cooldown control, in ms | / |

Examples:

```
/sunplayer Merchant --npcmode --command tell @s Welcome,title @s title {"text":"Shop"} --look
/sunplayer Guard --npcmode --left --command effect give @s minecraft:slowness 5 1
```

`@s` in the command refers to the player who clicked, and coordinates and direction are theirs too.

NPCs don't move, don't take damage, and don't occupy a player slot. Parameters can't be edited after creation; to change them, `kill` and recreate.

---

## PvP Bots

```
/pvpbot             spawn a tier 1 bot
/pvpbot 3           spawn a tier 3 bot
/pvpbot 2 --noely   tier 2, no elytra
/pvpbot kill        remove all of your bots
```

A bot copies your current inventory (armour included), chases only you, drops nothing on death, and never respawns. Bots leave when you disconnect; run `/pvpbot` again to get a new one.

### `--noely`: no elytra

By default a bot inherits whatever elytra you carry and will take off to chase you in the air. With `--noely` it:

- does not inherit an elytra from any inventory slot (not just the chest slot)
- never moves one onto its own chest slot
- drops an elytra immediately if anything puts one on it
- dodges sideways on the ground and knocks you out of the sky with a wind charge instead of chasing

`--noely` works before or after the tier, and with no tier: `/pvpbot --noely` is a tier 1 bot without an elytra.

The flag is saved with the bot, so it still refuses the elytra after a restart.

### Totems and potions

- **Totems**: a totem of undying in the inventory is moved to the offhand automatically (vanilla only checks the hands). The offhand is left alone while it holds a shield — a shield and an offhand totem share one slot, and the shield wins.
- **Throwing**: splash potions with speed / strength are thrown straight down at its own feet, and re-thrown when an effect has under 10 seconds left; splash slowness / weakness / poison is thrown at you from up to 9 blocks; below half health it throws or drinks a healing potion first.
- **Drinking**: drinkable potions are drunk standing still (the weapon goes back into the hand afterwards) while backing away. In a close fight it only stops to drink when its health is low.

### Chase or shoot

A bot **chases** by default. It only takes a bow out after you have stayed more than 9 blocks away for 3 seconds without closing in, and puts the bow away the moment you get inside 9 blocks.

### It reads your swings

Bots on level 3-4 watch your swing animation:

- every swing restarts your weapon charge from zero, and it will not stand there waiting — it steps in and punishes that window
- while you are still in the damage-immunity frames (flashing red) it holds the swing instead of wasting it (lower levels do not bother)
- right after you swing it does not dodge, because that is when it should be attacking
- on the hitting tick it holds sprint, which gives vanilla's extra sprint-attack knockback and pushes you out; under a low ceiling, where it cannot jump for a critical, it uses a sprint hit instead

### Footwork

Once it is inside reach it circles you instead of walking into you, and it picks the side away from your crosshair so you keep having to turn. When you are not looking at it, it just runs straight in.

### Fake player tag

Every fake player carries an `isfakeplayer` scoreboard tag out of the box, so selectors can grab all of them:

```
/kill @e[tag=isfakeplayer]
/execute as @e[tag=isfakeplayer] run say I am a fake
```

Change it in `config.yml`:

```yaml
fake-player-tag:
  enabled: true
  tag: "isfakeplayer"
```

`/sunplayer reload` applies it immediately (the old tag is removed from online fakes first). Turning it off, or configuring a tag a selector cannot use (empty, whitespace, leading `!`), disables it. NPCs keep their own `sunplayer_npc` tag.

---

### pvpbot.yml: every bot parameter

All `/pvpbot` behaviour lives in `plugins/SunPlayer/pvpbot.yml` (created on first start); edit it and run
`/sunplayer reload`. Bots that are already online keep the values they were created with; the next
`/pvpbot` picks the new ones up. It has two blocks:

```yaml
common:
  eat-health-fraction: 0.6          # health fraction at which the bot eats / drinks
  potion-cooldown-ticks: 40         # gap between two potions
  spear-charge-ticks: 30
  aerial-boost-speed: 0.32          # glide speed below which a firework is used

difficulty:
  1:
    reaction-ticks: 16              # reaction time in ticks (higher = slower)
    aim-error: 18.0                 # aim error in degrees
    miss-chance: 0.50               # whiff chance
    inventory-swap-ticks: 40        # how long "opening the inventory" takes
    elytra: false                   # whether this difficulty may chase with an elytra
    spear: true
  2: { ... }
  3: { ... }
  4: { ... }
```

Each difficulty has its own reaction time, attack delay and jitter, aim error, miss chance, minimum charge,
reach margin, dodge/block chance, post-swing recovery, whether it sprints/strafes/jump-dodges/kites/crit-jumps,
mace cooldown, punish window and sprint hits — plus the new `inventory-swap-ticks`, `elytra`,
`elytra-boost-cooldown-ticks` and `spear`.
Each difficulty's `elytra` only decides whether the bot chases an airborne owner with it: the elytra is
still copied from the owner, and only `/pvpbot --noely` stops that. By default 1-2 are `false` (copied but
kept on the ground) and 3-4 are `true`; set 1 and 2 to `true` if you want all of them to fly.

**Inventory time**: swapping a totem into the offhand, throwing a splash potion or starting to eat/drink now
waits `inventory-swap-ticks` first, and the bot cannot attack during that window — as if it had its inventory
open. Swapping a weapon out of the main inventory (not the hotbar) also costs that many ticks. Set it to `0`
for the old instant swap.

---

## Protection Plugins (WorldGuard, …)

Fake players now report their movement like a real player, so WorldGuard's `entry` / `exit` flags
(regions players may not enter), claim plugins and movement-based anti-cheats can stop them:

```yaml
protection:
  move-events: true   # false = fake players stop reporting movement and ignore such protections
```

Before this, a fake player moved itself inside the server without ever firing `PlayerMoveEvent`, so it
walked straight into "no entry" regions — and then mined inside them. Now every tick's movement and turn
fires that event: a cancelled event puts the fake back where it came from (and drops its momentum), and a
plugin that rewrites the destination (how WorldGuard blocks a region entry) moves it there instead.

Block breaking and placing already went through the vanilla path (`BlockBreakEvent` / `BlockPlaceEvent`
are fired), so those were always subject to protection plugins.

---

## AFK Time Limit

Cap the maximum AFK time of fake players in `config.yml`:

```yaml
auto-remove:
  minutes: 120        # max 2 hours AFK, 0 = disabled
  warn-minutes: 1     # warn the owner 1 minute before removal
```

- Each fake player is timed separately, and the timer continues after restart
- When close to expiry, the owner gets a private message with a clickable `renew` link
- Once expired, the fake player is permanently deleted and won't come back after restart
- NPCs are not affected by this limit

---

## Permissions

| Permission | Default | Purpose |
|---|---|---|
| `sunplayer.use` | Everyone | Spawn fake players, send actions, `remove`, `kill`, `renew`, `list` |
| `sunplayer.npc` | OP only | Use NPC mode and all NPC parameters |
| `sunplayer.admin` | OP only | Everything above, plus renewing others' fake players and reloading config |

---

## Config

```yaml
max-fake-players: 20   # global fake player limit
view-distance: 2       # fake player view distance (chunks)

naming:
  fake-prefix: "Bot_"  # fake player server-side name prefix

auto-remove:
  minutes: 0           # max AFK minutes per fake player, 0 = disabled
  warn-minutes: 1      # warn the owner this many minutes before removal

compat:
  prevent-plugin-kicks: true   # prevent other plugins from kicking fake players by mistake
  authme-force-login: true     # auto login bypass when AuthMe is installed
  remove-on-death: true        # auto delete fake player when killed

protection:
  move-events: true            # fake players fire PlayerMoveEvent (WorldGuard et al. rely on it)
```

Run `/sunplayer reload` after editing the config; online fake players are unaffected.

---

## Messages (`message.yml`)

`plugins/SunPlayer/message.yml` (created on first start) holds every player-facing message, with `&` colour
codes and `{0}` `{1}` arguments:

```yaml
prefix: "&6[SunPlayer] &r"
messages:
  no-permission: "&c你没有权限使用假人。"
  create-success: "&a已生成假人 {0}（服务端名 {1}）"
  pvpbot-created: "&a已生成 {0}（服务端名 {1}），只追 {2}；装备复制你当前的背包"
```

Delete a key to fall back to the bundled text; a broken file only logs a warning and keeps the built-in text,
so commands never break. Run `/sunplayer reload` after editing. The `[假人]/[机器人]` labels and coordinates
of each `/sunplayer list` line are assembled in code and are not part of this file.

---

## Tips

- Fake players occupy a player slot, NPCs don't. Set `max-fake-players` to roughly "total server slots − expected real players"
- Setting `view-distance` to 2 noticeably reduces memory usage
- Servers with online mode disabled (`online-mode=false`) work fine too
- Fake players don't load player inventory or advancement data, so each spawn is a clean new player

---

## FAQ

**The fake player didn't come back after restart?**
Run `/sunplayer list`; unrecovered fake player names are listed at the bottom. Then run `/sunplayer revive` to retry.

**Will a fake player conflict with a real player of the same name?**
No. The fake player has its own separate server-side name and is fully isolated from real players with the same name.

**What happens to a player or mob riding a fake player when it is deleted?**
It is dismounted first. Both directions are torn down before the fake player (or NPC) is removed — riders get off, and whatever the fake was riding is left clean — so nobody is left hanging in mid-air, unable to move until they relog.

**Changing the skin sometimes says "no such premium player" for an account that clearly exists?**
That is Mojang rate-limiting, not a typo. `api.mojang.com` intermittently answers 429 for the same IP (about half the requests during a bad window), and older versions reported that as "no such player". Lookups now back off and retry (a skin change may wait up to ~14 s), and if they still fail the message says the API timed out or rate-limited — never that the name is wrong. Successful lookups are cached for 30 minutes, so repainting the same name does not hammer the API.
