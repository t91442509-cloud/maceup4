package kr.maceup;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.time.Duration;
import java.util.*;

public class Game {
    static final long STUN = 60_000, PROTECT = 300_000, KILL_LOCK = 600_000;
    static final int GRACE_SEC = 900, SHRINK_SEC = 600, OFFLINE_LIMIT_SEC = 300;
    static final double BORDER_START = 2000, BORDER_STEP = 200, BORDER_MIN = 100;
    static final int BREEZE_RODS = 8, DEATH_PENALTY = 2;

    private final MaceUp plugin;
    private final Items items;
    public final Map<UUID, PlayerData> players = new HashMap<>();
    public final NamespacedKey dropOwner;
    private final NamespacedKey banHealth;
    public boolean running = false;
    public UUID banOwner = null;
    private World world;
    private int elapsed;
    private BossBar timerBar, banBar;

    public Game(MaceUp plugin, Items items) {
        this.plugin = plugin;
        this.items = items;
        dropOwner = new NamespacedKey(plugin, "drop_owner");
        banHealth = new NamespacedKey(plugin, "ban_health");
    }

    public static long now() { return System.currentTimeMillis(); }

    public PlayerData data(Player p) { return running ? players.get(p.getUniqueId()) : null; }

    public boolean grace() { return running && elapsed < GRACE_SEC; }
    public boolean stunned(PlayerData d) { return d.stunUntil > now(); }
    public boolean guarded(PlayerData d) { return d.protectUntil > now(); }

