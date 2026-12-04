package kr.maceup;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.ToolComponent;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

public class Items {
    private final NamespacedKey type;
    private final NamespacedKey sig;

    public Items(MaceUp plugin) {
        type = new NamespacedKey(plugin, "type");
        sig = new NamespacedKey(plugin, "sig");
    }

    public static Component text(String s, int color) {
        return Component.text(s, TextColor.color(color)).decoration(TextDecoration.ITALIC, false);
    }

    private String read(ItemStack item, NamespacedKey key) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    public String typeOf(ItemStack item) { return read(item, type); }
    public String signatureOf(ItemStack item) { return read(item, sig); }
    public boolean isMace(ItemStack item) { return "mace".equals(typeOf(item)); }
    public boolean isBound(ItemStack item) {
        String t = typeOf(item);
        return "mace".equals(t) || "elytra".equals(t);
    }

    private void tag(ItemMeta meta, String value) {
        meta.getPersistentDataContainer().set(type, PersistentDataType.STRING, value);
    }

    public static String signature(PlayerData d) {
        return d.level + ":" + d.stage().id + ":" + d.path + ":" + d.mainEnchant;
    }

    public ItemStack mace(PlayerData d) {
        Stage stage = d.stage();
        ItemStack item = new ItemStack(Material.MACE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(stage.title, stage.color));
        meta.setItemModel(new NamespacedKey("maceup", stage.id));
        meta.setUnbreakable(true);
        tag(meta, "mace");
        meta.getPersistentDataContainer().set(sig, PersistentDataType.STRING, signature(d));

        int level = d.level;
        if (level >= 1 && level <= 5) meta.addEnchant(Enchantment.DENSITY, level, true);
        if (level == 2) meta.addEnchant(Enchantment.FIRE_ASPECT, 1, true);
        if (level >= PlayerData.ENCHANT) {
            String main = d.mainEnchant == null ? "density" : d.mainEnchant;
            switch (main) {
                case "breach" -> meta.addEnchant(Enchantment.BREACH, 4, true);
                case "smite" -> meta.addEnchant(Enchantment.SMITE, 5, true);
                case "bane" -> meta.addEnchant(Enchantment.BANE_OF_ARTHROPODS, 5, true);
                default -> meta.addEnchant(Enchantment.DENSITY, 5, true);
            }
            meta.addEnchant(Enchantment.FIRE_ASPECT, 2, true);
            meta.addEnchant(Enchantment.UNBREAKING, 3, true);
            meta.addEnchant(Enchantment.MENDING, 1, true);
        }
        if (d.windBurst() > 0) meta.addEnchant(Enchantment.WIND_BURST, d.windBurst(), true);

        if (level <= 1) {
            ToolComponent tool = meta.getTool();
            tool.addRule(level == 0 ? Tag.LOGS : Tag.MINEABLE_PICKAXE, 8.0f, true);
            meta.setTool(tool);
        }

        List<Component> lore = new ArrayList<>();
        for (String line : describe(d)) lore.add(text(line, 0xBBBBBB));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private List<String> describe(PlayerData d) {
        List<String> out = new ArrayList<>();
        if (d.level == 0) out.add("나무를 빠르게 캡니다");
        if (d.level == 1) out.add("돌을 빠르게 캡니다");
        if (d.bonusDamage() > 0) out.add("추가 대미지 +" + (int) d.bonusDamage());
        if (d.level >= PlayerData.IRON) out.add("20% 확률로 방패를 5초간 봉인");
        if (d.level == 7) out.add("타격 시 5% 확률로 황금사과 1개 (10초)");
        if (d.level == 9) out.add("타격 시 15% 확률로 1.5초 속박 (12초)");
        if (d.level == 10) out.add("갑옷 방어력 10% 무시");
        if (d.level == 11) out.add("타격 시 25% 확률로 버프 8초");
        if (d.level >= PlayerData.SPECIAL && d.path == Stage.DEMON) out.add("웅크리고 우클릭: 돌진 타격 (15초)");
        if (d.level >= PlayerData.SPECIAL && d.path == Stage.ANGEL) out.add("천사의 겉날개 + 무한 폭죽 (Y 100 제한)");
        if (d.level == PlayerData.BAN) out.add("처치한 상대를 탈락시킵니다");
        return out;
    }

    public ItemStack compass() {
        ItemStack item = new ItemStack(Material.COMPASS);
        CompassMeta meta = (CompassMeta) item.getItemMeta();
        meta.displayName(text("추적 나침반", 0x55FFFF));
        tag(meta, "compass");
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack pickaxe() {
        ItemStack item = new ItemStack(Material.DIAMOND_PICKAXE);
        item.addUnsafeEnchantment(Enchantment.EFFICIENCY, 5);
        item.addUnsafeEnchantment(Enchantment.FORTUNE, 3);
        item.addUnsafeEnchantment(Enchantment.UNBREAKING, 3);
        return item;
    }

    public ItemStack elytra() {
        ItemStack item = new ItemStack(Material.ELYTRA);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("천사의 겉날개", Stage.ANGEL.color));
        meta.setUnbreakable(true);
        tag(meta, "elytra");
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack rocket() {
        ItemStack item = new ItemStack(Material.FIREWORK_ROCKET);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("무한 폭죽", Stage.ANGEL.color));
        tag(meta, "rocket");
        item.setItemMeta(meta);
        return item;
    }

    /** 제작한 다이아 장비와 방패에 자동 강화. 해당 없으면 null. */
    public ItemStack upgradeCrafted(ItemStack result) {
        if (result == null) return null;
        String name = result.getType().name();
        ItemStack item = result.clone();
        ItemMeta meta = item.getItemMeta();
        if (name.matches("DIAMOND_(HELMET|CHESTPLATE|LEGGINGS|BOOTS)")) {
            meta.addEnchant(Enchantment.PROTECTION, 4, true);
            meta.setUnbreakable(true);
        } else if (name.equals("DIAMOND_SWORD")) {
            meta.addEnchant(Enchantment.SHARPNESS, 5, true);
        } else if (name.equals("DIAMOND_SPEAR")) {
            Enchantment lunge = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("lunge"));
            if (lunge == null) return null;
            meta.addEnchant(lunge, 3, true);
        } else if (name.equals("SHIELD")) {
            meta.setUnbreakable(true);
        } else {
            return null;
        }
        item.setItemMeta(meta);
        return item;
    }
}
