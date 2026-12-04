package kr.maceup;

public enum Stage {
    WOOD("wood", "나무 메이스", 0x9C7143),
    STONE("stone", "돌 메이스", 0x9A9A9A),
    COAL("coal", "석탄 메이스", 0x555560),
    COPPER("copper", "구리 메이스", 0xD9825B),
    IRON("iron", "철 메이스", 0xE0E0E0),
    NORMAL("normal", "일반 메이스", 0xAAB4D4),
    ENCHANT("enchant", "인챈트 찬스 메이스", 0xC77DFF),
    GOLD("gold", "금 메이스", 0xFFD83D),
    EMERALD("emerald", "에메랄드 메이스", 0x2EE66B),
    DIAMOND("diamond", "다이아 메이스", 0x4DE8E0),
    NETHERITE("netherite", "네더라이트 메이스", 0x8A6F7A),
    ULTIMATE("ultimate", "궁극의 메이스", 0xFF7AF6),
    DEMON("demon", "악마의 메이스", 0xE0243A),
    ANGEL("angel", "천사의 메이스", 0xFFF6C2),
    BAN("ban", "밴 메이스", 0xFF3030);

    public final String id;
    public final String title;
    public final int color;

    Stage(String id, String title, int color) {
        this.id = id;
        this.title = title;
        this.color = color;
    }
}