    // ───────────── 시작 / 종료 ─────────────
    public boolean start(World w, boolean test) {
        if (running || Bukkit.getOnlinePlayers().size() < (test ? 1 : 2)) return false;
        world = w;
        players.clear();
        banOwner = null;
        elapsed = test ? GRACE_SEC : 0; // 테스트 모드는 무적 시간 없음
        running = true;
        Location spawn = world.getSpawnLocation();
        WorldBorder border = world.getWorldBorder();
        border.setCenter(spawn);
        border.setSize(BORDER_START);
        timerBar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = new PlayerData();
            players.put(p.getUniqueId(), d);
            p.closeInventory();
            p.getInventory().clear();
            p.setGameMode(GameMode.SURVIVAL);
            removeBanHealth(p);
            p.setHealth(maxHealth(p));
            p.setFoodLevel(20);
            if (!p.getWorld().equals(world) || !border.isInside(p.getLocation())) p.teleport(safeSpot(spawn));
            p.getInventory().addItem(items.mace(d), items.compass(), new ItemStack(Material.COOKED_BEEF, 64),
                    new ItemStack(Material.WIND_CHARGE, 64), items.pickaxe());
            p.showBossBar(timerBar);
            title(p, "게임 시작!", test ? "테스트 모드: 무적 시간 없음" : "15분 동안 무적입니다", 0x55FF55);
        }
        return true;
    }

    /** 남은 무적 시간을 바로 끝냅니다. 다음 tick 에서 종료 안내와 보더 축소가 시작됩니다. */
    public boolean skipGrace() {
        if (!grace()) return false;
        elapsed = GRACE_SEC - 1;
        return true;
    }

    public void stop() {
        if (!running) return;
        running = false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (timerBar != null) p.hideBossBar(timerBar);
            if (banBar != null) p.hideBossBar(banBar);
            removeBanHealth(p);
            clearTag(p);
            if (players.containsKey(p.getUniqueId()) && p.getGameMode() == GameMode.SPECTATOR)
                p.setGameMode(GameMode.SURVIVAL);
        }
        if (world != null) world.getWorldBorder().reset();
        banBar = null;
        banOwner = null;
        players.clear();
    }

    // ───────────── 매초 처리 ─────────────
    public void tick() {
        if (!running) return;
        elapsed++;
        if (elapsed == GRACE_SEC) broadcast("무적 시간이 끝났습니다!", 0xFF5555);
        if (elapsed >= GRACE_SEC && (elapsed - GRACE_SEC) % SHRINK_SEC == 0) shrink();
        updateTimerBar();
        long t = now();
        for (Map.Entry<UUID, PlayerData> e : new ArrayList<>(players.entrySet())) {
            if (!running) return;
            PlayerData d = e.getValue();
            if (!d.alive) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) {
                if (banOwner != null && d.offlineSince > 0 && t - d.offlineSince > OFFLINE_LIMIT_SEC * 1000L)
                    eliminate(e.getKey(), "장시간 미접속");
                continue;
            }
            sync(p, d);
            updateCompass(p);
            updateStatus(p, d);
        }
    }

    private void shrink() {
        WorldBorder border = world.getWorldBorder();
        double size = border.getSize();
        if (size <= BORDER_MIN + 0.5) return;
        double next = Math.max(BORDER_MIN, Math.round(size / 100.0) * 100.0 - BORDER_STEP);
        border.setSize(next, (long) SHRINK_SEC);
        broadcast("월드보더가 " + (int) next + "까지 줄어듭니다!", 0xFFAA00);
    }

    private static String clock(long sec) { return String.format("%d:%02d", sec / 60, sec % 60); }

    private void updateTimerBar() {
        double size = world.getWorldBorder().getSize();
        int left;
        int total;
        String label;
        if (elapsed < GRACE_SEC) {
            left = GRACE_SEC - elapsed;
            total = GRACE_SEC;
            label = "무적 시간 " + clock(left);
        } else {
            left = SHRINK_SEC - (elapsed - GRACE_SEC) % SHRINK_SEC;
            total = SHRINK_SEC;
            label = size <= BORDER_MIN + 0.5 ? "월드보더 최소 크기"
                    : "보더 " + (int) size + " · 다음 단계 " + clock(left);
        }
        timerBar.name(Component.text(label + "  |  경과 " + clock(elapsed)));
        timerBar.progress(Math.max(0f, Math.min(1f, left / (float) total)));
    }

    private void updateStatus(Player p, PlayerData d) {
        long t = now();
        String msg = null;
        String tag = null;
        if (stunned(d)) {
            msg = "스턴 " + clock((d.stunUntil - t + 999) / 1000);
            tag = "[스턴] ";
        } else if (guarded(d)) {
            msg = "보호 중 " + clock((d.protectUntil - t + 999) / 1000) + " (공격 불가)";
            tag = "[보호] ";
        }
        if (msg != null) p.sendActionBar(Items.text(msg, 0x55FFFF));
        if (tag == null) {
            clearTag(p);
            p.playerListName(null);
        } else {
            Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            Team team = board.getTeam(teamName(p));
            if (team == null) team = board.registerNewTeam(teamName(p));
            team.prefix(Items.text(tag, 0x55FFFF));
            team.addEntry(p.getName());
            p.playerListName(Items.text(tag + p.getName(), 0x55FFFF));
        }
    }

    private String teamName(Player p) { return "mu" + p.getUniqueId().toString().substring(0, 12); }

    public void clearTag(Player p) {
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(teamName(p));
        if (team != null) team.unregister();
        p.playerListName(null);
    }

    private Player nearest(Location from, UUID exclude) {
        Player best = null;
        double dist = Double.MAX_VALUE;
        for (Map.Entry<UUID, PlayerData> e : players.entrySet()) {
            if (e.getKey().equals(exclude) || !e.getValue().alive) continue;
            Player o = Bukkit.getPlayer(e.getKey());
            if (o == null || !o.getWorld().equals(from.getWorld())) continue;
            double d = o.getLocation().distanceSquared(from);
            if (d < dist) {
                dist = d;
                best = o;
            }
        }
        return best;
    }

    private void updateCompass(Player p) {
        Player target = null;
        if (banOwner != null && !banOwner.equals(p.getUniqueId())) target = Bukkit.getPlayer(banOwner);
        if (target == null) target = nearest(p.getLocation(), p.getUniqueId());
        if (target == null || !target.getWorld().equals(p.getWorld())) return;
        for (ItemStack item : p.getInventory().getContents()) {
            if (!"compass".equals(items.typeOf(item))) continue;
            CompassMeta meta = (CompassMeta) item.getItemMeta();
            meta.setLodestone(target.getLocation());
            meta.setLodestoneTracked(false);
            meta.displayName(Items.text("추적: " + target.getName() + " ("
                    + (int) p.getLocation().distance(target.getLocation()) + "m)", 0x55FFFF));
            item.setItemMeta(meta);
        }
    }

    /** 메이스/겉날개/폭죽을 현재 단계에 맞게 유지. */
    public void sync(Player p, PlayerData d) {
        PlayerInventory inv = p.getInventory();
        String want = Items.signature(d);
        boolean found = false;
        if (items.isMace(p.getItemOnCursor())) {
            if (want.equals(items.signatureOf(p.getItemOnCursor()))) found = true;
            else p.setItemOnCursor(null);
        }
        int replaceAt = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (!items.isMace(item)) continue;
            if (!found && want.equals(items.signatureOf(item))) {
                found = true;
            } else {
                inv.setItem(i, null);
                if (replaceAt < 0) replaceAt = i;
            }
        }
        if (!found) {
            if (replaceAt >= 0) inv.setItem(replaceAt, items.mace(d));
            else give(p, items.mace(d));
        }

        boolean angel = d.level >= PlayerData.SPECIAL && d.path == Stage.ANGEL;
        if (angel) {
            if (!"elytra".equals(items.typeOf(inv.getChestplate())) && !has(p, "elytra")) give(p, items.elytra());
            if (!has(p, "rocket")) give(p, items.rocket());
        } else {
            for (int i = 0; i < inv.getSize(); i++) {
                String type = items.typeOf(inv.getItem(i));
                if ("elytra".equals(type) || "rocket".equals(type)) inv.setItem(i, null);
            }
        }
    }

    private boolean has(Player p, String type) {
        if (type.equals(items.typeOf(p.getItemOnCursor()))) return true;
        for (ItemStack item : p.getInventory().getContents())
            if (type.equals(items.typeOf(item))) return true;
        return false;
    }

    /** 인벤토리가 가득 차면 일반 아이템 하나를 바닥에 내려놓고 지급. */
    private void give(Player p, ItemStack item) {
        PlayerInventory inv = p.getInventory();
        if (inv.firstEmpty() < 0) {
            for (int i = 35; i >= 0; i--) {
                ItemStack old = inv.getItem(i);
                if (old != null && items.typeOf(old) == null) {
                    p.getWorld().dropItemNaturally(p.getLocation(), old);
                    inv.setItem(i, null);
                    break;
                }
            }
        }
        inv.addItem(item);
    }

    // ───────────── 전투 판정 ─────────────
    /** attacker 가 victim 을 때릴 수 없으면 이유를, 가능하면 null 을 반환. */
    public String blockReason(Player attacker, Player victim) {
        PlayerData a = data(attacker), v = data(victim);
        if (a == null || v == null) return null;
        if (grace()) return "아직 무적 시간입니다";
        if (stunned(a)) return "스턴 상태입니다";
        if (guarded(a)) return "보호 중에는 공격할 수 없습니다";
        if (stunned(v) || guarded(v)) return "상대가 보호 상태입니다";
        if (a.killLock.getOrDefault(victim.getUniqueId(), 0L) > now()) return "같은 상대는 10분 뒤에 공격할 수 있습니다";
        if (banOwner != null && !banOwner.equals(attacker.getUniqueId()) && !banOwner.equals(victim.getUniqueId()))
            return "같은 팀입니다";
        return null;
    }

    private Player creditedKiller(Player victim, PlayerData d) {
        Player killer = null;
        if (d.lastHitBy != null && now() - d.lastHitAt < 15_000) killer = Bukkit.getPlayer(d.lastHitBy);
        if (killer == null || killer.equals(victim)) return null;
        PlayerData k = data(killer);
        return k != null && k.alive ? killer : null;
    }

    /** 참가자가 쓰러졌을 때 (실제 사망은 취소된 상태). */
    public void defeat(Player victim) {
        PlayerData d = data(victim);
        if (d == null || !d.alive) return;
        Player killer = creditedKiller(victim, d);
        d.lastHitBy = null;
        victim.setHealth(maxHealth(victim));
        victim.setFireTicks(0);
        victim.setFallDistance(0);
        victim.leaveVehicle();
        victim.closeInventory();

        if (victim.getUniqueId().equals(banOwner)) {
            dropRods(victim);
            if (killer == null) killer = nearest(victim.getLocation(), victim.getUniqueId());
            Player heir = killer;
            banOwner = null;
            eliminate(victim.getUniqueId(), "밴 메이스를 든 채 쓰러짐");
            if (running && heir != null) {
                makeBanOwner(heir);
            } else if (running && banBar != null) {
                for (Player o : Bukkit.getOnlinePlayers()) o.hideBossBar(banBar);
                banBar = null;
            }
            return;
        }

        boolean byOwner = killer != null && killer.getUniqueId().equals(banOwner);
        dropRods(victim);
        if (byOwner) {
            eliminate(victim.getUniqueId(), "밴 메이스에 처치됨");
            return;
        }

        int next = d.level - DEATH_PENALTY;
        if (d.reachedIron) next = Math.max(next, PlayerData.IRON);
        d.setLevel(next);
        d.stunUntil = now() + STUN;
        d.protectUntil = d.stunUntil + PROTECT;
        victim.teleport(safeSpot(victim.getLocation()));
        victim.setVelocity(new org.bukkit.util.Vector());
        title(victim, "스턴!", "60초 동안 움직일 수 없습니다", 0xFF5555);
        sync(victim, d);
        if (killer != null) {
            PlayerData k = data(killer);
            k.killLock.put(victim.getUniqueId(), now() + KILL_LOCK);
            advance(killer, k);
        }
    }

    private void advance(Player p, PlayerData d) {
        if (banOwner != null) return;
        if (d.level == PlayerData.SPECIAL && d.path == null) d.path = Stage.DEMON;
        d.setLevel(d.level + 1);
        if (d.level == PlayerData.BAN) {
            makeBanOwner(p);
            return;
        }
        sync(p, d);
        title(p, d.level == PlayerData.SPECIAL && d.path == null ? "선택의 시간" : d.stage().title, "메이스 강화!", d.stage().color);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        if (needsEnchant(d) && d.level == PlayerData.ENCHANT || needsPath(d)) openMenu(p);
    }

    public void makeBanOwner(Player p) {
        PlayerData d = data(p);
        if (d == null) return;
        banOwner = p.getUniqueId();
        d.setLevel(PlayerData.BAN);
        d.stunUntil = d.protectUntil = d.frozenUntil = 0;
        for (PlayerData other : players.values()) other.killLock.clear();
        AttributeInstance attr = p.getAttribute(Attribute.MAX_HEALTH);
        removeBanHealth(p);
        attr.addModifier(new AttributeModifier(banHealth, 20.0, AttributeModifier.Operation.ADD_NUMBER));
        p.setHealth(maxHealth(p));
        clearTag(p);
        sync(p, d);
        give(p, new ItemStack(Material.TOTEM_OF_UNDYING));
        if (banBar != null) for (Player o : Bukkit.getOnlinePlayers()) o.hideBossBar(banBar);
        banBar = BossBar.bossBar(Component.text("☠ " + p.getName() + " 님이 밴 메이스를 가지고 있습니다!"),
                1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.showBossBar(banBar);
            o.playSound(o.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 1f);
        }
        broadcast("나머지 플레이어는 이제 한 팀입니다!", 0xFF5555);
        if (d.path == null) openMenu(p);
    }

    public void eliminate(UUID id, String reason) {
        PlayerData d = players.get(id);
        if (!running || d == null || !d.alive) return;
        d.alive = false;
        String name = Bukkit.getOfflinePlayer(id).getName();
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            removeBanHealth(p);
            clearTag(p);
            p.getInventory().clear();
            p.setGameMode(GameMode.SPECTATOR);
            title(p, "탈락", reason, 0xAAAAAA);
        }
        broadcast(name + " 님 탈락 (" + reason + ")", 0xFF5555);
        List<UUID> alive = players.entrySet().stream().filter(e -> e.getValue().alive).map(Map.Entry::getKey).toList();
        if (alive.size() <= 1) {
            String winner = alive.isEmpty() ? "없음" : Bukkit.getOfflinePlayer(alive.get(0)).getName();
            for (Player o : Bukkit.getOnlinePlayers()) title(o, "게임 종료!", "우승: " + winner, 0xFFD83D);
            broadcast("우승자: " + winner, 0xFFD83D);
            stop();
        }
    }

    public void quit(Player p) {
        PlayerData d = data(p);
        if (d == null || !d.alive) return;
        d.offlineSince = now();
        if (p.getUniqueId().equals(banOwner)) {
            d.lastHitBy = null; // 접속 종료는 자연사 처리
            defeat(p);
        } else if (d.lastHitBy != null && now() - d.lastHitAt < 10_000) {
            defeat(p); // 전투 중 접속 종료
        }
        clearTag(p);
    }

    public void join(Player p) {
        if (!running) {
            removeBanHealth(p);
            return;
        }
        PlayerData d = players.get(p.getUniqueId());
        if (d == null) {
            d = new PlayerData();
            d.alive = false;
            players.put(p.getUniqueId(), d);
        }
        d.offlineSince = 0;
        p.showBossBar(timerBar);
        if (banBar != null) p.showBossBar(banBar);
        if (!d.alive) {
            removeBanHealth(p);
            p.getInventory().clear();
            p.setGameMode(GameMode.SPECTATOR);
        }
    }

    // ───────────── 선택 메뉴 ─────────────
    public static class Menu implements InventoryHolder {
        public final boolean enchant;
        private Inventory inventory;
        Menu(boolean enchant) { this.enchant = enchant; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private boolean needsPath(PlayerData d) { return d.level >= PlayerData.SPECIAL && d.path == null; }
    private boolean needsEnchant(PlayerData d) { return d.level >= PlayerData.ENCHANT && d.mainEnchant == null; }

    public void openMenu(Player p) {
        PlayerData d = data(p);
        if (d == null || !d.alive) return;
        boolean needPath = needsPath(d);
        if (!needPath && !needsEnchant(d)) {
            p.sendMessage(Items.text("지금은 선택할 것이 없습니다.", 0xAAAAAA));
            return;
        }
        Menu menu = new Menu(!needPath);
        menu.inventory = Bukkit.createInventory(menu, 9, Component.text(needPath ? "악마 or 천사" : "인챈트 찬스!"));
        if (needPath) {
            menu.inventory.setItem(2, icon(Material.REDSTONE_BLOCK, "악마의 메이스", Stage.DEMON.color));
            menu.inventory.setItem(6, icon(Material.QUARTZ_BLOCK, "천사의 메이스", Stage.ANGEL.color));
        } else {
            menu.inventory.setItem(1, icon(Material.ANVIL, "육중 V", 0xFFFFFF));
            menu.inventory.setItem(3, icon(Material.IRON_CHESTPLATE, "격파 IV", 0xFFFFFF));
            menu.inventory.setItem(5, icon(Material.ROTTEN_FLESH, "강타 V", 0xFFFFFF));
            menu.inventory.setItem(7, icon(Material.SPIDER_EYE, "살충 V", 0xFFFFFF));
        }
        // 이벤트 처리 중에 열지 않도록 한 틱 뒤에 엽니다.
        Bukkit.getScheduler().runTask(plugin, () -> p.openInventory(menu.inventory));
    }

    private ItemStack icon(Material m, String name, int color) {
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Items.text(name, color));
        item.setItemMeta(meta);
        return item;
    }

    public void choose(Player p, Menu menu, int slot) {
        PlayerData d = data(p);
        if (d == null || !d.alive) return;
        if (menu.enchant) {
            String pick = switch (slot) { case 1 -> "density"; case 3 -> "breach"; case 5 -> "smite"; case 7 -> "bane"; default -> null; };
            if (pick == null || !needsEnchant(d)) return;
            d.mainEnchant = pick;
        } else {
            Stage pick = slot == 2 ? Stage.DEMON : slot == 6 ? Stage.ANGEL : null;
            if (pick == null || d.level < PlayerData.SPECIAL || d.path != null) return;
            d.path = pick;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            p.closeInventory();
            if (data(p) == d && d.alive) {
                sync(p, d);
                if (needsEnchant(d)) openMenu(p);
            }
        });
    }

    // ───────────── 도우미 ─────────────
    private void dropRods(Player p) {
        org.bukkit.util.Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() > 0.01) dir.normalize(); else dir.setX(1);
        Item drop = p.getWorld().dropItem(p.getLocation().add(0, 0.8, 0), new ItemStack(Material.BREEZE_ROD, BREEZE_RODS));
        drop.setVelocity(dir.multiply(0.3));
        drop.setCanMobPickup(false);
        drop.setInvulnerable(true);
        drop.getPersistentDataContainer().set(dropOwner, PersistentDataType.STRING, p.getUniqueId().toString());
    }

    private boolean standable(Location l) {
        Block feet = l.getBlock();
        Block below = feet.getRelative(0, -1, 0);
        Block head = feet.getRelative(0, 1, 0);
        return below.getType().isSolid() && below.getType() != Material.MAGMA_BLOCK
                && feet.isPassable() && head.isPassable() && !feet.isLiquid() && !head.isLiquid()
                && feet.getType() != Material.FIRE && world.getWorldBorder().isInside(l);
    }

    /** 제자리가 안전하면 그대로, 아니면 보더 안의 가까운 안전한 땅. */
    public Location safeSpot(Location origin) {
        if (origin.getWorld().equals(world) && standable(origin)) return origin;
        WorldBorder border = world.getWorldBorder();
        double half = Math.max(1, border.getSize() / 2 - 3);
        Location c = border.getCenter();
        double x = Math.max(c.getX() - half, Math.min(c.getX() + half, origin.getX()));
        double z = Math.max(c.getZ() - half, Math.min(c.getZ() + half, origin.getZ()));
        for (int r = 0; r <= 24; r += 3) {
            for (int dx = -r; dx <= r; dx += 3) {
                for (int dz = -r; dz <= r; dz += 3) {
                    int bx = (int) Math.floor(x) + dx, bz = (int) Math.floor(z) + dz;
                    Location l = new Location(world, bx + 0.5, world.getHighestBlockYAt(bx, bz) + 1, bz + 0.5,
                            origin.getYaw(), origin.getPitch());
                    if (standable(l)) return l;
                }
            }
        }
        return world.getSpawnLocation();
    }

    public double maxHealth(Player p) { return p.getAttribute(Attribute.MAX_HEALTH).getValue(); }

    private void removeBanHealth(Player p) {
        p.getAttribute(Attribute.MAX_HEALTH).removeModifier(banHealth);
        if (p.getHealth() > maxHealth(p)) p.setHealth(maxHealth(p));
    }

    private void title(Player p, String main, String sub, int color) {
        p.showTitle(Title.title(Items.text(main, color), Items.text(sub, 0xFFFFFF),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
    }

    private void broadcast(String message, int color) {
        Bukkit.broadcast(Items.text("[메이스] " + message, color));
    }
}
