package kr.maceup;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class Listeners implements Listener {
    private final MaceUp plugin;
    private final Game game;
    private final Items items;

    public Listeners(MaceUp plugin, Game game, Items items) {
        this.plugin = plugin;
        this.game = game;
        this.items = items;
    }

    private static boolean chance(double p) { return ThreadLocalRandom.current().nextDouble() < p; }

    private boolean locked(Player p) {
        PlayerData d = game.data(p);
        return d != null && d.alive && game.stunned(d);
    }

    private boolean peaceful(Player p) {
        PlayerData d = game.data(p);
        return d != null && d.alive && (game.stunned(d) || game.guarded(d) || game.grace());
    }

    // ───────────── 대미지 / 사망 ─────────────
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Entity cause = e.getDamageSource().getCausingEntity();
        if (cause instanceof Player attacker && locked(attacker) && !attacker.equals(e.getEntity())) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getEntity() instanceof Player victim)) return;
        PlayerData v = game.data(victim);
        if (v == null || !v.alive) return;
        if (game.grace() || game.stunned(v)) {
            e.setCancelled(true);
            if (e.getCause() == EntityDamageEvent.DamageCause.VOID)
                Bukkit.getScheduler().runTask(plugin, () -> victim.teleport(game.safeSpot(victim.getLocation())));
            return;
        }
        if (!(cause instanceof Player attacker) || attacker.equals(victim)) return;
        PlayerData a = game.data(attacker);
        if (a == null) return;
        String reason = game.blockReason(attacker, victim);
        if (reason != null) {
            e.setCancelled(true);
            attacker.sendActionBar(Items.text(reason, 0xFF5555));
            return;
        }
        v.lastHitBy = attacker.getUniqueId();
        v.lastHitAt = Game.now();

        boolean melee = e instanceof EntityDamageByEntityEvent by && by.getDamager().equals(attacker)
                && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK;
        if (!melee || !items.isMace(attacker.getInventory().getItemInMainHand())) return;
        applyAbilities(e, attacker, a, victim, v);
    }

    @SuppressWarnings("deprecation")
    private void applyAbilities(EntityDamageEvent e, Player attacker, PlayerData a, Player victim, PlayerData v) {
        long t = Game.now();
        if (a.bonusDamage() > 0) e.setDamage(e.getDamage() + a.bonusDamage());

        if (a.level == 10 && e.isApplicable(EntityDamageEvent.DamageModifier.ARMOR)) {
            e.setDamage(EntityDamageEvent.DamageModifier.ARMOR,
                    e.getDamage(EntityDamageEvent.DamageModifier.ARMOR) * 0.9);
        }
        if (a.level >= PlayerData.IRON && victim.isBlocking() && chance(0.20)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                victim.clearActiveItem();
                victim.setCooldown(Material.SHIELD, 100);
                victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1f, 1f);
            });
        }
        if (a.level == 7 && t >= a.goldReady && chance(0.05)) {
            a.goldReady = t + 10_000;
            attacker.getInventory().addItem(new ItemStack(Material.GOLDEN_APPLE))
                    .values().forEach(i -> attacker.getWorld().dropItemNaturally(attacker.getLocation(), i));
        }
        if (a.level == 9 && t >= a.diamondReady && chance(0.15)) {
            a.diamondReady = t + 12_000;
            v.frozenUntil = t + 1_500;
            victim.sendActionBar(Items.text("속박!", Stage.DIAMOND.color));
        }
        if (a.level == 11 && chance(0.25)) {
            List<PotionEffectType> options = new ArrayList<>(List.of(
                    PotionEffectType.STRENGTH, PotionEffectType.RESISTANCE, PotionEffectType.HEALTH_BOOST));
            options.removeIf(attacker::hasPotionEffect);
            if (!options.isEmpty()) {
                PotionEffectType pick = options.get(ThreadLocalRandom.current().nextInt(options.size()));
                attacker.addPotionEffect(new PotionEffect(pick, 160, 0));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        PlayerData d = game.data(e.getPlayer());
        if (d == null || !d.alive) return;
        e.setCancelled(true);
        e.setReviveHealth(1.0);
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> game.defeat(p));
        d.stunUntil = Game.now() + 1_000; // 처리 전까지 추가 피해 방지
    }

    // ───────────── 악마 돌진 ─────────────
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (locked(p)) {
            e.setCancelled(true);
            return;
        }
        Block block = e.getClickedBlock();
        if (items.isBound(e.getItem()) && block != null && e.getAction() == Action.RIGHT_CLICK_BLOCK
                && (block.getType() == Material.DECORATED_POT || block.getType().name().endsWith("SHELF"))) {
            e.setCancelled(true);
            return;
        }
        if (peaceful(p) && e.getItem() != null) {
            Material m = e.getItem().getType();
            boolean harmful = m == Material.LAVA_BUCKET || m == Material.FLINT_AND_STEEL
                    || m == Material.FIRE_CHARGE || m == Material.END_CRYSTAL || m == Material.TNT_MINECART;
            boolean windNearOthers = m == Material.WIND_CHARGE && p.getNearbyEntities(8, 8, 8).stream()
                    .anyMatch(o -> o instanceof Player other && other.getGameMode() != GameMode.SPECTATOR);
            if (harmful || windNearOthers) {
                e.setCancelled(true);
                return;
            }
        }
        if (!e.getAction().isRightClick() || !p.isSneaking() || !items.isMace(e.getItem())) return;
        PlayerData d = game.data(p);
        if (d == null || d.level < PlayerData.SPECIAL || d.path != Stage.DEMON) return;
        e.setCancelled(true);
        dash(p, d);
    }

    private void dash(Player p, PlayerData d) {
        long t = Game.now();
        if (t < d.dashReady) {
            p.sendActionBar(Items.text("돌진 대기 " + ((d.dashReady - t) / 1000 + 1) + "초", 0xFF5555));
            return;
        }
        Player target = p.getNearbyEntities(12, 12, 12).stream()
                .filter(o -> o instanceof Player other && other.getGameMode() == GameMode.SURVIVAL
                        && game.data(other) != null && game.blockReason(p, other) == null
                        && p.getLocation().distance(other.getLocation()) <= 12 && p.hasLineOfSight(other))
                .map(o -> (Player) o)
                .min(Comparator.comparingDouble(o -> o.getLocation().distanceSquared(p.getLocation())))
                .orElse(null);
        if (target == null) {
            p.sendActionBar(Items.text("12칸 안에 공격할 대상이 없습니다", 0xFF5555));
            return;
        }
        d.dashReady = t + 15_000;
        Vector v = target.getLocation().toVector().subtract(p.getLocation().toVector());
        p.setVelocity(v.normalize().multiply(1.8).setY(0.35));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.7f, 1.4f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            PlayerData td = game.data(target);
            if (game.data(p) != d || td == null || !target.isOnline() || !p.getWorld().equals(target.getWorld())) return;
            if (p.getLocation().distance(target.getLocation()) > 5 || game.blockReason(p, target) != null) return;
            p.setFallDistance(0);
            td.lastHitBy = p.getUniqueId();
            td.lastHitAt = Game.now();
            p.swingMainHand();
            fixedDamage(target, 8.0); // 방패·갑옷 무시 고정 대미지 (하트 4칸)
        }, 8L);
    }

    private void fixedDamage(Player target, double amount) {
        double absorbed = Math.min(target.getAbsorptionAmount(), amount);
        target.setAbsorptionAmount(target.getAbsorptionAmount() - absorbed);
        double left = target.getHealth() - (amount - absorbed);
        target.playHurtAnimation(0);
        target.getWorld().playSound(target.getLocation(), Sound.ITEM_MACE_SMASH_GROUND, 1f, 1f);
        if (left > 0) target.setHealth(left);
        else if (!useTotem(target)) target.setHealth(0);
    }

    private boolean useTotem(Player p) {
        for (org.bukkit.inventory.EquipmentSlot slot : new org.bukkit.inventory.EquipmentSlot[]{
                org.bukkit.inventory.EquipmentSlot.HAND, org.bukkit.inventory.EquipmentSlot.OFF_HAND}) {
            ItemStack item = p.getInventory().getItem(slot);
            if (item.getType() != Material.TOTEM_OF_UNDYING) continue;
            item.setAmount(item.getAmount() - 1);
            p.getInventory().setItem(slot, item);
            p.setHealth(1.0);
            p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
            p.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
            return true;
        }
        return false;
    }

    // ───────────── 이동 / 행동 제한 ─────────────
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        PlayerData d = game.data(p);
        if (d == null || !d.alive) return;
        Location from = e.getFrom(), to = e.getTo();
        if (game.stunned(d) || d.frozenUntil > Game.now()) {
            if (from.getX() != to.getX() || from.getZ() != to.getZ() || to.getY() > from.getY()) {
                Location stay = from.clone();
                stay.setYaw(to.getYaw());
                stay.setPitch(to.getPitch());
                e.setTo(stay);
            }
            return;
        }
        if (to.getY() >= 100 && to.getY() > from.getY()
                && "elytra".equals(items.typeOf(p.getInventory().getChestplate()))) {
            Location capped = to.clone();
            capped.setY(Math.min(from.getY(), 100));
            e.setTo(capped);
            if (p.isGliding()) p.setVelocity(p.getVelocity().setY(-0.4));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (locked(e.getPlayer()) && (c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || c == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        if (game.running) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Items.text("게임 중에는 다른 차원에 갈 수 없습니다", 0xFF5555));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (locked(e.getPlayer()) || (peaceful(e.getPlayer()) && e.getBlock().getType() == Material.TNT))
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && locked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onBoost(PlayerElytraBoostEvent e) {
        if ("rocket".equals(items.typeOf(e.getItemStack()))) e.setShouldConsume(false);
    }

    // ───────────── 아이템 보호 ─────────────
    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        ItemStack item = e.getItemDrop().getItemStack();
        if (locked(e.getPlayer()) || items.isBound(item) || "rocket".equals(items.typeOf(item))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        String owner = e.getItem().getPersistentDataContainer()
                .get(game.dropOwner, org.bukkit.persistence.PersistentDataType.STRING);
        if (p.getUniqueId().toString().equals(owner) || locked(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMerge(ItemMergeEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(game.dropOwner)
                || e.getTarget().getPersistentDataContainer().has(game.dropOwner)) e.setCancelled(true);
    }

    private boolean restricted(ItemStack item) {
        return items.isBound(item) || "rocket".equals(items.typeOf(item));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getView().getTopInventory().getHolder() instanceof Game.Menu menu) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory()) game.choose(p, menu, e.getSlot());
            return;
        }
        if (locked(p)) {
            e.setCancelled(true);
            return;
        }
        ItemStack current = e.getCurrentItem(), cursor = e.getCursor(), swapped = null;
        if (e.getHotbarButton() >= 0) swapped = p.getInventory().getItem(e.getHotbarButton());
        if (e.getClick() == ClickType.SWAP_OFFHAND) swapped = p.getInventory().getItemInOffHand();
        if (!restricted(current) && !restricted(cursor) && !restricted(swapped)) return;
        InventoryType top = e.getView().getTopInventory().getType();
        boolean ownInventory = top == InventoryType.CRAFTING || top == InventoryType.CREATIVE;
        boolean bundle = isBundle(current) || isBundle(cursor);
        boolean craftSlot = e.getSlotType() == InventoryType.SlotType.CRAFTING;
        if (!ownInventory || bundle || craftSlot || e.getClickedInventory() == null) e.setCancelled(true);
    }

    private boolean isBundle(ItemStack item) { return item != null && item.getType().name().endsWith("BUNDLE"); }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Game.Menu) {
            e.setCancelled(true);
            return;
        }
        if (!restricted(e.getOldCursor())) return;
        boolean craftGrid = e.getView().getTopInventory().getType() == InventoryType.CRAFTING
                && e.getRawSlots().stream().anyMatch(s -> s < 5);
        boolean other = e.getView().getTopInventory().getType() != InventoryType.CRAFTING
                && e.getRawSlots().stream().anyMatch(s -> s < e.getView().getTopInventory().getSize());
        if (craftGrid || other) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        ItemStack hand = e.getPlayer().getInventory().getItem(e.getHand());
        if (locked(e.getPlayer()) || (restricted(hand) && (e.getRightClicked() instanceof ItemFrame
                || e.getRightClicked() instanceof Allay))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (restricted(e.getPlayerItem())) e.setCancelled(true);
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        ItemStack result = e.getInventory().getResult();
        if (result == null) return;
        if (result.getType() == Material.MACE) {
            e.getInventory().setResult(null);
            return;
        }
        for (ItemStack item : e.getInventory().getMatrix()) {
            if (restricted(item)) {
                e.getInventory().setResult(null);
                return;
            }
        }
        if (e.isRepair()) return;
        ItemStack upgraded = items.upgradeCrafted(result);
        if (upgraded != null) e.getInventory().setResult(upgraded);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCrafter(org.bukkit.event.block.CrafterCraftEvent e) {
        if (e.getResult().getType() == Material.MACE) {
            e.setCancelled(true);
            return;
        }
        ItemStack upgraded = items.upgradeCrafted(e.getResult());
        if (upgraded != null) e.setResult(upgraded);
    }

    @EventHandler
    public void onEnchant(PrepareItemEnchantEvent e) {
        if (e.getItem().getType() == Material.MACE) e.setCancelled(true);
    }

    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        ItemStack first = e.getInventory().getItem(0);
        if (first != null && first.getType() == Material.MACE) e.setResult(null);
    }

    // ───────────── 접속 / 채팅 ─────────────
    @EventHandler
    public void onJoin(PlayerJoinEvent e) { game.join(e.getPlayer()); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { game.quit(e.getPlayer()); }

    private final Set<UUID> spectators = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void refreshSpectators() {
        spectators.clear();
        if (game.running) game.players.forEach((id, d) -> { if (!d.alive) spectators.add(id); });
    }

    @EventHandler(ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        if (!spectators.contains(e.getPlayer().getUniqueId())) return;
        e.viewers().removeIf(a -> a instanceof Player p && !spectators.contains(p.getUniqueId()));
        e.message(Items.text("[관전] ", 0xAAAAAA).append(e.message()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        PlayerData d = game.data(e.getPlayer());
        if (d == null || d.alive || e.getPlayer().isOp()) return;
        String cmd = e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT).replace("minecraft:", "");
        if (List.of("msg", "tell", "w", "me", "teammsg", "tm").contains(cmd)) e.setCancelled(true);
    }
}
