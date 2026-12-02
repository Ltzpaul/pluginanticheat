package vn.ltzcore.gui;

import vn.ltzcore.core.Reflect;
import vn.ltzcore.economy.EconomyManager;
import vn.ltzcore.lifesteal.LifeStealManager;
import vn.ltzcore.storage.Database;
import vn.ltzcore.util.MoneyFormat;
import vn.ltzcore.HavenExpansion;

import java.lang.reflect.Array;
import java.util.*;

/** Lightweight inventory menus. A single click listener handles all LTZCore menus. */
public final class GuiManager {
    public static final String MAIN = "§8Menu";
    public static final String UTILITY = "§8Tiện Ích";
    public static final String LIFE = "§8LifeSteal";
    public static final String SHOP = "§8Shop";
    public static final String SHOP_CATEGORY_PREFIX = "§8Shop • ";
    public static final String SELL = "§8Sell";
    public static final String CRATES = "§8Crates";
    public static final String RANKS = "§8Ranks";
    public static final String RANK_CHOICE_PREFIX = "§8Rank • ";
    public static final String ADMIN = "§cAdmin";
    public static final String HEART_SHOP = "§8Heart Shop";
    public static final String CRATE_PREVIEW = "§8Crate • Preview";
    public static final String CRATE_EDITOR_PREFIX = "§8Crate Editor: ";
    private static final String CRATE_ANIMATION = "§8Crate • Opening";
    private static final String PROFILE = "§8Hồ Sơ";
    public static final String HOME_SELECT = "§8Homes";
    public static final String HOME_SET = "§8Đặt Home";
    public static final String HOME_DELETE_CONFIRM = "§8Xác Nhận Xóa Home";
    public static final String SHARD_TOP = "§8Top Shards";
    public static final String SHOP_BUY = "§8Shop • Mua";
    public static final String SHOP_SHARD = "§8Shop • Shards";
    public static final String RTP_GUI = "§8RTP";
    public static final String SETTINGS = "§8Settings";
    public static final String ENDER_CHEST_PREFIX = "§8Ender Chest • ";
    public static final String STATS_PREFIX = "§8Stats • ";
    public static final String TEAM_EMPTY = "§8Team";
    public static final String TEAM_MEMBERS = "§8Team • Thành Viên";
    public static final String TEAM_INVITE = "§8Team • Mời";
    public static final String TEAM_LIST = "§8Team • Danh Sách";
    public static final String TEAM_MAIN_PREFIX = "§8Team • ";
    private static final String EC_LOCKED_MARKER = "§0HAVEN_EC_LOCKED";
    public static final String SELL_LORE_PREFIX = "§7Bán được: §a$";
    private static final List<Integer> SHOP_ITEMS = List.of(9, 10, 11, 12, 13, 14, 15, 16, 17);
    private record ShopSelection(String category, String itemKey, String displayName, long unitPrice, int quantity) {}
    private final Object plugin;
    private final Database db;
    private final EconomyManager economy;
    private final LifeStealManager life;
    private final Runnable eventEndCallback;
    private final Map<UUID, String> crateSessions = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, List<String>> homeMenuNames = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Boolean> homeSetMode = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> pendingHomeDeletes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, ShopSelection> shopSelections = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Object> activeEnderChests = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, UUID> enderChestViewers = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Integer> enderChestUnlockedSlots = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Object> enderChestOpenBlocks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Integer> enderChestBlockViewers = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, List<String[]>> teamMemberCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, List<UUID>> teamInviteCandidates = new java.util.concurrent.ConcurrentHashMap<>();
    private HavenExpansion expansion;
    public void setExpansion(HavenExpansion expansion) { this.expansion = expansion; }

    public GuiManager(Object plugin, Database db, EconomyManager economy, LifeStealManager life, Runnable eventEndCallback) {
        this.plugin = plugin; this.db = db; this.economy = economy; this.life = life; this.eventEndCallback=eventEndCallback;
    }

    public void openMain(Object player) {
        Object inv = inventory(MAIN, 27);
        item(inv, 9, "PLAYER_HEAD", "§b§lHồ Sơ", List.of("§a$" + MoneyFormat.compact(safeBalance(player)) + " §8• §d" + MoneyFormat.compact(shardBalance(player)) + " Shard"));
        item(inv, 10, "EMERALD", "§a§lShop", List.of());
        item(inv, 11, "HOPPER", "§6§lSell", List.of());
        item(inv, 12, "NAME_TAG", "§e§lRanks", List.of());
        item(inv, 13, "CLOCK", "§b§lPlaytime", List.of("§f" + currentPlaytime(player)));
        item(inv, 14, "AMETHYST_SHARD", "§d§lShards", List.of("§d" + MoneyFormat.compact(shardBalance(player)) + " Shard"));
        item(inv, 15, "PAPER", "§b§lOrders", List.of());
        item(inv, 16, "BOOK", "§6§lAuction", List.of());
        item(inv, 17, "SPAWNER", "§d§lSpawners", List.of("§d" + MoneyFormat.compact(configLong("spawners.price-shards-per-spawner", 800)) + " Shard"));
        item(inv, 22, "COMPASS", "§a§lTiện Ích", List.of());
        open(player, inv);
    }

    private long safeBalance(Object player) { try { return economy.balance(uuid(player)); } catch (Exception e) { return 0; } }

    public void openProfile(Object player) {
        Object inv = inventory(PROFILE, 27);
        String pName = String.valueOf(Reflect.call(player, "getName"));
        item(inv, 11, "PLAYER_HEAD", "§b§l" + pName, List.of(
                safePrefix(player),
                "§a$" + MoneyFormat.compact(safeBalance(player)) + " §8• §d" + MoneyFormat.compact(shardBalance(player)) + " Shard",
                "§7Playtime: §f" + currentPlaytime(player)));
        item(inv, 15, "DIAMOND_SWORD", "§e§lThống Kê", List.of("§7/stats"));
        item(inv, 18, "ARROW", "§eQuay lại", List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    /** Clean 3-world RTP GUI (Overworld, Nether, The End) opened by /rtp and RTP NPC. */
    public void openRtpGui(Object player) {
        Object inv = inventory(RTP_GUI, 27);
        int owRadius = Math.max(300, Math.min(10000, configInt("rtp.radius", 1500)));
        int owMin = Math.max(100, Math.min(owRadius - 1, configInt("rtp.min-distance", 300)));
        int netherRadius = Math.max(200, Math.min(8000, configInt("rtp.nether-radius", 1000)));
        int netherMin = Math.max(50, Math.min(netherRadius - 1, configInt("rtp.nether-min-distance", 150)));
        int endRadius = Math.max(1200, Math.min(10000, configInt("rtp.end-radius", 2500)));
        int endMin = Math.max(1000, Math.min(endRadius - 1, configInt("rtp.end-min-distance", 1050)));

        item(inv, 11, "GRASS_BLOCK", "§a§lOVERWORLD", List.of("§7" + owMin + " - " + owRadius));
        item(inv, 13, "NETHERRACK", "§c§lNETHER", List.of("§7" + netherMin + " - " + netherRadius));
        item(inv, 15, "END_STONE", "§5§lTHE END", List.of("§7" + endMin + " - " + endRadius));
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    /** Clean DonutSMP-style /stats [player] GUI for both self and other online/offline players. */
    public void openStats(Object viewer, UUID targetId, String targetName, boolean online, long playtimeSeconds, long[] stats) {
        Object inv = inventory(STATS_PREFIX + targetName, 27);
        String rankName = "Member";
        String prefix = "§7[Member]";
        long money = 0L, shards = 0L, bounty = 0L, streak = 0L;
        int hearts = 10;
        try {
            rankName = db.rank(targetId);
            prefix = db.rankPrefix(rankName);
            money = economy.balance(targetId);
            shards = db.shardBalance(targetId);
            bounty = db.bountyTotal(targetId);
            streak = db.dailyStreak(targetId);
            hearts = life.hearts(targetId);
        } catch (Exception ignored) { }

        long kills = stats.length > 0 ? stats[0] : 0L;
        long deaths = stats.length > 1 ? stats[1] : 0L;
        long mobs = stats.length > 2 ? stats[2] : 0L;
        long broken = stats.length > 3 ? stats[3] : 0L;
        long placed = stats.length > 4 ? stats[4] : 0L;
        String kdr = deaths == 0 ? String.valueOf(kills) : String.format(Locale.ROOT, "%.2f", (double) kills / (double) deaths);
        long hours = playtimeSeconds / 3600L;
        long mins = (playtimeSeconds % 3600L) / 60L;
        String pt = hours >= 24 ? (hours / 24) + "d " + (hours % 24) + "h " + mins + "m" : hours + "h " + mins + "m";

        item(inv, 4, "PLAYER_HEAD", prefix + " §f" + targetName, List.of(
                (online ? "§a● Online" : "§7● Offline") + " §8• §e" + streak + "d" + (life.enabled() ? " §8• §c" + hearts + "❤" : "")));
        item(inv, 10, "GOLD_INGOT", "§a§lTiền", List.of("§a$" + MoneyFormat.compact(money), "§7Bounty: §6$" + MoneyFormat.compact(bounty)));
        item(inv, 11, "AMETHYST_SHARD", "§d§lShards", List.of("§d" + MoneyFormat.compact(shards)));
        item(inv, 12, "CLOCK", "§b§lPlaytime", List.of("§f" + pt));
        item(inv, 14, "DIAMOND_SWORD", "§c§lPvP", List.of("§a" + kills + " §8/ §c" + deaths + " §7(K/D §e" + kdr + "§7)"));
        item(inv, 15, "ZOMBIE_HEAD", "§e§lMobs", List.of("§f" + MoneyFormat.compact(mobs)));
        item(inv, 16, "DIAMOND_PICKAXE", "§b§lBlocks", List.of("§7Đào: §f" + MoneyFormat.compact(broken), "§7Đặt: §f" + MoneyFormat.compact(placed)));
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(viewer, inv);
    }

    // -------------------- Clean Beginner-Friendly /team GUIs --------------------
    public void openTeamMenu(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) {
                openTeamEmpty(player);
                return;
            }
            long teamId = Long.parseLong(team[0]);
            String teamName = team[1];
            String tag = team[2];
            String ownerUuid = team[3];
            boolean hasHome = team[4] != null && !team[4].isBlank();
            boolean pvp = "1".equals(team[10]);
            int count = db.teamMemberCount(teamId);
            int maxMembers = Math.max(2, Math.min(50, configInt("teams.max-members", 10)));
            String role = db.teamMemberRole(id);
            boolean isOwner = "OWNER".equalsIgnoreCase(role);
            boolean isManager = isOwner || "ADMIN".equalsIgnoreCase(role);
            boolean teamChatOn = Boolean.TRUE.equals(Reflect.call(plugin, "isTeamChatToggled", id));
            String ownerName = db.userName(UUID.fromString(ownerUuid));
            if (ownerName == null) ownerName = "Unknown";

            Object inv = inventory(TEAM_MAIN_PREFIX + teamName, 27);
            item(inv, 4, "NETHER_STAR", "§b§l" + teamName + " §7[" + tag + "]", List.of(
                    "§7Owner: §f" + ownerName + " §8• §a" + count + "/" + maxMembers,
                    "§7Vai trò: " + formatTeamRole(role)));
            item(inv, 10, "PLAYER_HEAD", "§e§lThành Viên", List.of("§7" + count + "/" + maxMembers));
            item(inv, 11, "LIME_DYE", "§a§lMời", List.of(isManager ? "§7Mời người online" : "§cChỉ Owner/Admin"));
            item(inv, 12, "RED_BED", "§6§lTeam Home", List.of(
                    hasHome ? "§aĐã đặt" : "§cChưa đặt",
                    isManager ? "§8Trái: TP • Phải: Đặt" : "§8Trái: TP"));
            item(inv, 13, "WRITABLE_BOOK", "§b§lTeam Chat", List.of(teamChatOn ? "§a● ON" : "§c● OFF"));
            item(inv, 14, "SHIELD", "§c§lTeam PvP", List.of(pvp ? "§c● ON" : "§a● OFF"));
            item(inv, 15, "BOOK", "§f§lDanh Sách", List.of());
            item(inv, 16, isOwner ? "TNT" : "RED_CONCRETE",
                    isOwner ? "§4§lGiải Tán" : "§c§lRời Team",
                    isOwner ? List.of("§cShift + Click") : List.of());
            item(inv, 22, "BARRIER", "§cĐóng", List.of());
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông thể mở Team GUI: " + e.getMessage());
        }
    }

    private void openTeamEmpty(Object player) {
        UUID id = uuid(player);
        Object inv = inventory(TEAM_EMPTY, 27);
        String pendingInfo = null;
        try { pendingInfo = (String) Reflect.call(plugin, "pendingTeamInviteLabel", id); } catch (Exception ignored) { }

        item(inv, 11, "LIME_CONCRETE", "§a§lTạo Team", List.of("§7Click rồi nhập tên"));
        if (pendingInfo != null && !pendingInfo.isBlank()) {
            item(inv, 13, "ENCHANTED_BOOK", "§e§lLời Mời", List.of("§b" + pendingInfo, "§8Trái: Nhận • Phải: Từ chối"));
        } else {
            item(inv, 13, "PAPER", "§7Lời Mời", List.of("§8Trống"));
        }
        item(inv, 15, "BOOK", "§b§lDanh Sách", List.of());
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    public void openTeamMembers(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { openTeamEmpty(player); return; }
            long teamId = Long.parseLong(team[0]);
            String myRole = db.teamMemberRole(id);
            boolean isOwner = "OWNER".equalsIgnoreCase(myRole);
            boolean isManager = isOwner || "ADMIN".equalsIgnoreCase(myRole);
            List<String[]> members = db.teamMembers(teamId);
            teamMemberCache.put(id, members);

            Object inv = inventory(TEAM_MEMBERS, 54);
            for (int i = 45; i < 54; i++) item(inv, i, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
            for (int i = 0; i < members.size() && i < 45; i++) {
                String[] m = members.get(i);
                UUID mid = UUID.fromString(m[0]);
                boolean online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", mid) != null;
                List<String> lore = new ArrayList<>();
                lore.add(formatTeamRole(m[2]) + " §8• " + (online ? "§aOnline" : "§7Offline"));
                if (!mid.equals(id)) {
                    if (isOwner) lore.add("§8Trái: Role • Phải: Kick");
                    else if (isManager && "MEMBER".equalsIgnoreCase(m[2])) lore.add("§cPhải: Kick");
                }
                item(inv, i, "PLAYER_HEAD", (online ? "§a" : "§7") + m[1], lore);
            }
            item(inv, 45, "ARROW", "§eQuay lại", List.of());
            item(inv, 49, "PAPER", "§b" + team[1] + " §7(" + members.size() + ")", List.of());
            item(inv, 53, "BARRIER", "§cĐóng", List.of());
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông thể tải danh sách thành viên: " + e.getMessage());
        }
    }

    public void openTeamInviteGui(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { openTeamEmpty(player); return; }
            String myRole = db.teamMemberRole(id);
            if (!"OWNER".equalsIgnoreCase(myRole) && !"ADMIN".equalsIgnoreCase(myRole)) {
                tell(player, "§cChỉ Owner hoặc Admin team mới được mời thành viên.");
                return;
            }
            List<UUID> candidates = new ArrayList<>();
            Object inv = inventory(TEAM_INVITE, 54);
            for (int i = 45; i < 54; i++) item(inv, i, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            int slot = 0;
            if (raw instanceof Collection<?> players) {
                for (Object other : players) {
                    if (slot >= 45) break;
                    UUID oid = uuid(other);
                    if (oid.equals(id)) continue;
                    if (!Boolean.TRUE.equals(Reflect.call(plugin, "isPlayerAuthenticated", oid))) continue;
                    if (db.playerTeamId(oid) > 0) continue;
                    String oName = String.valueOf(Reflect.call(other, "getName"));
                    candidates.add(oid);
                    item(inv, slot++, "PLAYER_HEAD", "§a" + oName, List.of("§7Click để mời"));
                }
            }
            teamInviteCandidates.put(id, candidates);
            if (candidates.isEmpty()) {
                item(inv, 22, "PAPER", "§7Không có ai trống", List.of());
            }
            item(inv, 45, "ARROW", "§eQuay lại", List.of());
            item(inv, 49, "LIME_DYE", "§aMời Online", List.of());
            item(inv, 53, "BARRIER", "§cĐóng", List.of());
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông thể mở bảng mời người chơi: " + e.getMessage());
        }
    }

    public void openTeamList(Object player) {
        try {
            List<String[]> teams = db.listTeams(45);
            Object inv = inventory(TEAM_LIST, 54);
            for (int i = 45; i < 54; i++) item(inv, i, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
            if (teams.isEmpty()) {
                item(inv, 22, "PAPER", "§7Chưa có team nào", List.of());
            } else {
                for (int i = 0; i < teams.size() && i < 45; i++) {
                    String[] t = teams.get(i);
                    item(inv, i, "SHIELD", "§b§l" + t[1] + " §7[" + t[2] + "]", List.of("§f" + t[3] + " §8• §a" + t[4] + " TV"));
                }
            }
            item(inv, 45, "ARROW", "§eQuay lại", List.of());
            item(inv, 49, "BOOK", "§bTeams §7(" + teams.size() + ")", List.of());
            item(inv, 53, "BARRIER", "§cĐóng", List.of());
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông thể tải danh sách team: " + e.getMessage());
        }
    }

    private String formatTeamRole(String role) {
        if ("OWNER".equalsIgnoreCase(role)) return "§6Owner";
        if ("ADMIN".equalsIgnoreCase(role)) return "§bAdmin";
        return "§7Member";
    }

    private void handleTeamGuiClick(Object event, Object player, String title, int slot) {
        try {
            UUID id = uuid(player);
            String clickType = String.valueOf(Reflect.call(event, "getClick"));
            boolean rightClick = clickType.contains("RIGHT");
            boolean shiftClick = clickType.contains("SHIFT");
            if (title.equals(TEAM_EMPTY)) {
                if (slot == 11) {
                    Reflect.call(player, "closeInventory");
                    Reflect.call(plugin, "beginTeamCreateDraft", player);
                } else if (slot == 13) {
                    if (rightClick) Reflect.call(plugin, "teamDenyInvite", player);
                    else Reflect.call(plugin, "teamAcceptInvite", player);
                    openTeamMenu(player);
                } else if (slot == 15) {
                    openTeamList(player);
                } else if (slot == 22) {
                    Reflect.call(player, "closeInventory");
                }
                return;
            }
            if (title.equals(TEAM_MEMBERS)) {
                if (slot == 45) { openTeamMenu(player); return; }
                if (slot == 53) { Reflect.call(player, "closeInventory"); return; }
                if (slot >= 0 && slot < 45) {
                    List<String[]> members = teamMemberCache.getOrDefault(id, List.of());
                    if (slot >= members.size()) return;
                    String[] m = members.get(slot);
                    UUID targetId = UUID.fromString(m[0]);
                    if (targetId.equals(id)) return;
                    if (rightClick) {
                        Reflect.call(plugin, "teamKickByUuid", player, targetId, m[1]);
                    } else {
                        Reflect.call(plugin, "teamToggleMemberRole", player, targetId, m[1]);
                    }
                    openTeamMembers(player);
                }
                return;
            }
            if (title.equals(TEAM_INVITE)) {
                if (slot == 45) { openTeamMenu(player); return; }
                if (slot == 53) { Reflect.call(player, "closeInventory"); return; }
                if (slot >= 0 && slot < 45) {
                    List<UUID> cands = teamInviteCandidates.getOrDefault(id, List.of());
                    if (slot >= cands.size()) return;
                    Object target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", cands.get(slot));
                    if (target != null) Reflect.call(plugin, "teamInviteTarget", player, target);
                    openTeamInviteGui(player);
                }
                return;
            }
            if (title.equals(TEAM_LIST)) {
                if (slot == 45) openTeamMenu(player);
                else if (slot == 53) Reflect.call(player, "closeInventory");
                return;
            }
            if (title.startsWith(TEAM_MAIN_PREFIX)) {
                if (slot == 10) openTeamMembers(player);
                else if (slot == 11) openTeamInviteGui(player);
                else if (slot == 12) {
                    if (rightClick) {
                        Reflect.call(plugin, "teamSetHome", player);
                        openTeamMenu(player);
                    } else {
                        Reflect.call(player, "closeInventory");
                        Reflect.call(plugin, "teamTeleportHome", player);
                    }
                } else if (slot == 13) {
                    Reflect.call(plugin, "teamToggleChat", player);
                    openTeamMenu(player);
                } else if (slot == 14) {
                    Reflect.call(plugin, "teamTogglePvp", player);
                    openTeamMenu(player);
                } else if (slot == 15) {
                    openTeamList(player);
                } else if (slot == 16) {
                    String role = db.teamMemberRole(id);
                    if ("OWNER".equalsIgnoreCase(role)) {
                        if (!shiftClick) {
                            tell(player, "§cHãy giữ §eShift + Click §cvào nút TNT để xác nhận giải tán team!");
                        } else {
                            Reflect.call(plugin, "teamDisband", player);
                            openTeamMenu(player);
                        }
                    } else {
                        Reflect.call(plugin, "teamLeave", player);
                        openTeamMenu(player);
                    }
                } else if (slot == 22) {
                    Reflect.call(player, "closeInventory");
                }
            }
        } catch (Exception e) {
            tell(player, "§cLỗi xử lý Team GUI: " + e.getMessage());
        }
    }

    public void openUtility(Object player) {
        Object inv = inventory(UTILITY, 27);
        item(inv, 10, "HEART_OF_THE_SEA", "§c§lLifeSteal", List.of(life.enabled() ? "§a● ON" : "§c● OFF"));
        if (hasStaff(player)) item(inv, 11, "ENDER_CHEST", "§5§lEnder Chest", List.of("§754 ô"));
        item(inv, 12, "WRITABLE_BOOK", "§d§lCode", List.of("§7/redeem"));
        item(inv, 13, "COMPARATOR", "§b§lSettings", List.of("§7/setting"));
        item(inv, 14, "WHITE_BED", "§a§lHomes", List.of("§7/homes"));
        item(inv, 15, "SHIELD", "§b§lTeam", List.of("§7/team"));
        item(inv, 16, "CHEST", "§e§lDaily", List.of("§7/daily"));
        item(inv, 18, "CLOCK", "§b§lPlayReward", List.of());
        item(inv, 20, "AMETHYST_SHARD", "§d§lShards", List.of("§d" + MoneyFormat.compact(shardBalance(player))));
        item(inv, 22, "ARROW", "§eQuay lại", List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    /** Shard leaderboard is GUI-only so shard balances are not printed into chat. */
    public void openShardTop(Object player) {
        Object inv = inventory(SHARD_TOP, 27);
        try {
            List<String[]> rows = db.shardTop(10);
            for (int i = 0; i < rows.size() && i < 10; i++) {
                String[] row = rows.get(i);
                String rank = switch (i) { case 0 -> "§6#1"; case 1 -> "§f#2"; case 2 -> "§c#3"; default -> "§e#" + (i + 1); };
                item(inv, 9 + i, i == 0 ? "AMETHYST_SHARD" : "PRISMARINE_SHARD",
                        rank + " §f" + row[2], List.of("§d" + MoneyFormat.compact(Long.parseLong(row[1])) + " Shard"));
            }
        } catch (Exception ignored) {
            item(inv, 13, "BARRIER", "§cLỗi tải dữ liệu", List.of());
        }
        item(inv, 22, "ARROW", "§eQuay lại", List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    public void openLife(Object player) {
        Object inv = inventory(LIFE, 27);
        UUID id = uuid(player);
        item(inv, 4, life.enabled() ? "LIME_DYE" : "GRAY_DYE", life.enabled() ? "§a§lON" : "§c§lOFF",
                List.of("§7Còn lại: §f" + life.remainingSeconds() + "s"));
        item(inv, 11, "REDSTONE", "§c§lTim Của Bạn", List.of("§c" + life.hearts(id) + "❤"));
        item(inv, 13, "GOLD_INGOT", "§6§lTop Tim", topHeartLore());
        item(inv, 15, "BOOK", "§e§lLuật", List.of("§7Hạ người chơi để lấy tim"));
        item(inv, 22, "GOLDEN_APPLE", "§6§lHeart Shop", List.of());
        if (hasAdmin(player)) item(inv, 26, "COMMAND_BLOCK", "§c§lBật / Tắt", List.of());
        open(player, inv);
    }

    /** Ultra-clean minimalist DonutSMP /shop (27-slot empty layout, minimal text). */
    public void openShop(Object player) {
        Object inv = inventory(SHOP, 27);
        item(inv, 11, "END_STONE", "§5§lEND", List.of());
        item(inv, 12, "NETHERRACK", "§c§lNETHER", List.of());
        item(inv, 13, "TOTEM_OF_UNDYING", "§6§lGEAR", List.of());
        item(inv, 14, "COOKED_BEEF", "§a§lFOOD", List.of());
        item(inv, 15, "AMETHYST_SHARD", "§d§lSHARDS", List.of("§d" + MoneyFormat.compact(shardBalance(player)) + " Shard"));
        open(player, inv);
    }

    /** Sleek /setting GUI (9 symmetrical toggles including Night Vision in the center). */
    public void openSettings(Object player) {
        UUID id = uuid(player);
        Object inv = inventory(SETTINGS, 45);
        for (int s = 36; s < 45; s++) item(inv, s, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
        int radius = Math.max(64, Math.min(128, configInt("settings.mob-spawn-radius", 128)));
        item(inv, 4, "COMPARATOR", "§b§lSETTINGS", List.of());

        boolean mobSpawn = settingEnabled(id, "mob_spawn");
        boolean tpa = settingEnabled(id, "tpa");
        boolean pay = settingEnabled(id, "pay");
        boolean sb = settingEnabled(id, "scoreboard");
        boolean nightVision = settingEnabled(id, "night_vision");
        boolean chat = settingEnabled(id, "global_chat");
        boolean joinQuit = settingEnabled(id, "join_quit");
        boolean deathCoords = settingEnabled(id, "death_coords");
        boolean sounds = settingEnabled(id, "sounds");

        renderSettingPair(inv, 9, 18, "ZOMBIE_HEAD", "§cMob Spawn", mobSpawn, List.of("§7" + radius + " block"));
        renderSettingPair(inv, 10, 19, "ENDER_PEARL", "§bTPA", tpa, List.of());
        renderSettingPair(inv, 11, 20, "GOLD_INGOT", "§6Pay", pay, List.of());
        renderSettingPair(inv, 12, 21, "PAINTING", "§eScoreboard", sb, List.of());
        renderSettingPair(inv, 13, 22, "GOLDEN_CARROT", "§eNight Vision", nightVision, List.of());
        renderSettingPair(inv, 14, 23, "PAPER", "§fGlobal Chat", chat, List.of());
        renderSettingPair(inv, 15, 24, "OAK_SIGN", "§3Join / Quit", joinQuit, List.of());
        renderSettingPair(inv, 16, 25, "COMPASS", "§aDeath Coords", deathCoords, List.of());
        renderSettingPair(inv, 17, 26, "NOTE_BLOCK", "§dSounds", sounds, List.of());

        item(inv, 36, "BUCKET", "§eMặc định", List.of());
        item(inv, 40, "ARROW", "§eQuay lại", List.of());
        item(inv, 44, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    private void renderSettingPair(Object inv, int iconSlot, int dyeSlot, String material, String title, boolean enabled, List<String> desc) {
        List<String> iconLore = new ArrayList<>(desc);
        iconLore.add(enabled ? "§a● ON" : "§c● OFF");
        item(inv, iconSlot, material, title, iconLore);
        item(inv, dyeSlot, enabled ? "LIME_DYE" : "GRAY_DYE", enabled ? "§a§lON" : "§c§lOFF", List.of());
    }

    private void handleSettingsClick(Object player, int slot) {
        String key = switch (slot) {
            case 9, 18 -> "mob_spawn";
            case 10, 19 -> "tpa";
            case 11, 20 -> "pay";
            case 12, 21 -> "scoreboard";
            case 13, 22 -> "night_vision";
            case 14, 23 -> "global_chat";
            case 15, 24 -> "join_quit";
            case 16, 25 -> "death_coords";
            case 17, 26 -> "sounds";
            default -> null;
        };
        if (key != null) {
            try { Reflect.call(plugin, "togglePlayerSetting", player, key); } catch (Exception ignored) { }
            openSettings(player);
            return;
        }
        if (slot == 36) {
            try { Reflect.call(plugin, "resetPlayerSettings", player); } catch (Exception ignored) { }
            openSettings(player);
        } else if (slot == 40) {
            openMain(player);
        } else if (slot == 44) {
            Reflect.call(player, "closeInventory");
        }
    }

    private boolean settingEnabled(UUID id, String key) {
        try { return Boolean.TRUE.equals(Reflect.call(plugin, "isPlayerSettingEnabled", id, key)); }
        catch (Exception e) { return true; }
    }



    /** /sethome opens this selector. Clicking an existing slot overwrites that home at the current position;
     * clicking an empty slot creates the next available home name within the player's rank limit. */
    public void openSetHome(Object player) { openHomeMenu(player, true); }

    /** /home and /homes open the saved-home selector. Left click teleports; right click deletes. */
    public void openHomeSelector(Object player) { openHomeMenu(player, false); }

    private void openHomeMenu(Object player, boolean setMode) {
        UUID id = uuid(player);
        try {
            List<String> names = db.homeNames(id);
            homeMenuNames.put(id, new ArrayList<>(names));
            homeSetMode.put(id, setMode);
            Object inv = inventory(setMode ? HOME_SET : HOME_SELECT, 54);
            for (int s = 45; s < 54; s++) item(inv, s, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
            String rank = safeRank(player);
            int limit = Math.max(1, db.homeLimit(rank));
            for (int slot = 0; slot < 45; slot++) {
                if (slot < names.size()) {
                    String home = names.get(slot);
                    item(inv, slot, setMode ? "WRITABLE_BOOK" : "RED_BED", "§a§l" + home,
                            setMode ? List.of("§7Click: lưu đè") : List.of("§8Trái: TP • Phải: Xóa"));
                } else if (setMode && names.size() < limit && slot == names.size()) {
                    item(inv, slot, "LIME_BED", "§a§l+ " + nextHomeName(names), List.of("§7Click để đặt"));
                }
            }
            item(inv, 45, setMode ? "ARROW" : "LIME_BED", setMode ? "§eQuay lại" : "§a§lĐặt Home", List.of());
            item(inv, 49, "ENDER_CHEST", "§bHomes §7" + names.size() + "/" + limit, List.of());
            item(inv, 53, "BARRIER", "§cĐóng", List.of());
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông tải được danh sách home: " + e.getMessage());
        }
    }

    private String nextHomeName(List<String> names) {
        if (!names.contains("home")) return "home";
        for (int i = 2; i <= 50; i++) if (!names.contains("home" + i)) return "home" + i;
        return "home";
    }

    private boolean handleHomeMenu(Object event, Object player, String title, int slot) {
        try {
            UUID id = uuid(player);
            boolean setMode = title.equals(HOME_SET);
            List<String> names = homeMenuNames.getOrDefault(id, List.of());
            if (slot >= 0 && slot < 45) {
                if (setMode) {
                    if (slot >= names.size() && slot != names.size()) return true;
                    String home = slot < names.size() ? names.get(slot) : nextHomeName(names);
                    int limit = Math.max(1, db.homeLimit(db.rank(id)));
                    if (slot >= names.size() && names.size() >= limit) {
                        tell(player, "§cRank của bạn đã đạt giới hạn " + limit + " home."); return true;
                    }
                    saveHomeAtCurrent(player, home);
                    openSetHome(player);
                } else if (slot < names.size()) {
                    String home = names.get(slot);
                    Object click = Reflect.call(event, "getClick");
                    boolean rightClick = click != null && String.valueOf(click).contains("RIGHT");
                    if (rightClick) {
                        openHomeDeleteConfirm(player, home);
                    } else {
                        String world = db.homeWorld(id, home); double[] pos = db.home(id, home);
                        if (world == null || pos == null) { tell(player, "§cHome không còn tồn tại."); openHomeSelector(player); return true; }
                        Object targetWorld = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", world);
                        if (targetWorld == null) { tell(player, "§cWorld của home chưa được tải."); return true; }
                        Object location = Reflect.construct("org.bukkit.Location", targetWorld, pos[0], pos[1], pos[2], (float) pos[3], (float) pos[4]);
                        Reflect.call(player, "teleport", location);
                        tell(player, "§aĐã dịch chuyển tới home §e" + home + "§a.");
                        Reflect.call(player, "closeInventory");
                    }
                }
                return true;
            }
            if (slot == 45) {
                if (setMode) openHomeSelector(player); else openSetHome(player);
            } else if (slot == 49) {
                tell(player, "§e/sethome <tên> §7vẫn có thể dùng để lưu home với tên tùy chọn.");
            } else if (slot == 53) Reflect.call(player, "closeInventory");
            return true;
        } catch (Exception e) {
            tell(player, "§cKhông thể xử lý home: " + e.getMessage()); return true;
        }
    }

    public void openHomeDeleteConfirm(Object player, String homeName) {
        try {
            if (homeName == null || homeName.isBlank()) { openHomeSelector(player); return; }
            UUID id = uuid(player);
            String world = db.homeWorld(id, homeName);
            double[] pos = db.home(id, homeName);
            if (world == null || pos == null) {
                tell(player, "§cKhông tìm thấy home §e" + homeName + "§c.");
                return;
            }
            pendingHomeDeletes.put(id, homeName);
            Object inv = inventory(HOME_DELETE_CONFIRM, 27);
            item(inv, 11, "RED_CONCRETE", "§c§lXác Nhận Xóa", List.of("§7Xóa vĩnh viễn home §f" + homeName));
            item(inv, 13, "RED_BED", "§e§l" + homeName, List.of(
                    "§7World: §f" + world,
                    "§7Tọa độ: §f" + (int) Math.floor(pos[0]) + ", " + (int) Math.floor(pos[1]) + ", " + (int) Math.floor(pos[2])));
            item(inv, 15, "LIME_CONCRETE", "§a§lHủy", List.of("§7Quay lại danh sách Homes"));
            open(player, inv);
        } catch (Exception e) {
            tell(player, "§cKhông thể mở xác nhận xóa home: " + e.getMessage());
        }
    }

    private void handleHomeDeleteConfirm(Object player, int slot) {
        UUID id = uuid(player);
        String homeName = pendingHomeDeletes.get(id);
        if (slot == 11) {
            pendingHomeDeletes.remove(id);
            if (homeName == null) { openHomeSelector(player); return; }
            try {
                boolean deleted = db.deleteHome(id, homeName);
                tell(player, deleted ? "§aĐã xóa home §e" + homeName + "§a." : "§cHome không còn tồn tại.");
                try { Reflect.call(plugin, "playUiSound", player, "ui.button.click"); } catch (Exception ignored) { }
            } catch (Exception e) {
                tell(player, "§cKhông thể xóa home: " + e.getMessage());
            }
            openHomeSelector(player);
        } else if (slot == 15) {
            pendingHomeDeletes.remove(id);
            openHomeSelector(player);
        }
    }

    private void saveHomeAtCurrent(Object player, String home) throws Exception {
        UUID id = uuid(player);
        int limit = Math.max(1, db.homeLimit(db.rank(id)));
        if (db.homeCount(id) >= limit && !db.homeNames(id).contains(home)) {
            tell(player, "§cRank của bạn chỉ được đặt tối đa " + limit + " home."); return;
        }
        Object loc = Reflect.call(player, "getLocation"); Object world = Reflect.call(loc, "getWorld");
        db.saveHome(id, home, String.valueOf(Reflect.call(world, "getName")),
                ((Number) Reflect.call(loc, "getX")).doubleValue(), ((Number) Reflect.call(loc, "getY")).doubleValue(),
                ((Number) Reflect.call(loc, "getZ")).doubleValue(), ((Number) Reflect.call(loc, "getYaw")).floatValue(),
                ((Number) Reflect.call(loc, "getPitch")).floatValue());
        tell(player, "§aĐã lưu home §e" + home + "§a.");
    }

    public void openSell(Object player) {
        Object inv = inventory(SELL, 54);
        for (int slot = 45; slot < 54; slot++) item(inv, slot, "BLACK_STAINED_GLASS_PANE", "§r", List.of());
        item(inv, 45, "ARROW", "§eShop", List.of());
        item(inv, 49, "EMERALD", "§a§lSELL ALL", List.of("§a$0"));
        item(inv, 53, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    private record SellEval(long totalValue, int soldCount, boolean containerWithItems, boolean hasUnsellableInside) {}

    private boolean isShulkerMaterial(String mat) {
        return mat != null && (mat.equals("SHULKER_BOX") || mat.endsWith("_SHULKER_BOX"));
    }

    private boolean isBundleMaterial(String mat) {
        return mat != null && (mat.equals("BUNDLE") || mat.endsWith("_BUNDLE"));
    }

    private long safeAdd(long a, long b) {
        long limit = Long.MAX_VALUE / 4;
        if (a >= limit || b >= limit) return limit;
        long sum = a + b;
        return sum < 0 || sum > limit ? limit : sum;
    }

    private long safeMul(long a, long b) {
        if (a <= 0 || b <= 0) return 0L;
        long limit = Long.MAX_VALUE / 4;
        if (a > limit / b) return limit;
        return a * b;
    }

    /** Evaluates an item stack including any sellable items stored inside Shulker Boxes or Bundles. */
    private SellEval evaluateSellStack(Object stack, int depth) {
        if (stack == null || depth > 4) return new SellEval(0L, 0, false, false);
        try {
            String mat = String.valueOf(Reflect.call(stack, "getType"));
            if ("AIR".equals(mat)) return new SellEval(0L, 0, false, false);
            int amount = Math.max(0, ((Number) Reflect.call(stack, "getAmount")).intValue());
            if (amount <= 0) return new SellEval(0L, 0, false, false);

            boolean customMeta = hasCustomMeta(stack);
            if (isShulkerMaterial(mat)) {
                Object meta = Reflect.call(stack, "getItemMeta");
                if (meta != null && Reflect.type("org.bukkit.inventory.meta.BlockStateMeta").isInstance(meta)) {
                    Object state = Reflect.call(meta, "getBlockState");
                    if (state != null && Reflect.type("org.bukkit.block.ShulkerBox").isInstance(state)) {
                        Object boxInv = Reflect.call(state, "getInventory");
                        Object contents = Reflect.call(boxInv, "getContents");
                        int len = Array.getLength(contents);
                        long insideVal = 0L;
                        int insideCount = 0;
                        boolean anyInside = false;
                        boolean anyUnsellable = false;
                        for (int i = 0; i < len; i++) {
                            Object inner = Array.get(contents, i);
                            if (inner == null || "AIR".equals(String.valueOf(Reflect.call(inner, "getType")))) continue;
                            anyInside = true;
                            SellEval sub = evaluateSellStack(inner, depth + 1);
                            if (sub.totalValue() > 0L) {
                                insideVal = safeAdd(insideVal, sub.totalValue());
                                insideCount += sub.soldCount();
                            }
                            if (sub.totalValue() <= 0L || sub.hasUnsellableInside()) {
                                anyUnsellable = true;
                            }
                        }
                        long shellUnit = customMeta ? 0L : sellPrice(mat);
                        // If shulker has custom name/lore OR contains unsellable/special items, keep the shulker shell safe and only sell valid items inside!
                        if (customMeta || anyUnsellable) {
                            return new SellEval(safeMul(insideVal, amount), insideCount * amount, anyInside, true);
                        }
                        long total = safeAdd(safeMul(shellUnit, amount), safeMul(insideVal, amount));
                        int count = (shellUnit > 0L ? amount : 0) + insideCount * amount;
                        return new SellEval(total, count, anyInside, false);
                    }
                }
            }

            if (isBundleMaterial(mat)) {
                Object meta = Reflect.call(stack, "getItemMeta");
                if (meta != null && Reflect.type("org.bukkit.inventory.meta.BundleMeta").isInstance(meta)) {
                    Object rawItems = Reflect.call(meta, "getItems");
                    long insideVal = 0L;
                    int insideCount = 0;
                    boolean anyInside = false;
                    boolean anyUnsellable = false;
                    if (rawItems instanceof List<?> list) {
                        for (Object inner : list) {
                            if (inner == null || "AIR".equals(String.valueOf(Reflect.call(inner, "getType")))) continue;
                            anyInside = true;
                            SellEval sub = evaluateSellStack(inner, depth + 1);
                            if (sub.totalValue() > 0L) {
                                insideVal = safeAdd(insideVal, sub.totalValue());
                                insideCount += sub.soldCount();
                            }
                            if (sub.totalValue() <= 0L || sub.hasUnsellableInside()) {
                                anyUnsellable = true;
                            }
                        }
                    }
                    long shellUnit = customMeta ? 0L : sellPrice(mat);
                    if (customMeta || anyUnsellable) {
                        return new SellEval(safeMul(insideVal, amount), insideCount * amount, anyInside, true);
                    }
                    long total = safeAdd(safeMul(shellUnit, amount), safeMul(insideVal, amount));
                    int count = (shellUnit > 0L ? amount : 0) + insideCount * amount;
                    return new SellEval(total, count, anyInside, false);
                }
            }

            if (customMeta) return new SellEval(0L, 0, false, true);
            long unit = sellPrice(mat);
            if (unit <= 0L) return new SellEval(0L, 0, false, true);
            return new SellEval(safeMul(unit, amount), amount, false, false);
        } catch (Exception e) {
            return new SellEval(0L, 0, false, true);
        }
    }

    /**
     * Mutates a Shulker Box or Bundle clone to strip out all sellable items inside, leaving only unsellable/special items intact.
     */
    private Object stripSoldContentsFromContainer(Object stack, int depth) {
        if (stack == null || depth > 4) return stack;
        try {
            Object clone = Reflect.call(stack, "clone");
            String mat = String.valueOf(Reflect.call(clone, "getType"));
            if (isShulkerMaterial(mat)) {
                Object meta = Reflect.call(clone, "getItemMeta");
                if (meta != null && Reflect.type("org.bukkit.inventory.meta.BlockStateMeta").isInstance(meta)) {
                    Object state = Reflect.call(meta, "getBlockState");
                    if (state != null && Reflect.type("org.bukkit.block.ShulkerBox").isInstance(state)) {
                        Object boxInv = Reflect.call(state, "getInventory");
                        int size = ((Number) Reflect.call(boxInv, "getSize")).intValue();
                        for (int i = 0; i < size; i++) {
                            Object inner = Reflect.call(boxInv, "getItem", i);
                            if (inner == null || "AIR".equals(String.valueOf(Reflect.call(inner, "getType")))) continue;
                            SellEval sub = evaluateSellStack(inner, depth + 1);
                            if (sub.totalValue() > 0L) {
                                if (sub.hasUnsellableInside()) {
                                    Reflect.call(boxInv, "setItem", i, stripSoldContentsFromContainer(inner, depth + 1));
                                } else {
                                    Reflect.call(boxInv, "setItem", i, airItem());
                                }
                            }
                        }
                        Reflect.call(meta, "setBlockState", state);
                        Reflect.call(clone, "setItemMeta", meta);
                        stripSellPreviewLore(clone);
                        applySellUnitLore(clone);
                        return clone;
                    }
                }
            }
            if (isBundleMaterial(mat)) {
                Object meta = Reflect.call(clone, "getItemMeta");
                if (meta != null && Reflect.type("org.bukkit.inventory.meta.BundleMeta").isInstance(meta)) {
                    Object rawItems = Reflect.call(meta, "getItems");
                    List<Object> kept = new ArrayList<>();
                    if (rawItems instanceof List<?> list) {
                        for (Object inner : list) {
                            if (inner == null || "AIR".equals(String.valueOf(Reflect.call(inner, "getType")))) continue;
                            SellEval sub = evaluateSellStack(inner, depth + 1);
                            if (sub.totalValue() <= 0L) {
                                kept.add(inner);
                            } else if (sub.hasUnsellableInside()) {
                                kept.add(stripSoldContentsFromContainer(inner, depth + 1));
                            }
                        }
                    }
                    Reflect.call(meta, "setItems", kept);
                    Reflect.call(clone, "setItemMeta", meta);
                    stripSellPreviewLore(clone);
                    applySellUnitLore(clone);
                    return clone;
                }
            }
            return clone;
        } catch (Exception e) {
            return stack;
        }
    }

    /** Public /sell hand processor supporting normal items, Shulker Boxes, and Bundles safely. */
    public void sellHandStack(Object player) {
        try {
            Object inv = Reflect.call(player, "getInventory");
            Object item = Reflect.call(inv, "getItemInMainHand");
            if (item == null || "AIR".equals(String.valueOf(Reflect.call(item, "getType")))) {
                tell(player, "§cBạn cần cầm vật phẩm muốn bán.");
                return;
            }
            SellEval eval = evaluateSellStack(item, 0);
            if (eval.totalValue() <= 0L || eval.soldCount() <= 0) {
                tell(player, "§cVật phẩm này không bán được.");
                return;
            }
            Object original = Reflect.call(item, "clone");
            Object replacement = eval.hasUnsellableInside() ? stripSoldContentsFromContainer(item, 0) : airItem();
            Reflect.call(inv, "setItemInMainHand", replacement);
            try {
                economy.deposit(uuid(player), eval.totalValue(), "SELL_HAND");
            } catch (Exception txFail) {
                Reflect.call(inv, "setItemInMainHand", original);
                tell(player, "§cKhông thể hoàn tất bán đồ; vật phẩm đã được giữ lại.");
                return;
            }
            try { Reflect.call(plugin, "playUiSound", player, "entity.experience_orb.pickup"); } catch (Exception ignored) { }
            if (eval.hasUnsellableInside()) {
                tell(player, "§aĐã bán §e" + eval.soldCount() + " §avật phẩm bên trong nhận §6$" + MoneyFormat.compact(eval.totalValue()) + "§a. §7(Giữ lại vỏ & đồ đặc biệt.)");
            } else if (eval.containerWithItems()) {
                tell(player, "§aĐã bán Shulker/Bundle cùng §e" + eval.soldCount() + " §amón nhận §6$" + MoneyFormat.compact(eval.totalValue()) + "§a.");
            } else {
                tell(player, "§aĐã bán " + eval.soldCount() + "x " + String.valueOf(Reflect.call(original, "getType")) + " nhận §6$" + MoneyFormat.compact(eval.totalValue()) + "§a.");
            }
        } catch (Exception e) {
            tell(player, "§cKhông thể bán vật phẩm: " + e.getMessage());
        }
    }

    private boolean handleSellClick(Object event, Object player, int slot) {
        try {
            Object view = Reflect.call(event, "getView");
            Object top = Reflect.call(view, "getTopInventory");
            String clickType = String.valueOf(Reflect.call(event, "getClick"));
            if (slot >= 0 && slot < 45) {
                Object current = Reflect.call(event, "getCurrentItem");
                if (current != null && !"AIR".equals(String.valueOf(Reflect.call(current, "getType")))) {
                    applySellUnitLore(current);
                }
                Reflect.call(event, "setCancelled", false);
                scheduleSellGuiRefresh(player, top);
                return true;
            }
            if (slot >= 54) {
                if (clickType.contains("DOUBLE")) {
                    Reflect.call(event, "setCancelled", true);
                    return true;
                }
                Reflect.call(event, "setCancelled", false);
                scheduleSellGuiRefresh(player, top);
                return true;
            }
            Reflect.call(event, "setCancelled", true);
            if (slot == 45) openShop(player);
            else if (slot == 49) sellDepositedItems(player, top);
            else if (slot == 53) Reflect.call(player, "closeInventory");
            return true;
        } catch (Exception ex) { tell(player, "§cKhông thể xử lý Sell GUI: " + ex.getMessage()); return true; }
    }

    private void scheduleSellGuiRefresh(Object player, Object top) {
        Reflect.scheduleLater(plugin, () -> {
            try {
                if (player == null || !Boolean.TRUE.equals(Reflect.call(player, "isOnline"))) return;
                Object view = Reflect.call(player, "getOpenInventory");
                if (view == null || !SELL.equals(String.valueOf(Reflect.call(view, "getTitle")))) return;
                refreshSellGui(top);
                tagPlayerInventorySellLore(player);
            } catch (Exception ignored) { }
        }, 1L);
    }

    private void refreshSellGui(Object top) {
        long total = 0L;
        int totalItems = 0;
        for (int slot = 0; slot < 45; slot++) {
            Object stack = Reflect.call(top, "getItem", slot);
            if (stack == null || "AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) continue;
            SellEval eval = evaluateSellStack(stack, 0);
            if (eval.totalValue() <= 0L) continue;
            total = safeAdd(total, eval.totalValue());
            totalItems += eval.soldCount();
            applySellPreviewLore(stack, eval);
        }
        item(top, 49, "EMERALD", "§a§lSELL ALL", List.of(
                "§a$" + MoneyFormat.compact(total) + " §8(" + totalItems + "x)"));
    }

    /** Tags a regular item (or Shulker/Bundle with contents) with its sell price lore so items outside /sell show price AND stack seamlessly. */
    public void applySellUnitLore(Object stack) {
        if (stack == null) return;
        try {
            String mat = String.valueOf(Reflect.call(stack, "getType"));
            if ("AIR".equals(mat)) return;
            if (hasCustomMeta(stack)) return;
            String line;
            if (isShulkerMaterial(mat) || isBundleMaterial(mat)) {
                SellEval eval = evaluateSellStack(stack, 0);
                if (eval.totalValue() <= 0L) {
                    stripSellPreviewLore(stack);
                    return;
                }
                line = SELL_LORE_PREFIX + MoneyFormat.compact(eval.totalValue())
                        + (eval.containerWithItems() ? " §8(" + eval.soldCount() + "x)" : "");
            } else {
                long unit = universalSellPrice(mat);
                if (unit <= 0L) return;
                line = SELL_LORE_PREFIX + MoneyFormat.compact(unit);
            }
            Object meta = Reflect.call(stack, "getItemMeta");
            if (meta == null) return;
            if (Boolean.TRUE.equals(Reflect.call(meta, "hasLore"))) {
                Object raw = Reflect.call(meta, "getLore");
                if (raw instanceof List<?> list && list.size() == 1 && line.equals(String.valueOf(list.get(0)))) {
                    return;
                }
            }
            Reflect.call(meta, "setLore", List.of(line));
            Reflect.call(stack, "setItemMeta", meta);
        } catch (Exception ignored) { }
    }

    /** Ensures all normal items in the player's own inventory carry the uniform unit sell-price lore. */
    /** Tags all normal sellable items inside any vanilla container or expanded Ender Chest. */
    public void tagInventorySellLore(Object inv, int maxSlots) {
        if (inv == null) return;
        try {
            Object contents = Reflect.call(inv, "getContents");
            int len = Math.min(Array.getLength(contents), maxSlots);
            for (int i = 0; i < len; i++) {
                Object stack = Array.get(contents, i);
                if (stack != null && !isLockedEnderPane(stack)) applySellUnitLore(stack);
            }
        } catch (Exception ignored) { }
    }

    public void tagPlayerInventorySellLore(Object player) {
        if (player == null) return;
        try {
            Object inv = Reflect.call(player, "getInventory");
            Object contents = Reflect.call(inv, "getContents");
            int len = Array.getLength(contents);
            for (int i = 0; i < len; i++) {
                Object stack = Array.get(contents, i);
                if (stack != null) applySellUnitLore(stack);
            }
        } catch (Exception ignored) { }
    }

    private void applySellPreviewLore(Object stack, SellEval eval) {
        try {
            if (hasCustomMeta(stack)) return;
            String line = SELL_LORE_PREFIX + MoneyFormat.compact(eval.totalValue())
                    + (eval.containerWithItems()
                        ? (eval.hasUnsellableInside() ? " §8(Chỉ bán đồ bên trong)" : " §8(Gồm " + eval.soldCount() + "x)")
                        : "");
            Object meta = Reflect.call(stack, "getItemMeta");
            if (meta == null) return;
            if (Boolean.TRUE.equals(Reflect.call(meta, "hasLore"))) {
                Object raw = Reflect.call(meta, "getLore");
                if (raw instanceof List<?> list && list.size() == 1 && line.equals(String.valueOf(list.get(0)))) return;
            }
            Reflect.call(meta, "setLore", List.of(line));
            Reflect.call(stack, "setItemMeta", meta);
        } catch (Exception ignored) { }
    }

    private void stripSellPreviewLore(Object stack) {
        if (stack == null) return;
        try {
            Object meta = Reflect.call(stack, "getItemMeta");
            if (meta == null || !Boolean.TRUE.equals(Reflect.call(meta, "hasLore"))) return;
            Object raw = Reflect.call(meta, "getLore");
            if (!(raw instanceof List<?> list) || list.isEmpty()) return;
            boolean changed = false;
            List<String> cleaned = new ArrayList<>();
            for (Object line : list) {
                String s = String.valueOf(line);
                if (s.startsWith(SELL_LORE_PREFIX)) {
                    changed = true;
                } else {
                    cleaned.add(s);
                }
            }
            if (changed) {
                Reflect.call(meta, "setLore", cleaned.isEmpty() ? null : cleaned);
                Reflect.call(stack, "setItemMeta", meta);
            }
        } catch (Exception ignored) { }
    }

    public boolean handleDrag(Object event) {
        try {
            String title = String.valueOf(Reflect.call(Reflect.call(event, "getView"), "getTitle"));
            if (!isOurTitle(title)) return false;
            if (title.startsWith(ENDER_CHEST_PREFIX)) {
                UUID viewerId = uuid(Reflect.call(event, "getWhoClicked"));
                UUID ownerId = enderChestViewers.get(viewerId);
                int unlocked = ownerId == null ? 0 : enderChestUnlockedSlots.getOrDefault(ownerId, 54);
                Object rawSlots = Reflect.call(event, "getRawSlots");
                if (rawSlots instanceof Iterable<?> slots) {
                    for (Object raw : slots) {
                        int slot = ((Number) raw).intValue();
                        if (slot >= unlocked && slot < 54) { Reflect.call(event, "setCancelled", true); return true; }
                    }
                    Reflect.call(event, "setCancelled", false);
                    if (ownerId != null) scheduleSaveEnderChest(ownerId);
                    return true;
                }
                Reflect.call(event, "setCancelled", true);
                return true;
            }
            if (title.equals(HOME_SELECT) || title.equals(HOME_SET) || title.equals(HOME_DELETE_CONFIRM)) { Reflect.call(event, "setCancelled", true); return true; }
            if (!title.equals(SELL)) { Reflect.call(event, "setCancelled", true); return true; }
            Object rawSlots = Reflect.call(event, "getRawSlots");
            if (rawSlots instanceof Iterable<?> slots) {
                for (Object raw : slots) {
                    int slot = ((Number) raw).intValue();
                    if (slot >= 45 && slot < 54) { Reflect.call(event, "setCancelled", true); return true; }
                }
                Reflect.call(event, "setCancelled", false);
                Object view = Reflect.call(event, "getView");
                scheduleSellGuiRefresh(Reflect.call(event, "getWhoClicked"), Reflect.call(view, "getTopInventory"));
                return true;
            }
            Reflect.call(event, "setCancelled", true);
            return true;
        } catch (Exception ignored) { return false; }
    }

    public void handleClose(Object event) {
        try {
            Object view = Reflect.call(event, "getView");
            String title = String.valueOf(Reflect.call(view, "getTitle"));
            Object player = Reflect.call(event, "getPlayer");
            if (title.startsWith(ENDER_CHEST_PREFIX)) {
                handleEnderChestClose(player, Reflect.call(view, "getTopInventory"));
                return;
            }
            if (!SELL.equals(title)) return;
            Object top = Reflect.call(view, "getTopInventory");
            returnSellContents(player, top);
        } catch (Exception ex) { tell(Reflect.call(event, "getPlayer"), "§cKhông thể xử lý khi đóng GUI; hãy kiểm tra túi đồ."); }
    }

    public void cleanupPlayer(UUID id) {
        if (id == null) return;
        homeMenuNames.remove(id);
        homeSetMode.remove(id);
        pendingHomeDeletes.remove(id);
        shopSelections.remove(id);
        teamMemberCache.remove(id);
        teamInviteCandidates.remove(id);
        releaseEnderChestBlockAnimation(id);
        UUID ownerId = enderChestViewers.remove(id);
        if (ownerId != null) {
            Object inv = activeEnderChests.get(ownerId);
            if (inv != null) {
                try { db.saveEnderChestData(ownerId, serializeEnderChest(inv)); } catch (Exception ignored) { }
            }
            if (!enderChestViewers.containsValue(ownerId)) {
                activeEnderChests.remove(ownerId);
                enderChestUnlockedSlots.remove(ownerId);
            }
        }
    }

    // -------------------- Expanded 54-Slot Ender Chest (DonutSMP Style) --------------------
    public void openEnderChest(Object viewer, UUID ownerId, String ownerName, Object onlineOwner) {
        openEnderChest(viewer, ownerId, ownerName, onlineOwner, null);
    }

    public void openEnderChest(Object viewer, UUID ownerId, String ownerName, Object onlineOwner, Object clickedBlock) {
        try {
            UUID viewerId = uuid(viewer);
            releaseEnderChestBlockAnimation(viewerId);
            int unlocked = enderChestUnlockedCount(ownerId);
            Object inv = activeEnderChests.get(ownerId);
            if (inv == null) {
                inv = inventory(ENDER_CHEST_PREFIX + ownerName, 54);
                String saved = db.enderChestData(ownerId);
                if (saved == null) {
                    if (onlineOwner != null) {
                        Object vanilla = Reflect.call(onlineOwner, "getEnderChest");
                        if (vanilla != null) {
                            for (int i = 0; i < 27; i++) {
                                Object stack = Reflect.call(vanilla, "getItem", i);
                                if (stack != null && !"AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) {
                                    Reflect.call(inv, "setItem", i, Reflect.call(stack, "clone"));
                                    Reflect.call(vanilla, "setItem", i, airItem());
                                }
                            }
                        }
                    }
                    db.saveEnderChestData(ownerId, serializeEnderChest(inv));
                } else {
                    deserializeEnderChest(inv, saved);
                }
                applyEnderChestLocks(inv, unlocked);
                activeEnderChests.put(ownerId, inv);
            } else {
                applyEnderChestLocks(inv, unlocked);
            }
            enderChestUnlockedSlots.put(ownerId, unlocked);
            enderChestViewers.put(viewerId, ownerId);
            boolean animated = false;
            if (clickedBlock != null) {
                animated = acquireEnderChestBlockAnimation(viewerId, clickedBlock);
            }
            open(viewer, inv);
            tagInventorySellLore(inv, unlocked);
            if (!animated) {
                try { Reflect.call(plugin, "playUiSound", viewer, "block.ender_chest.open"); } catch (Exception ignored) { }
            }
        } catch (Exception e) {
            tell(viewer, "§cKhông thể mở Ender Chest mở rộng: " + e.getMessage());
        }
    }

    private String enderChestBlockKey(Object block) {
        try {
            Object loc = Reflect.call(block, "getLocation");
            String w = String.valueOf(Reflect.call(Reflect.call(loc, "getWorld"), "getName"));
            int x = ((Number) Reflect.call(loc, "getBlockX")).intValue();
            int y = ((Number) Reflect.call(loc, "getBlockY")).intValue();
            int z = ((Number) Reflect.call(loc, "getBlockZ")).intValue();
            return w + "|" + x + "|" + y + "|" + z;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean setEnderChestLid(Object block, boolean openLid) {
        if (block == null) return false;
        try {
            if (!"ENDER_CHEST".equals(String.valueOf(Reflect.call(block, "getType")))) return false;
            Object state = Reflect.call(block, "getState");
            if (state == null) return false;
            Reflect.call(state, openLid ? "open" : "close");
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean acquireEnderChestBlockAnimation(UUID viewerId, Object block) {
        String key = enderChestBlockKey(block);
        if (key == null) return false;
        enderChestOpenBlocks.put(viewerId, block);
        int count = enderChestBlockViewers.merge(key, 1, Integer::sum);
        if (count == 1) {
            return setEnderChestLid(block, true);
        }
        return true;
    }

    private boolean releaseEnderChestBlockAnimation(UUID viewerId) {
        Object block = enderChestOpenBlocks.remove(viewerId);
        if (block == null) return false;
        String key = enderChestBlockKey(block);
        if (key == null) return false;
        Integer remaining = enderChestBlockViewers.compute(key, (k, v) -> (v == null || v <= 1) ? null : v - 1);
        if (remaining == null) {
            return setEnderChestLid(block, false);
        }
        return true;
    }

    private void scheduleSaveEnderChest(UUID ownerId) {
        if (ownerId == null) return;
        Reflect.scheduleLater(plugin, () -> {
            Object inv = activeEnderChests.get(ownerId);
            if (inv == null) return;
            try {
                int unlocked = enderChestUnlockedSlots.getOrDefault(ownerId, 54);
                applyEnderChestLocks(inv, unlocked);
                db.saveEnderChestData(ownerId, serializeEnderChest(inv));
            } catch (Exception ignored) { }
        }, 1L);
    }

    private int enderChestUnlockedCount(UUID ownerId) {
        try {
            String rank = db.rank(ownerId);
            String key = switch (rank) {
                case "+" -> "plus";
                case "++" -> "double-plus";
                case "+++" -> "triple-plus";
                default -> rank.toLowerCase(Locale.ROOT);
            };
            int rows = configInt("enderchest.rows-by-rank." + key, 6);
            return Math.max(27, Math.min(54, rows * 9));
        } catch (Exception e) {
            return 54;
        }
    }

    private void applyEnderChestLocks(Object inv, int unlocked) {
        for (int i = 0; i < 54; i++) {
            Object current = Reflect.call(inv, "getItem", i);
            boolean isLockedPane = isLockedEnderPane(current);
            if (i < unlocked) {
                if (isLockedPane) Reflect.call(inv, "setItem", i, airItem());
            } else {
                if (current == null || "AIR".equals(String.valueOf(Reflect.call(current, "getType")))) {
                    item(inv, i, "RED_STAINED_GLASS_PANE", "§cÔ bị khóa", List.of("§7Nâng cấp rank để mở rộng thêm ô", EC_LOCKED_MARKER));
                }
            }
        }
    }

    private boolean isLockedEnderPane(Object stack) {
        if (stack == null) return false;
        try {
            Object meta = Reflect.call(stack, "getItemMeta");
            if (meta == null) return false;
            Object lore = Reflect.call(meta, "getLore");
            if (lore instanceof List<?> lines) {
                for (Object line : lines) {
                    if (EC_LOCKED_MARKER.equals(String.valueOf(line))) return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    private boolean handleEnderChestClick(Object event, Object player, int slot) {
        try {
            UUID viewerId = uuid(player);
            UUID ownerId = enderChestViewers.get(viewerId);
            int unlocked = ownerId == null ? 0 : enderChestUnlockedSlots.getOrDefault(ownerId, 54);
            String clickType = String.valueOf(Reflect.call(event, "getClick"));
            if (slot >= 0 && slot < 54) {
                Object current = Reflect.call(event, "getCurrentItem");
                if (slot >= unlocked || isLockedEnderPane(current)) {
                    Reflect.call(event, "setCancelled", true);
                    return true;
                }
                Reflect.call(event, "setCancelled", false);
                if (ownerId != null) scheduleSaveEnderChest(ownerId);
                return true;
            }
            if (unlocked < 54 && (clickType.contains("SHIFT") || clickType.contains("DOUBLE"))) {
                Object top = Reflect.call(Reflect.call(event, "getView"), "getTopInventory");
                boolean hasFreeUnlocked = false;
                for (int i = 0; i < unlocked; i++) {
                    Object st = Reflect.call(top, "getItem", i);
                    if (st == null || "AIR".equals(String.valueOf(Reflect.call(st, "getType")))) { hasFreeUnlocked = true; break; }
                }
                if (!hasFreeUnlocked || clickType.contains("DOUBLE")) {
                    Reflect.call(event, "setCancelled", true);
                    return true;
                }
            }
            Reflect.call(event, "setCancelled", false);
            if (ownerId != null) scheduleSaveEnderChest(ownerId);
            return true;
        } catch (Exception ex) {
            Reflect.call(event, "setCancelled", true);
            return true;
        }
    }

    private void handleEnderChestClose(Object player, Object top) {
        UUID viewerId = uuid(player);
        boolean animatedClose = releaseEnderChestBlockAnimation(viewerId);
        UUID ownerId = enderChestViewers.remove(viewerId);
        if (ownerId == null) return;
        try {
            db.saveEnderChestData(ownerId, serializeEnderChest(top));
        } catch (Exception ex) {
            tell(player, "§cLỗi khi lưu Ender Chest. Hãy báo Admin.");
        }
        if (!animatedClose) {
            try { Reflect.call(plugin, "playUiSound", player, "block.ender_chest.close"); } catch (Exception ignored) { }
        }
        if (!enderChestViewers.containsValue(ownerId)) {
            activeEnderChests.remove(ownerId);
            enderChestUnlockedSlots.remove(ownerId);
        }
    }

    /** Saves all open Expanded Ender Chests during plugin/server shutdown. */
    public void flushEnderChests() {
        try {
            for (Map.Entry<UUID, Object> entry : activeEnderChests.entrySet()) {
                try { db.saveEnderChestData(entry.getKey(), serializeEnderChest(entry.getValue())); } catch (Exception ignored) { }
            }
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (online instanceof Iterable<?> players) {
                for (Object player : players) {
                    Object view = Reflect.call(player, "getOpenInventory");
                    if (view != null && String.valueOf(Reflect.call(view, "getTitle")).startsWith(ENDER_CHEST_PREFIX)) {
                        Reflect.call(player, "closeInventory");
                    }
                }
            }
            for (Object block : enderChestOpenBlocks.values()) setEnderChestLid(block, false);
            enderChestOpenBlocks.clear();
            enderChestBlockViewers.clear();
            activeEnderChests.clear();
            enderChestViewers.clear();
            enderChestUnlockedSlots.clear();
        } catch (Exception ignored) { }
    }

    private String serializeEnderChest(Object inv) {
        Object yaml = Reflect.construct("org.bukkit.configuration.file.YamlConfiguration");
        for (int i = 0; i < 54; i++) {
            Object stack = Reflect.call(inv, "getItem", i);
            if (stack == null || "AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) continue;
            if (isLockedEnderPane(stack)) continue;
            Reflect.call(yaml, "set", "slot." + i, stack);
        }
        return String.valueOf(Reflect.call(yaml, "saveToString"));
    }

    private void deserializeEnderChest(Object inv, String data) {
        if (data == null || data.isBlank()) return;
        try {
            Object yaml = Reflect.construct("org.bukkit.configuration.file.YamlConfiguration");
            Reflect.call(yaml, "loadFromString", data);
            for (int i = 0; i < 54; i++) {
                Object stack = Reflect.call(yaml, "getItemStack", "slot." + i);
                if (stack != null && !"AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) {
                    Reflect.call(inv, "setItem", i, stack);
                }
            }
        } catch (Exception ignored) { }
    }

    private Object airItem() {
        return Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", "AIR"));
    }

    private void returnSellContents(Object player, Object top) {
        for (int slot = 0; slot < 45; slot++) {
            Object stack = Reflect.call(top, "getItem", slot);
            if (stack == null || "AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) continue;
            Object clone = Reflect.call(stack, "clone");
            applySellUnitLore(clone);
            Reflect.call(top, "setItem", slot, Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", "AIR")));
            giveObject(player, clone);
        }
    }

    /** Returns any items left in open Sell GUIs during a clean plugin/server shutdown. */
    public void flushSellInventories() {
        try {
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (online instanceof Iterable<?> players) for (Object player : players) {
                Object view = Reflect.call(player, "getOpenInventory");
                if (!SELL.equals(String.valueOf(Reflect.call(view, "getTitle")))) continue;
                returnSellContents(player, Reflect.call(view, "getTopInventory"));
                Reflect.call(player, "closeInventory");
            }
        } catch (Exception ignored) { }
    }

    public void returnOpenSellIfAny(Object player) {
        if (player == null) return;
        try {
            Object view = Reflect.call(player, "getOpenInventory");
            if (view != null && SELL.equals(String.valueOf(Reflect.call(view, "getTitle")))) {
                returnSellContents(player, Reflect.call(view, "getTopInventory"));
            }
        } catch (Exception ignored) { }
    }

    private void sellDepositedItems(Object player, Object top) {
        Map<Integer, Object> snapshots = new LinkedHashMap<>();
        Map<Integer, Object> replacements = new LinkedHashMap<>();
        long total = 0L;
        int soldItems = 0;
        boolean keptSpecialContainers = false;
        boolean credited = false;
        try {
            for (int slot = 0; slot < 45; slot++) {
                Object stack = Reflect.call(top, "getItem", slot);
                if (stack == null || "AIR".equals(String.valueOf(Reflect.call(stack, "getType")))) continue;
                stripSellPreviewLore(stack);
                SellEval eval = evaluateSellStack(stack, 0);
                if (eval.totalValue() <= 0L || eval.soldCount() <= 0) continue;
                total = Math.addExact(total, eval.totalValue());
                soldItems += eval.soldCount();
                snapshots.put(slot, Reflect.call(stack, "clone"));
                if (eval.hasUnsellableInside()) {
                    replacements.put(slot, stripSoldContentsFromContainer(stack, 0));
                    keptSpecialContainers = true;
                } else {
                    replacements.put(slot, airItem());
                }
            }
            if (snapshots.isEmpty() || total <= 0L) {
                tell(player, "§cKhông có vật phẩm hợp lệ để bán. Các vật phẩm chưa được lấy khỏi GUI.");
                return;
            }
            for (Map.Entry<Integer, Object> rep : replacements.entrySet()) {
                Reflect.call(top, "setItem", rep.getKey(), rep.getValue());
            }
            try {
                economy.deposit(uuid(player), total, "SELL_GUI_ALL");
                credited = true;
            } catch (Exception transactionFailure) {
                for (Map.Entry<Integer, Object> entry : snapshots.entrySet()) Reflect.call(top, "setItem", entry.getKey(), entry.getValue());
                throw transactionFailure;
            }
            refreshSellGui(top);
            try { Reflect.call(plugin, "playUiSound", player, "entity.experience_orb.pickup"); } catch (Exception ignored) { }
            tell(player, "§aĐã bán §f" + soldItems + " §avật phẩm nhận §6$" + MoneyFormat.compact(total) + "§a."
                    + (keptSpecialContainers ? " §7(Shulker/Bundle chứa đồ đặc biệt đã được giữ lại.)" : ""));
        } catch (Exception ex) {
            if (!credited) {
                for (Map.Entry<Integer, Object> entry : snapshots.entrySet()) {
                    try { Reflect.call(top, "setItem", entry.getKey(), entry.getValue()); } catch (Exception ignored) { }
                }
            }
            tell(player, credited ? "§eĐã thanh toán; GUI có thể cần đóng/mở lại." : "§cGiao dịch bán thất bại. Vật phẩm được giữ trong GUI.");
        }
    }

    public boolean hasCustomMeta(Object stack) {
        try {
            Object meta = Reflect.call(stack, "getItemMeta");
            if (meta == null) return false;
            if (Boolean.TRUE.equals(Reflect.call(meta, "hasDisplayName"))) return true;
            if (Boolean.TRUE.equals(Reflect.call(meta, "hasLore"))) {
                Object raw = Reflect.call(meta, "getLore");
                if (raw instanceof List<?> list) {
                    for (Object line : list) {
                        if (!String.valueOf(line).startsWith(SELL_LORE_PREFIX)) return true;
                    }
                }
            }
            return false;
        } catch (Exception ignored) { return true; }
    }

    private void giveObject(Object player, Object stack) {
        applySellUnitLore(stack);
        Object leftovers = Reflect.call(Reflect.call(player, "getInventory"), "addItem", arrayOf("org.bukkit.inventory.ItemStack", stack));
        if (leftovers instanceof Map<?, ?> map && !map.isEmpty()) {
            Object loc = Reflect.call(player, "getLocation"); Object world = Reflect.call(loc, "getWorld");
            for (Object left : map.values()) Reflect.call(world, "dropItemNaturally", loc, left);
        }
    }

    public void openShopCategory(Object player, String category) {
        String cat = categoryKey(category);
        if (cat.equals("shards") || cat.equals("tools")) { openShardShop(player); return; }
        if (cat.equals("spawners") && expansion != null) { expansion.openSpawnerShopMenu(player); return; }
        String[][] products = products(cat);
        if (products.length == 0) { openShop(player); return; }
        Object inv = inventory(shopTitle(cat), 27);
        for (int i = 0; i < products.length && i < SHOP_ITEMS.size(); i++) {
            String[] p = products[i]; int slot = SHOP_ITEMS.get(i);
            String key = p[0].toLowerCase(Locale.ROOT);
            long unitPrice = shopPrice(key, Long.parseLong(p[2]));
            int stackSize = maxStackForKey(p[0]);
            List<String> lore = new ArrayList<>();
            lore.add("§a$" + MoneyFormat.compact(unitPrice) + (stackSize > 1 ? " §8• §7" + stackSize + "x: §a$" + MoneyFormat.compact(unitPrice * stackSize) : ""));
            lore.add("§8Trái: SL • Phải: 1" + (stackSize > 1 ? " • Shift: " + stackSize : ""));
            shopItem(inv, slot, p[0], 1, p[1], lore);
        }
        item(inv, 18, "ARROW", "§eQuay lại", List.of());
        item(inv, 22, "GOLD_INGOT", "§a$" + MoneyFormat.compact(safeBalance(player)), List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    /** Classic DonutSMP Shard Shop (27-slot clean layout): Mob Spawners + Haven 3x3 Tools. */
    public void openShardShop(Object player) {
        Object inv = inventory(SHOP_SHARD, 27);
        long balance = shardBalance(player);
        long spawnerPrice = Math.max(1, configLong("spawners.price-shards-per-spawner", 800));
        long pickPrice = configLong("haven-tools.prices-shards.pickaxe3x3", configLong("amethyst-tools.prices-shards.pickaxe3x3", 2500));
        long shovelPrice = configLong("haven-tools.prices-shards.shovel3x3", configLong("amethyst-tools.prices-shards.shovel3x3", 2000));
        long axePrice = configLong("haven-tools.prices-shards.chopper", configLong("amethyst-tools.prices-shards.chopper", 3000));

        item(inv, 10, "SPAWNER", "§d§lSPAWNERS", List.of("§d" + MoneyFormat.compact(spawnerPrice) + " Shard"));
        item(inv, 12, "NETHERITE_PICKAXE", "§dDrill §7[3x3]", List.of("§d" + MoneyFormat.compact(pickPrice) + " Shard"));
        item(inv, 14, "NETHERITE_SHOVEL", "§dExcavator §7[3x3]", List.of("§d" + MoneyFormat.compact(shovelPrice) + " Shard"));
        item(inv, 16, "NETHERITE_AXE", "§dChopper", List.of("§d" + MoneyFormat.compact(axePrice) + " Shard"));
        item(inv, 18, "ARROW", "§eQuay lại", List.of());
        item(inv, 22, "AMETHYST_SHARD", "§d" + MoneyFormat.compact(balance) + " Shard", List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    private void openShopBuy(Object player, ShopSelection sel) {
        UUID id = uuid(player);
        int qty = Math.max(1, Math.min(64, sel.quantity()));
        ShopSelection clamped = new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), qty);
        shopSelections.put(id, clamped);
        Object inv = inventory(SHOP_BUY, 27);
        long total = clamped.unitPrice() * (long) qty;
        long bal = safeBalance(player);
        int stackSize = maxStackForKey(clamped.itemKey());
        int displayAmt = Math.max(1, Math.min(stackSize, qty));

        item(inv, 10, "RED_STAINED_GLASS_PANE", "§c§l-64", List.of());
        item(inv, 11, "RED_STAINED_GLASS_PANE", "§c§l-16", List.of());
        item(inv, 12, "RED_STAINED_GLASS_PANE", "§c§l-1", List.of());
        shopItem(inv, 13, clamped.itemKey(), displayAmt, clamped.displayName() + " §7x" + qty, List.of(
                "§a$" + MoneyFormat.compact(total) + " §8(§7$" + MoneyFormat.compact(clamped.unitPrice()) + "/1§8)"));
        item(inv, 14, "LIME_STAINED_GLASS_PANE", "§a§l+1", List.of());
        item(inv, 15, "LIME_STAINED_GLASS_PANE", "§a§l+16", List.of());
        item(inv, 16, "LIME_STAINED_GLASS_PANE", "§a§l+64", List.of());
        item(inv, 18, "ARROW", "§eQuay lại", List.of());
        item(inv, 22, bal >= total ? "LIME_CONCRETE" : "RED_CONCRETE",
                bal >= total ? "§a§lMUA §f$" + MoneyFormat.compact(total) : "§c§lKHÔNG ĐỦ TIỀN",
                List.of("§7Số dư: " + (bal >= total ? "§a$" : "§c$") + MoneyFormat.compact(bal)));
        int quickStack = stackSize > 1 ? stackSize : 1;
        item(inv, 24, "CHEST", "§6§l" + quickStack + "x", List.of("§a$" + MoneyFormat.compact(clamped.unitPrice() * (long) quickStack)));
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    public void openCrates(Object player) {
        Object inv = inventory(CRATES, 27); fill(inv, 27);
        UUID id = uuid(player);
        item(inv, 11, "CHEST", "§eCommon Crate", List.of("§7Key: §f" + keys(id, "common"), "§7Gói quà đảm bảo: tiền, đồ, shard", "§eNhấn để mở"));
        item(inv, 13, "ENDER_CHEST", "§dRank Crate", List.of("§7Key: §f" + keys(id, "rank"), "§7Gói quà đảm bảo cao cấp", "§eNhấn để mở"));
        item(inv, 15, "BOOK", "§bXem phần thưởng", List.of("§7Xem chính xác gói quà được nhận", "§eNhấn để xem"));
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    public void openCratePreview(Object player, String crate) {
        Object inv = inventory(CRATE_PREVIEW, 27); fill(inv, 27);
        String id = crate.equalsIgnoreCase("rank") ? "rank" : "common";
        String path = "crates." + id + ".rewards.";
        if (id.equals("rank")) {
            item(inv, 10, "GOLD_INGOT", "§6$" + MoneyFormat.compact(configLong(path + "money", 1500)), List.of("§7Được đảm bảo trong mỗi Rank Crate"));
            item(inv, 12, "DIAMOND", "§bDiamond x" + configInt(path + "diamonds", 5), List.of("§7Được đảm bảo trong mỗi Rank Crate"));
            item(inv, 14, "GOLDEN_APPLE", "§6Golden Apple x" + configInt(path + "apples", 2), List.of("§7Được đảm bảo trong mỗi Rank Crate"));
            item(inv, 16, "AMETHYST_SHARD", "§dShard x" + configInt(path + "shards", 32), List.of("§7Được đảm bảo trong mỗi Rank Crate"));
            item(inv, 18, "NETHERITE_PICKAXE", "§bHaven Drill 3x3", List.of("§7Công cụ được đảm bảo"));
        } else {
            item(inv, 10, "GOLD_INGOT", "§6$" + MoneyFormat.compact(configLong(path + "money", 500)), List.of("§7Được đảm bảo trong mỗi Common Crate"));
            item(inv, 12, "DIAMOND", "§bDiamond x" + configInt(path + "diamonds", 2), List.of("§7Được đảm bảo trong mỗi Common Crate"));
            item(inv, 14, "COOKED_BEEF", "§aCooked Beef x" + configInt(path + "food", 16), List.of("§7Được đảm bảo trong mỗi Common Crate"));
            item(inv, 16, "AMETHYST_SHARD", "§dShard x" + configInt(path + "shards", 8), List.of("§7Được đảm bảo trong mỗi Common Crate"));
            item(inv, 18, "NETHERITE_SHOVEL", "§bHaven Excavator 3x3", List.of("§7Công cụ được đảm bảo"));
        }
        item(inv, 22, "ARROW", "§eQuay lại", List.of()); open(player, inv);
    }

    public void openCrateEditor(Object player, String crate) {
        String id = crate.equalsIgnoreCase("rank") ? "rank" : "common";
        Object inv = inventory(CRATE_EDITOR_PREFIX + id, 27); fill(inv, 27);
        String path = "crates." + id + ".rewards.";
        item(inv, 10, "GOLD_INGOT", "§6Money: " + MoneyFormat.compact(configLong(path + "money", id.equals("rank") ? 1500 : 500)), List.of("§7Guaranteed reward bundle", "§7Chỉnh trong config.yml"));
        item(inv, 12, "DIAMOND", "§bDiamonds: " + configInt(path + "diamonds", id.equals("rank") ? 5 : 2), List.of("§7Guaranteed reward bundle"));
        item(inv, 14, "GOLDEN_APPLE", "§6Apples: " + configInt(path + "apples", id.equals("rank") ? 2 : 0), List.of("§7Guaranteed reward bundle"));
        item(inv, 16, "AMETHYST_SHARD", "§dShards: " + configInt(path + "shards", id.equals("rank") ? 32 : 8), List.of("§7Guaranteed reward bundle"));
        item(inv, 18, id.equals("rank") ? "NETHERITE_PICKAXE" : "NETHERITE_SHOVEL", "§bHaven Tool", List.of("§7Mỗi crate đều có công cụ này"));
        item(inv, 22, "ARROW", "§eQuay lại Admin", List.of()); open(player, inv);
    }

    public void openRanks(Object player) {
        Object inv = inventory(RANKS, 27);
        UUID id = uuid(player);
        long exp = 0L;
        try { exp = db.rankExpiry(id); } catch (Exception ignored) { }
        String expLabel = exp > System.currentTimeMillis() ? "§eCòn " + formatRemainingShort(exp - System.currentTimeMillis()) : "§aVĩnh viễn";
        item(inv, 4, "NAME_TAG", safePrefix(player), List.of(
                "§7Số dư: §a$" + MoneyFormat.compact(safeBalance(player)),
                "§7Thời hạn: " + expLabel));

        long pPlus = configLong("rank-shop.prices.plus", 50_000);
        long pDouble = configLong("rank-shop.prices.double-plus", 100_000);
        long pTriple = configLong("rank-shop.prices.triple-plus", 500_000);

        long rPlus = Math.max(0L, configLong("shards.per-minute.plus", 2L));
        long rDouble = Math.max(0L, configLong("shards.per-minute.double-plus", 5L));
        long rTriple = Math.max(0L, configLong("shards.per-minute.triple-plus", 8L));
        item(inv, 11, "IRON_INGOT", "§a§lRank +", List.of(
                "§71 Tuần: §a$" + MoneyFormat.compact(pPlus),
                "§d" + rPlus + " Shard/phút §8• §f2 Homes"));
        item(inv, 13, "GOLD_INGOT", "§b§lRank ++", List.of(
                "§71 Tuần: §a$" + MoneyFormat.compact(pDouble) + " §8• §620k",
                "§d" + rDouble + " Shard/phút §8• §f3 Homes"));
        item(inv, 15, "DIAMOND", "§d§lRank +++", List.of(
                "§71 Tuần: §a$" + MoneyFormat.compact(pTriple) + " §8• §650k",
                "§d" + rTriple + " Shard/phút §8• §f5 Homes"));
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    /** Clean choice menu for Rank ++ and Rank +++: 1 Week (in-game $) vs Lifetime (Discord VNĐ). */
    public void openRankChoice(Object player, String rankName) {
        boolean isTriple = "+++".equals(rankName);
        String rank = isTriple ? "+++" : "++";
        long weekPrice = isTriple ? configLong("rank-shop.prices.triple-plus", 500_000) : configLong("rank-shop.prices.double-plus", 100_000);
        String vndPrice = isTriple ? "50k VNĐ" : "20k VNĐ";
        int homes = isTriple ? 5 : 3;
        String color = isTriple ? "§d§l" : "§b§l";

        Object inv = inventory(RANK_CHOICE_PREFIX + rank, 27);
        long rate = isTriple ? Math.max(0L, configLong("shards.per-minute.triple-plus", 8L)) : Math.max(0L, configLong("shards.per-minute.double-plus", 5L));
        item(inv, 4, isTriple ? "DIAMOND" : "GOLD_INGOT", color + "Rank " + rank, List.of("§d" + rate + " Shard/phút §8• §f" + homes + " Homes"));
        item(inv, 11, "CLOCK", "§e§l1 Tuần", List.of("§a$" + MoneyFormat.compact(weekPrice)));
        item(inv, 15, "NETHER_STAR", color + "Vĩnh Viễn", List.of("§6" + vndPrice + " §8(/discord)"));
        item(inv, 18, "ARROW", "§eQuay lại", List.of());
        item(inv, 26, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    private String formatRemainingShort(long ms) {
        long secs = Math.max(1L, ms / 1000L);
        long days = secs / 86400L;
        long hours = (secs % 86400L) / 3600L;
        long mins = (secs % 3600L) / 60L;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + mins + "m";
        return Math.max(1L, mins) + "m";
    }

    public void openHeartShop(Object player) {
        Object inv = inventory(HEART_SHOP, 27);
        long cost = configLong("lifesteal.heart-shop-cost", 5000);
        item(inv, 13, "GOLDEN_APPLE", "§6§l+1 Tim", List.of("§a$" + MoneyFormat.compact(cost)));
        item(inv, 22, "ARROW", "§eQuay lại", List.of());
        open(player, inv);
    }

    public void openAdmin(Object player) {
        Object inv = inventory(ADMIN, 27);
        item(inv, 10, "REDSTONE_TORCH", "§c§lLifeSteal", List.of(life.enabled() ? "§a● ON" : "§c● OFF"));
        item(inv, 12, "GOLD_INGOT", "§6§lRanks", List.of("§7/rank pending"));
        item(inv, 14, "PAPER", "§e§lSpawn Region", List.of("§7/region"));
        item(inv, 16, "BOOK", "§b§lCodes", List.of("§7/code"));
        item(inv, 22, "BARRIER", "§cĐóng", List.of());
        open(player, inv);
    }

    public boolean handleClick(Object event) {
        try {
            Object view = Reflect.call(event, "getView");
            String title = String.valueOf(Reflect.call(view, "getTitle"));
            if (!isOurTitle(title)) return false;
            Object who = Reflect.call(event, "getWhoClicked");
            int slot = ((Number) Reflect.call(event, "getRawSlot")).intValue();
            if (slot < 0) return true;
            if (title.equals(SELL)) return handleSellClick(event, who, slot);
            if (title.startsWith(ENDER_CHEST_PREFIX)) return handleEnderChestClick(event, who, slot);
            Reflect.call(event, "setCancelled", true);
            if (title.equals(TEAM_MEMBERS) || title.equals(TEAM_INVITE) || title.equals(TEAM_LIST)) {
                if (slot >= 54) return true;
            } else if (title.equals(HOME_DELETE_CONFIRM) || title.equals(RTP_GUI) || title.startsWith(RANK_CHOICE_PREFIX) || title.equals(TEAM_EMPTY) || title.startsWith(TEAM_MAIN_PREFIX) || title.equals(SHOP) || title.equals(SHOP_BUY) || title.equals(SHOP_SHARD) || title.startsWith(SHOP_CATEGORY_PREFIX) || title.startsWith(STATS_PREFIX) || title.equals(LIFE) || title.equals(MAIN) || title.equals(UTILITY) || title.equals(CRATES) || title.equals(RANKS) || title.equals(ADMIN) || title.equals(HEART_SHOP) || title.equals(CRATE_PREVIEW) || title.equals(CRATE_ANIMATION) || title.equals(PROFILE) || title.equals(SHARD_TOP) || title.startsWith(CRATE_EDITOR_PREFIX)) {
                if (slot >= 27) return true;
            } else if (title.equals(SETTINGS)) {
                if (slot >= 45) return true;
            }
            switch (title) {
                case MAIN -> {
                    if (slot == 9) openProfile(who);
                    else if (slot == 10) openShop(who);
                    else if (slot == 11) openSell(who);
                    else if (slot == 12) openRanks(who);
                    else if (slot == 13) Reflect.call(who, "performCommand", "playtime");
                    else if (slot == 14) openProfile(who);
                    else if (slot == 15 && expansion != null) expansion.openOrdersMenu(who);
                    else if (slot == 16 && expansion != null) expansion.openAuctionMenu(who);
                    else if (slot == 17 && expansion != null) expansion.openSpawnerShopMenu(who);
                    else if (slot == 22) openUtility(who);
                }
                case PROFILE -> {
                    if (slot == 15) { Reflect.call(who, "closeInventory"); Reflect.call(who, "performCommand", "stats"); }
                    else if (slot == 18 || slot == 22) openMain(who);
                    else if (slot == 26) Reflect.call(who, "closeInventory");
                }
                case RTP_GUI -> {
                    if (slot == 11) { Reflect.call(who, "closeInventory"); Reflect.call(who, "performCommand", "rtp overworld"); }
                    else if (slot == 13) { Reflect.call(who, "closeInventory"); Reflect.call(who, "performCommand", "rtp nether"); }
                    else if (slot == 15) { Reflect.call(who, "closeInventory"); Reflect.call(who, "performCommand", "rtp end"); }
                    else if (slot == 22) Reflect.call(who, "closeInventory");
                }
                case SHARD_TOP -> { if (slot == 22) openMain(who); else if (slot == 26) Reflect.call(who, "closeInventory"); }
                case UTILITY -> {
                    if (slot == 10) openLife(who);
                    else if (slot == 11 && hasStaff(who)) Reflect.call(who, "performCommand", "ec");
                    else if (slot == 12) Reflect.call(who, "sendMessage", "§eNhập code bằng §f/redeem <mã>§e.");
                    else if (slot == 13) openSettings(who);
                    else if (slot == 14) openHomeSelector(who);
                    else if (slot == 15) openTeamMenu(who);
                    else if (slot == 16) Reflect.call(who, "performCommand", "daily");
                    else if (slot == 18) Reflect.call(who, "performCommand", "playreward");
                    else if (slot == 20) openShopCategory(who, "spawners");
                    else if (slot == 22) openMain(who);
                    else if (slot == 26) Reflect.call(who, "closeInventory");
                }
                case LIFE -> {
                    if (slot == 22) openHeartShop(who);
                    else if (slot == 26 && hasAdmin(who)) {
                        if (life.enabled()) { life.stop(); if(eventEndCallback!=null)eventEndCallback.run(); broadcast("§cLifeSteal Event đã kết thúc."); }
                        else { life.start(); broadcast("§aLifeSteal Event đã bắt đầu!"); }
                        openLife(who);
                    }
                }
                case SHOP -> {
                    if (slot == 11) openShopCategory(who, "end");
                    else if (slot == 12) openShopCategory(who, "nether");
                    else if (slot == 13) openShopCategory(who, "gear");
                    else if (slot == 14) openShopCategory(who, "food");
                    else if (slot == 15) openShardShop(who);
                }
                case SHOP_SHARD -> {
                    if (slot == 10 && expansion != null) expansion.openSpawnerShopMenu(who);
                    else if (slot == 12 && expansion != null) { expansion.purchaseHavenTool(who, "pickaxe3x3"); openShardShop(who); }
                    else if (slot == 14 && expansion != null) { expansion.purchaseHavenTool(who, "shovel3x3"); openShardShop(who); }
                    else if (slot == 16 && expansion != null) { expansion.purchaseHavenTool(who, "chopper"); openShardShop(who); }
                    else if (slot == 18) openShop(who);
                    else if (slot == 26) Reflect.call(who, "closeInventory");
                }
                case SHOP_BUY -> handleShopBuyClick(who, slot);
                case SETTINGS -> handleSettingsClick(who, slot);
                case HOME_SELECT -> handleHomeMenu(event, who, title, slot);
                case HOME_SET -> handleHomeMenu(event, who, title, slot);
                case HOME_DELETE_CONFIRM -> handleHomeDeleteConfirm(who, slot);
                case CRATES -> {
                    if (slot == 11) openCrate(who, "common");
                    else if (slot == 13) openCrate(who, "rank");
                    else if (slot == 15) openCratePreview(who, "common");
                    else if (slot == 17) openCratePreview(who, "rank");
                    else if (slot == 22) Reflect.call(who, "closeInventory");
                }
                case RANKS -> {
                    if (slot == 11) purchaseRankMoney(who, "+", configLong("rank-shop.prices.plus", 50_000));
                    else if (slot == 13) openRankChoice(who, "++");
                    else if (slot == 15) openRankChoice(who, "+++");
                    else if (slot == 22) Reflect.call(who, "closeInventory");
                }
                case HEART_SHOP -> {
                    if (slot == 13) purchaseHeart(who);
                    else if (slot == 22) openLife(who);
                }
                case CRATE_PREVIEW -> { if (slot == 22) openCrates(who); }
                case ADMIN -> {
                    if (slot == 10 && hasAdmin(who)) {
                        if (life.enabled()) { life.stop(); if(eventEndCallback!=null)eventEndCallback.run(); } else life.start();
                        openAdmin(who);
                    } else if (slot == 12 && hasAdmin(who)) tell(who,"§e/rank pending §7- danh sách thanh toán chờ xác minh. Dùng /rank confirm <id> sau khi kiểm tra giao dịch.");
                    else if (slot == 14 && hasAdmin(who)) tell(who,"§eChọn hai góc đối diện: /spawnregion pos1, /spawnregion pos2, /spawnregion save. Dùng /spawnregion info để xem, /spawnregion clear để xóa.");
                    else if (slot == 16 && hasAdmin(who)) openCrateEditor(who, "common");
                    else if (slot == 22) Reflect.call(who, "closeInventory");
                }
                default -> {
                    if (title.startsWith(RANK_CHOICE_PREFIX)) {
                        String chosen = title.substring(RANK_CHOICE_PREFIX.length()).trim();
                        if (slot == 11) {
                            long cost = "+++".equals(chosen)
                                    ? configLong("rank-shop.prices.triple-plus", 500_000)
                                    : configLong("rank-shop.prices.double-plus", 100_000);
                            purchaseRankMoney(who, chosen, cost);
                        } else if (slot == 15) {
                            Reflect.call(who, "closeInventory");
                            String vnd = "+++".equals(chosen) ? "50k VNĐ" : "20k VNĐ";
                            try { Reflect.call(plugin, "sendRankDiscordInfo", who, chosen, vnd); } catch (Exception ignored) { }
                        } else if (slot == 18) {
                            openRanks(who);
                        } else if (slot == 26) {
                            Reflect.call(who, "closeInventory");
                        }
                    } else if (title.startsWith(CRATE_EDITOR_PREFIX)) {
                        if (!hasAdmin(who)) { Reflect.call(who, "closeInventory"); return true; }
                        String crate = title.substring(CRATE_EDITOR_PREFIX.length()).toLowerCase(Locale.ROOT);
                        if (slot == 22) openAdmin(who);

                    } else if (title.equals(TEAM_EMPTY) || title.equals(TEAM_MEMBERS) || title.equals(TEAM_INVITE) || title.equals(TEAM_LIST) || title.startsWith(TEAM_MAIN_PREFIX)) {
                        handleTeamGuiClick(event, who, title, slot);
                    } else if (title.startsWith(STATS_PREFIX)) {
                        if (slot == 22) Reflect.call(who, "closeInventory");
                    } else if (title.startsWith(SHOP_CATEGORY_PREFIX)) {
                        if (slot == 18) openShop(who);
                        else if (slot == 26) Reflect.call(who, "closeInventory");
                        else if (slot != 22) purchaseCategory(event, who, title.substring(SHOP_CATEGORY_PREFIX.length()).toLowerCase(Locale.ROOT), slot);
                    }
                }
            }
            return true;
        } catch (Exception e) { return true; }
    }

    public boolean isOurTitle(String title) {
        if (title == null) return false;
        return Set.of(MAIN, UTILITY, LIFE, SHOP, SHOP_BUY, SHOP_SHARD, RTP_GUI, SETTINGS, SELL, CRATES, RANKS, ADMIN, HEART_SHOP, CRATE_PREVIEW, CRATE_ANIMATION, PROFILE, HOME_SELECT, HOME_SET, HOME_DELETE_CONFIRM, SHARD_TOP, TEAM_EMPTY).contains(title)
                || title.startsWith(SHOP_CATEGORY_PREFIX)
                || title.startsWith(RANK_CHOICE_PREFIX)
                || title.startsWith(CRATE_EDITOR_PREFIX)
                || title.startsWith(ENDER_CHEST_PREFIX)
                || title.startsWith(STATS_PREFIX)
                || title.startsWith(TEAM_MAIN_PREFIX);
    }

    private void purchaseCategory(Object event, Object player, String category, int slot) {
        int index = SHOP_ITEMS.indexOf(slot);
        String cat = categoryKey(category);
        String[][] list = products(cat);
        if (index < 0 || index >= list.length) return;
        if (cat.equals("shards")) { purchaseShardReward(player, slot); return; }
        String[] p = list[index];
        String key = p[0].toLowerCase(Locale.ROOT);
        long unitPrice = shopPrice(key, Long.parseLong(p[2]));
        String clickType = String.valueOf(Reflect.call(event, "getClick"));
        if (clickType.contains("SHIFT")) {
            int stackSize = Math.max(1, maxStackForKey(p[0]));
            executeShopPurchase(player, p[0], p[1], unitPrice, stackSize);
            openShopCategory(player, cat);
        } else if (clickType.contains("RIGHT")) {
            executeShopPurchase(player, p[0], p[1], unitPrice, 1);
            openShopCategory(player, cat);
        } else {
            openShopBuy(player, new ShopSelection(cat, p[0], p[1], unitPrice, 1));
        }
    }

    private void handleShopBuyClick(Object player, int slot) {
        UUID id = uuid(player);
        ShopSelection sel = shopSelections.get(id);
        if (sel == null) { openShop(player); return; }
        int q = sel.quantity();
        if (slot == 10) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), 1));
        else if (slot == 11) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), Math.max(1, q - 16)));
        else if (slot == 12) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), Math.max(1, q - 1)));
        else if (slot == 14) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), Math.min(64, q + 1)));
        else if (slot == 15) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), Math.min(64, q + 16)));
        else if (slot == 16) openShopBuy(player, new ShopSelection(sel.category(), sel.itemKey(), sel.displayName(), sel.unitPrice(), 64));
        else if (slot == 18) openShopCategory(player, sel.category());
        else if (slot == 22) {
            executeShopPurchase(player, sel.itemKey(), sel.displayName(), sel.unitPrice(), q);
            openShopBuy(player, sel);
        } else if (slot == 24) {
            int quickStack = Math.max(1, maxStackForKey(sel.itemKey()));
            executeShopPurchase(player, sel.itemKey(), sel.displayName(), sel.unitPrice(), quickStack);
            openShopBuy(player, sel);
        } else if (slot == 26) {
            Reflect.call(player, "closeInventory");
        }
    }

    private void executeShopPurchase(Object player, String itemKey, String displayName, long unitPrice, int amount) {
        int safeAmount = Math.max(1, Math.min(64, amount));
        long total;
        try { total = Math.multiplyExact(unitPrice, safeAmount); }
        catch (ArithmeticException ex) { tell(player, "§cGiá trị giao dịch vượt giới hạn."); return; }
        UUID id = uuid(player);
        if (!economy.withdraw(id, total, "HAVEN_SHOP:" + itemKey.toLowerCase(Locale.ROOT))) {
            tell(player, "§cBạn không đủ tiền. Cần §6$" + MoneyFormat.compact(total) + "§c.");
            return;
        }
        boolean delivered = giveShopItem(player, itemKey, safeAmount);
        if (!delivered) {
            economy.deposit(id, total, "HAVEN_SHOP_REFUND");
            tell(player, "§cKhông thể giao vật phẩm, đã hoàn tiền.");
        } else {
            tell(player, "§aĐã mua §f" + safeAmount + "x " + displayName + " §avới giá §6$" + MoneyFormat.compact(total) + "§a.");
        }
    }

    private void purchaseShardReward(Object player, int slot) {
        int index = SHOP_ITEMS.indexOf(slot);
        String[][] list = products("shards");
        if (index < 0 || index >= list.length) return;
        String[] p = list[index];
        long cost = Long.parseLong(p[2]);
        UUID id = uuid(player);
        try {
            if (!db.spendShards(id, cost, "SHARD_SHOP:" + p[1])) { tell(player, "§cBạn không đủ shard."); return; }
            boolean ok;
            if (index == 0) { db.addKey(id, "common", Integer.parseInt(p[3])); ok = true; }
            else if (index == 1) { db.addKey(id, "rank", Integer.parseInt(p[3])); ok = true; }
            else ok = give(player, p[0], Integer.parseInt(p[3]));
            if (!ok) { db.addShards(id, cost, "SHARD_SHOP_REFUND"); tell(player, "§cTúi đồ đầy, shard đã được hoàn lại."); }
            else tell(player, "§aĐổi thành công! Còn §d" + MoneyFormat.compact(db.shardBalance(id)) + " shard§a.");
        } catch (Exception e) { tell(player, "§cKhông thể hoàn tất giao dịch shard."); }
    }

    public void purchaseRankMoney(Object player, String rank, long cost) {
        UUID id = uuid(player);
        try {
            String current = db.rank(id);
            int curPrio = db.rankPriority(current);
            int targetPrio = db.rankPriority(rank);
            long now = System.currentTimeMillis();
            long weekMs = 7L * 86_400_000L;
            long newExpiry;
            if (curPrio > targetPrio) {
                tell(player, "§cBạn đang có rank cao hơn rank " + rank + ".");
                return;
            }
            if (curPrio == targetPrio) {
                long curExp = db.rankExpiry(id);
                if (curExp <= 0L) {
                    tell(player, "§cBạn đã sở hữu rank §e" + rank + " §cvĩnh viễn rồi.");
                    return;
                }
                newExpiry = Math.max(now, curExp) + weekMs;
            } else {
                newExpiry = now + weekMs;
            }
            if (!economy.withdraw(id, cost, "RANK_PURCHASE_7D:" + rank)) {
                tell(player, "§cBạn cần §6$" + MoneyFormat.compact(cost) + "§c để mua rank §f" + rank + " §c(1 tuần).");
                return;
            }
            db.setRank(id, rank, newExpiry);
            try { Reflect.call(plugin, "refreshPlayerRankDisplay", player); } catch (Exception ignored) { }
            try { Reflect.call(plugin, "playUiSound", player, "entity.player.levelup"); } catch (Exception ignored) { }
            long boughtRate = switch (rank) { case "+" -> Math.max(0L, configLong("shards.per-minute.plus", 2L)); case "++" -> Math.max(0L, configLong("shards.per-minute.double-plus", 5L)); case "+++" -> Math.max(0L, configLong("shards.per-minute.triple-plus", 8L)); default -> 0L; };
            tell(player, "§aĐã mua thành công rank §f" + rank + " §7(thời hạn §e7 ngày§7)§a! Bạn nhận §d+" + boughtRate + " Shard/phút §akhi online.");
            Reflect.call(player, "closeInventory");
        } catch (Exception e) { tell(player, "§cKhông thể nâng cấp rank."); }
    }

    private void requestVndRank(Object player, String rank, int price) {
        UUID id = uuid(player);
        try {
            String current = db.rank(id);
            if (db.rankPriority(current) >= db.rankPriority(rank)) { tell(player, "§cBạn đã có rank này hoặc rank cao hơn."); return; }
            long requestId = db.createRankPurchase(id, String.valueOf(Reflect.call(player, "getName")), rank, price);
            String bank = configString("rank-payment.bank-name", "Chưa cấu hình ngân hàng");
            String account = configString("rank-payment.account-name", "Haven SMP");
            String number = configString("rank-payment.account-number", "CHUA-CAU-HINH");
            String prefix = configString("rank-payment.content-prefix", "HAVEN");
            tell(player, "§aĐã tạo yêu cầu mua rank §e" + rank + " §7(#" + requestId + ")");
            tell(player, "§eChuyển §6" + String.format(Locale.US, "%,d", price) + " VND §etới §f" + bank + " §7- §f" + account + "§e.");
            tell(player, "§eSTK: §f" + number + " §e| Nội dung: §f" + prefix + requestId);
            tell(player, "§7Sau khi chuyển khoản, Admin xác nhận. Rank không tự cấp khi chưa xác minh giao dịch.");
            Reflect.call(player, "closeInventory");
        } catch (Exception e) { tell(player, "§cKhông tạo được yêu cầu thanh toán."); }
    }

    private void purchaseHeart(Object player) {
        if (!life.enabled()) { tell(player, "§cHeart Shop chỉ hoạt động khi LifeSteal Event đang mở."); return; }
        UUID id = uuid(player); long cost = configLong("lifesteal.heart-shop-cost", 5000);
        int current = life.hearts(id); int max = configInt("lifesteal.maximum-hearts", 20);
        if (current >= max) { tell(player, "§cBạn đã đạt giới hạn tim."); return; }
        if (!economy.withdraw(id, cost, "LIFESTEAL_HEART_SHOP")) { tell(player, "§cBạn không đủ tiền. Cần §6$" + MoneyFormat.compact(cost)); return; }
        life.setHearts(id, current + 1);
        tell(player, "§aBạn đã mua thêm 1 tim!"); openHeartShop(player);
    }

    private void openCrate(Object player, String crate) {
        UUID id = uuid(player);
        try {
            if (crateSessions.containsKey(id)) { tell(player, "§cBạn đang mở một crate khác."); return; }
            if (db.keys(id, crate) <= 0) { tell(player, "§cBạn không có chìa khóa " + crate + " crate."); return; }
            if (!db.takeKey(id, crate)) { tell(player, "§cKhông thể sử dụng chìa khóa."); return; }
            crateSessions.put(id, crate);
            Object inv = inventory(CRATE_ANIMATION, 27); fill(inv, 27);
            item(inv, 4, "CHEST", "§6Haven Crate", List.of("§7Đang quay phần thưởng..."));
            item(inv, 13, "AMETHYST_SHARD", "§dĐang mở rương...", List.of("§7Vui lòng chờ một chút"));
            item(inv, 22, "BARRIER", "§cĐang mở...", List.of("§7Không thể thao tác trong lúc mở"));
            open(player, inv);
            animateCrate(id, crate, inv, 0);
        } catch (Exception e) { tell(player, "§cKhông mở được crate. Hãy báo admin."); }
    }

    private void animateCrate(UUID id, String crate, Object inventory, int frame) {
        String[] frames = {"TRIPWIRE_HOOK","GOLD_INGOT","DIAMOND","AMETHYST_SHARD","GOLDEN_APPLE","CHEST"};
        Reflect.scheduleLater(plugin, () -> {
            if (!Objects.equals(crateSessions.get(id), crate)) return;
            Object player = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", id);
            if (player == null) { cancelCrateOpen(id); return; }
            if (frame < frames.length) {
                item(inventory, 13, frames[frame], "§dĐang mở rương" + ".".repeat((frame % 3) + 1), List.of("§7Haven SMP Crate"));
                animateCrate(id, crate, inventory, frame + 1);
                return;
            }
            crateSessions.remove(id);
            try { rewardCrate(player, id, crate); tell(player, "§aĐã mở " + crate + " crate thành công!"); openCrates(player); }
            catch (Exception e) { try { db.addKey(id,crate,1); } catch(Exception ignored) {} tell(player, "§cCó lỗi khi trao thưởng crate; key đã được hoàn lại."); }
        }, Math.max(2, configInt("crates.animation-interval-ticks", 4)));
    }

    public void cancelCrateOpen(UUID id) {
        String crate = crateSessions.remove(id);
        if (crate == null) return;
        try { db.addKey(id, crate, 1); } catch (Exception ignored) { }
    }

    private void rewardCrate(Object player, UUID id, String crate) throws Exception {
        // Transparent, guaranteed bundles: no weighted/random paid loot-box roll.
        String path = "crates." + crate + ".rewards.";
        long money = Math.max(0, configLong(path + "money", crate.equals("rank") ? 1500 : 500));
        int diamonds = Math.max(0, configInt(path + "diamonds", crate.equals("rank") ? 5 : 2));
        int apples = Math.max(0, configInt(path + "apples", crate.equals("rank") ? 2 : 0));
        int food = Math.max(0, configInt(path + "food", crate.equals("rank") ? 0 : 16));
        int shards = Math.max(0, configInt(path + "shards", crate.equals("rank") ? 32 : 8));
        String tool = configString(path + "tool", crate.equals("rank") ? "pickaxe3x3" : "shovel3x3");
        if (money > 0) economy.deposit(id, money, crate.toUpperCase(Locale.ROOT) + "_CRATE");
        if (diamonds > 0) give(player, "DIAMOND", diamonds);
        if (apples > 0) give(player, "GOLDEN_APPLE", apples);
        if (food > 0) give(player, "COOKED_BEEF", food);
        if (shards > 0) db.addShards(id, shards, crate.toUpperCase(Locale.ROOT) + "_CRATE");
        if (!tool.isBlank() && expansion != null && !expansion.give3x3Tool(player, tool)) throw new IllegalStateException("Could not give crate tool");
        tell(player, "§6Phần thưởng bảo đảm: §e$" + MoneyFormat.compact(money) + " §b" + diamonds + " diamond §d" + shards + " shard§6.");
    }

    private static final Map<String, Long> DONUT_KING_SELL_PRICES = createDonutKingSellPrices();

    private static Map<String, Long> createDonutKingSellPrices() {
        Map<String, Long> m = new HashMap<>();
        // Netherite, Ores, Ingots & Gems (DonutSMP & KingSMP economy)
        m.put("NETHERITE_BLOCK", 22500L); m.put("NETHERITE_INGOT", 2500L);
        m.put("NETHERITE_SCRAP", 600L); m.put("ANCIENT_DEBRIS", 550L);
        m.put("DIAMOND_BLOCK", 1080L); m.put("DIAMOND", 120L);
        m.put("EMERALD_BLOCK", 720L); m.put("EMERALD", 80L);
        m.put("GOLD_BLOCK", 225L); m.put("RAW_GOLD_BLOCK", 160L); m.put("GOLD_INGOT", 25L); m.put("RAW_GOLD", 18L); m.put("GOLD_NUGGET", 3L);
        m.put("IRON_BLOCK", 162L); m.put("RAW_IRON_BLOCK", 108L); m.put("IRON_INGOT", 18L); m.put("RAW_IRON", 12L); m.put("IRON_NUGGET", 2L);
        m.put("COPPER_BLOCK", 72L); m.put("RAW_COPPER_BLOCK", 45L); m.put("COPPER_INGOT", 8L); m.put("RAW_COPPER", 5L);
        m.put("COAL_BLOCK", 72L); m.put("COAL", 8L); m.put("CHARCOAL", 6L);
        m.put("LAPIS_BLOCK", 45L); m.put("LAPIS_LAZULI", 5L);
        m.put("REDSTONE_BLOCK", 36L); m.put("REDSTONE", 4L);
        m.put("QUARTZ_BLOCK", 32L); m.put("QUARTZ", 8L);
        m.put("AMETHYST_BLOCK", 60L); m.put("AMETHYST_SHARD", 15L); m.put("AMETHYST_CLUSTER", 35L);

        // Rare & Boss / End / Mob Drops
        m.put("DRAGON_EGG", 10000L); m.put("NETHER_STAR", 5000L); m.put("BEACON", 5500L);
        m.put("ELYTRA", 4000L); m.put("HEAVY_CORE", 3500L); m.put("MACE", 4500L);
        m.put("DRAGON_HEAD", 2500L); m.put("TRIDENT", 1200L); m.put("WITHER_SKELETON_SKULL", 900L);
        m.put("HEART_OF_THE_SEA", 800L); m.put("CONDUIT", 1500L);
        m.put("TOTEM_OF_UNDYING", 600L); m.put("SHULKER_BOX", 450L); m.put("SHULKER_SHELL", 200L);
        m.put("ECHO_SHARD", 250L); m.put("DRAGON_BREATH", 180L);
        m.put("GHAST_TEAR", 120L); m.put("NAUTILUS_SHELL", 120L);
        m.put("BREEZE_ROD", 80L); m.put("WIND_CHARGE", 20L);
        m.put("TURTLE_SCUTE", 60L); m.put("SCUTE", 60L); m.put("ARMADILLO_SCUTE", 45L);
        m.put("PHANTOM_MEMBRANE", 45L); m.put("RABBIT_FOOT", 45L);
        m.put("BLAZE_ROD", 35L); m.put("BLAZE_POWDER", 17L);
        m.put("MAGMA_CREAM", 22L); m.put("ENDER_PEARL", 20L); m.put("ENDER_EYE", 38L);
        m.put("SLIME_BALL", 18L); m.put("SLIME_BLOCK", 162L);
        m.put("HONEY_BOTTLE", 18L); m.put("HONEY_BLOCK", 72L); m.put("HONEYCOMB", 12L); m.put("HONEYCOMB_BLOCK", 48L);
        m.put("GLOW_INK_SAC", 15L); m.put("FERMENTED_SPIDER_EYE", 14L);
        m.put("PRISMARINE_CRYSTALS", 14L); m.put("PRISMARINE_SHARD", 10L);
        m.put("GUNPOWDER", 12L); m.put("TNT", 65L);
        m.put("LEATHER", 10L); m.put("RABBIT_HIDE", 8L); m.put("SPIDER_EYE", 8L);
        m.put("BONE", 6L); m.put("BONE_BLOCK", 18L); m.put("BONE_MEAL", 2L);
        m.put("STRING", 6L); m.put("INK_SAC", 6L); m.put("FEATHER", 4L);
        m.put("ROTTEN_FLESH", 3L); m.put("ARROW", 3L);

        // Farming, Crops & Food (DonutSMP & KingSMP farm meta)
        m.put("ENCHANTED_GOLDEN_APPLE", 5000L); m.put("GOLDEN_APPLE", 150L);
        m.put("GOLDEN_CARROT", 35L); m.put("CAKE", 45L); m.put("HAY_BLOCK", 45L);
        m.put("DRIED_KELP_BLOCK", 36L); m.put("MILK_BUCKET", 25L);
        m.put("CHORUS_FRUIT", 18L); m.put("POPPED_CHORUS_FRUIT", 8L);
        m.put("PUMPKIN_PIE", 18L); m.put("BREAD", 15L); m.put("MUSHROOM_STEW", 15L);
        m.put("NETHER_WART", 14L); m.put("NETHER_WART_BLOCK", 120L);
        m.put("GLOW_BERRIES", 10L); m.put("APPLE", 10L);
        m.put("COOKED_BEEF", 10L); m.put("COOKED_PORKCHOP", 10L); m.put("COOKED_RABBIT", 10L); m.put("COOKED_SALMON", 10L);
        m.put("COOKED_MUTTON", 9L); m.put("COOKED_CHICKEN", 8L); m.put("COOKED_COD", 8L); m.put("BAKED_POTATO", 8L);
        m.put("MELON", 9L); m.put("PUMPKIN", 8L); m.put("CARVED_PUMPKIN", 8L); m.put("JACK_O_LANTERN", 10L);
        m.put("TROPICAL_FISH", 15L); m.put("PUFFERFISH", 20L);
        m.put("BEEF", 5L); m.put("PORKCHOP", 5L); m.put("RABBIT", 5L); m.put("SALMON", 5L);
        m.put("MUTTON", 4L); m.put("CHICKEN", 4L); m.put("COD", 4L);
        m.put("WHEAT", 5L); m.put("CARROT", 5L); m.put("POTATO", 5L); m.put("BEETROOT", 5L);
        m.put("SUGAR_CANE", 5L); m.put("SUGAR", 5L); m.put("CACTUS", 6L);
        m.put("SWEET_BERRIES", 6L); m.put("RED_MUSHROOM", 6L); m.put("BROWN_MUSHROOM", 6L);
        m.put("COCOA_BEANS", 6L); m.put("COOKIE", 4L); m.put("DRIED_KELP", 4L);
        m.put("BAMBOO", 3L); m.put("KELP", 3L); m.put("EGG", 3L); m.put("MELON_SLICE", 2L);

        // Valuable Blocks, Nether & End Materials
        m.put("ENDER_CHEST", 600L); m.put("ENCHANTING_TABLE", 350L); m.put("ANVIL", 450L);
        m.put("SPONGE", 150L); m.put("WET_SPONGE", 140L);
        m.put("CRYING_OBSIDIAN", 75L); m.put("OBSIDIAN", 45L);
        m.put("SEA_LANTERN", 45L); m.put("GLOWSTONE", 30L); m.put("GLOWSTONE_DUST", 7L);
        m.put("END_ROD", 30L); m.put("CHORUS_FLOWER", 45L);
        m.put("MAGMA_BLOCK", 12L); m.put("SOUL_SAND", 10L); m.put("SOUL_SOIL", 10L);
        m.put("CLAY", 20L); m.put("CLAY_BALL", 5L); m.put("BRICKS", 24L); m.put("BRICK", 6L);
        m.put("NETHER_BRICKS", 24L); m.put("NETHER_BRICK", 6L);
        m.put("BOOKSHELF", 25L); m.put("BOOK", 8L); m.put("PAPER", 4L);
        m.put("EXPERIENCE_BOTTLE", 35L); m.put("FIREWORK_ROCKET", 20L);
        return Collections.unmodifiableMap(m);
    }

    private static final Set<String> UNSELLABLE_MATERIALS = Set.of(
            "AIR", "CAVE_AIR", "VOID_AIR", "BEDROCK", "BARRIER",
            "COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK",
            "STRUCTURE_BLOCK", "STRUCTURE_VOID", "JIGSAW", "LIGHT",
            "DEBUG_STICK", "KNOWLEDGE_BOOK", "SPAWNER", "TRIAL_SPAWNER", "VAULT",
            "END_PORTAL_FRAME", "END_PORTAL", "NETHER_PORTAL", "END_GATEWAY",
            "REINFORCED_DEEPSLATE", "BUDDING_AMETHYST", "PETRIFIED_OAK_SLAB", "PLAYER_HEAD"
    );

    public long universalSellPrice(String material) {
        if (material == null) return 0L;
        String upper = material.toUpperCase(Locale.ROOT);
        if (UNSELLABLE_MATERIALS.contains(upper) || upper.endsWith("_SPAWN_EGG")) return 0L;
        long configured = configLong("sell.prices." + upper.toLowerCase(Locale.ROOT), -1L);
        if (configured > 0L) return configured;
        Long mapped = DONUT_KING_SELL_PRICES.get(upper);
        if (mapped != null) return mapped;
        if (upper.endsWith("_LOG") || upper.endsWith("_WOOD") || upper.endsWith("_STEM") || upper.endsWith("_HYPHAE")) return 6L;
        if (upper.endsWith("_ORE")) return 15L;
        if (upper.startsWith("NETHERITE_")) return 2500L;
        if (upper.startsWith("DIAMOND_")) return 150L;
        if (upper.startsWith("IRON_")) return 25L;
        if (upper.startsWith("GOLDEN_")) return 30L;
        if (upper.endsWith("_SHULKER_BOX")) return 450L;
        if (upper.equals("ENCHANTED_BOOK")) return 40L;
        return Math.max(1L, configLong("sell.default-price", 2L));
    }

    private long sellPrice(String material) { return universalSellPrice(material); }

    private void tell(Object player, String msg) { Reflect.call(player, "sendMessage", msg); }
    private boolean give(Object player, String material, int amount) {
        try {
            Object item = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", material), amount);
            Object leftovers = Reflect.call(Reflect.call(player, "getInventory"), "addItem", arrayOf("org.bukkit.inventory.ItemStack", item));
            if (leftovers instanceof Map<?, ?> map && !map.isEmpty()) {
                Object loc = Reflect.call(player, "getLocation");
                Object world = Reflect.call(loc, "getWorld");
                for (Object leftover : map.values()) Reflect.call(world, "dropItemNaturally", loc, leftover);
            }
            return true;
        } catch (Exception ignored) { return false; }
    }

    private Object createShopItemStack(String itemKey, int amount) {
        int safeAmt = Math.max(1, Math.min(64, amount));
        if ("ARROW_OF_SLOW_FALLING".equalsIgnoreCase(itemKey)) {
            Object stack = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", "TIPPED_ARROW"), safeAmt);
            Object meta = Reflect.call(stack, "getItemMeta");
            try {
                Object potionType = Reflect.enumValue("org.bukkit.potion.PotionType", "SLOW_FALLING");
                Reflect.call(meta, "setBasePotionType", potionType);
            } catch (Exception legacy) {
                try {
                    Object potionType = Reflect.enumValue("org.bukkit.potion.PotionType", "SLOW_FALLING");
                    Object potionData = Reflect.construct("org.bukkit.potion.PotionData", potionType);
                    Reflect.call(meta, "setBasePotionData", potionData);
                } catch (Exception ignored) { }
            }
            Reflect.call(stack, "setItemMeta", meta);
            return stack;
        }
        return Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", itemKey), safeAmt);
    }

    private int maxStackForKey(String itemKey) {
        try {
            String matName = "ARROW_OF_SLOW_FALLING".equalsIgnoreCase(itemKey) ? "TIPPED_ARROW" : itemKey;
            Object mat = Reflect.enumValue("org.bukkit.Material", matName);
            int max = ((Number) Reflect.call(mat, "getMaxStackSize")).intValue();
            return Math.max(1, Math.min(64, max));
        } catch (Exception e) {
            return 64;
        }
    }

    private boolean giveShopItem(Object player, String itemKey, int totalAmount) {
        try {
            int maxStack = maxStackForKey(itemKey);
            int remaining = totalAmount;
            while (remaining > 0) {
                int part = Math.min(maxStack, remaining);
                Object stack = createShopItemStack(itemKey, part);
                giveObject(player, stack);
                remaining -= part;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void shopItem(Object inv, int slot, String itemKey, int amount, String name, List<String> lore) {
        try {
            Object stack = createShopItemStack(itemKey, amount);
            Object meta = Reflect.call(stack, "getItemMeta");
            Reflect.call(meta, "setDisplayName", name);
            Reflect.call(meta, "setLore", lore);
            Reflect.call(stack, "setItemMeta", meta);
            Reflect.call(inv, "setItem", slot, stack);
        } catch (Exception ignored) { }
    }

    private String[][] products(String category) {
        return switch (categoryKey(category)) {
            case "end" -> new String[][]{
                    {"ENDER_CHEST", "§5Ender Chest", "2500", "1"},
                    {"ENDER_PEARL", "§3Ender Pearl", "75", "1"},
                    {"END_STONE", "§eEnd Stone", "16", "1"},
                    {"DRAGON_BREATH", "§dDragon's Breath", "1000", "1"},
                    {"END_ROD", "§fEnd Rod", "100", "1"},
                    {"CHORUS_FRUIT", "§dChorus Fruit", "108", "1"},
                    {"POPPED_CHORUS_FRUIT", "§dPopped Chorus Fruit", "24", "1"},
                    {"SHULKER_SHELL", "§dShulker Shell", "350", "1"},
                    {"SHULKER_BOX", "§dShulker Box", "800", "1"}};
            case "nether" -> new String[][]{
                    {"BLAZE_ROD", "§6Blaze Rod", "150", "1"},
                    {"NETHER_WART", "§cNether Wart", "96", "1"},
                    {"GLOWSTONE_DUST", "§eGlowstone Dust", "15", "1"},
                    {"MAGMA_CREAM", "§6Magma Cream", "96", "1"},
                    {"GHAST_TEAR", "§fGhast Tear", "350", "1"},
                    {"QUARTZ", "§fNether Quartz", "30", "1"},
                    {"SOUL_SAND", "§8Soul Sand", "50", "1"},
                    {"MAGMA_BLOCK", "§cMagma Block", "35", "1"},
                    {"CRYING_OBSIDIAN", "§5Crying Obsidian", "150", "1"}};
            case "gear", "crystal" -> new String[][]{
                    {"OBSIDIAN", "§5Obsidian", "100", "1"},
                    {"END_CRYSTAL", "§dEnd Crystal", "250", "1"},
                    {"RESPAWN_ANCHOR", "§5Respawn Anchor", "500", "1"},
                    {"GLOWSTONE", "§eGlowstone", "100", "1"},
                    {"TOTEM_OF_UNDYING", "§6Totem of Undying", "1500", "1"},
                    {"ENDER_PEARL", "§3Ender Pearl", "75", "1"},
                    {"GOLDEN_APPLE", "§6Golden Apple", "250", "1"},
                    {"EXPERIENCE_BOTTLE", "§aBottle o' Enchanting", "100", "1"},
                    {"ARROW_OF_SLOW_FALLING", "§fArrow of Slow Falling", "500", "1"}};
            case "food" -> new String[][]{
                    {"POTATO", "§ePotato", "96", "1"},
                    {"SWEET_BERRIES", "§cSweet Berries", "50", "1"},
                    {"MELON_SLICE", "§cMelon Slice", "36", "1"},
                    {"CARROT", "§6Carrot", "96", "1"},
                    {"APPLE", "§cApple", "25", "1"},
                    {"COOKED_CHICKEN", "§eCooked Chicken", "48", "1"},
                    {"COOKED_BEEF", "§aSteak", "35", "1"},
                    {"GOLDEN_CARROT", "§6Golden Carrot", "120", "1"},
                    {"GOLDEN_APPLE", "§6Golden Apple", "250", "1"}};
            case "shards" -> new String[0][];
            default -> new String[0][];
        };
    }
    private String currentPlaytime(Object player) {
        try { long seconds = db.playtime(uuid(player)); return (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "m"; }
        catch (Exception e) { return "0h 0m"; }
    }

    private String categoryKey(String category) {
        String c = category.toLowerCase(Locale.ROOT).replace("§8shop • ", "").replace("§8haven shop: ", "").trim();
        if (c.contains("nether")) return "nether";
        if (c.equals("gear") || c.contains("crystal") || c.contains("pvp") || c.contains("totem")) return "gear";
        if (c.contains("food") || c.contains("farm")) return "food";
        if (c.contains("end")) return "end";
        if (c.contains("haven tools") || c.contains("tools") || c.equals("amethysttools")) return "tools";
        if (c.equals("spawners") || c.contains("spawner")) return "spawners";
        if (c.contains("shard")) return "shards";
        return c;
    }
    private String shopTitle(String category) {
        return SHOP_CATEGORY_PREFIX + switch (categoryKey(category)) {
            case "nether" -> "Nether"; case "gear", "crystal" -> "Gear"; case "food" -> "Food";
            case "end" -> "End"; case "shards" -> "Shards"; default -> "Market";
        };
    }
    private long shopPrice(String material, long fallback) { return configLong("shop.prices." + material.toLowerCase(Locale.ROOT), fallback); }
    private int shopAmount(String material, int fallback) { return Math.max(1, Math.min(64, configInt("shop.amounts." + material.toLowerCase(Locale.ROOT), fallback))); }
    private long shardBalance(Object player) { try { return db.shardBalance(uuid(player)); } catch (Exception e) { return 0; } }
    private int keys(UUID id, String crate) { try { return db.keys(id, crate); } catch (Exception e) { return 0; } }
    private String safeRank(Object player) { try { return db.rank(uuid(player)); } catch (Exception e) { return "Member"; } }
    private String safePrefix(Object player) { try { return db.rankPrefix(safeRank(player)); } catch (Exception e) { return "§7[Member]"; } }
    private UUID uuid(Object player) { return (UUID) Reflect.call(player, "getUniqueId"); }
    private int configInt(String path, int fallback) { try { return ((Number) Reflect.call(Reflect.call(plugin, "getConfig"), "getInt", path, fallback)).intValue(); } catch (Exception e) { return fallback; } }
    private long configLong(String path, long fallback) { try { return ((Number) Reflect.call(Reflect.call(plugin, "getConfig"), "getLong", path, fallback)).longValue(); } catch (Exception e) { return fallback; } }
    private String configString(String path, String fallback) { try { Object x = Reflect.call(Reflect.call(plugin, "getConfig"), "getString", path, fallback); return x == null ? fallback : String.valueOf(x); } catch (Exception e) { return fallback; } }
    private void fill(Object inv, int size) { for (int i = 0; i < size; i++) item(inv, i, "GRAY_STAINED_GLASS_PANE", "§r", List.of()); }
    private Object inventory(String title, int size) { return Reflect.callStatic("org.bukkit.Bukkit", "createInventory", null, size, title); }
    private void item(Object inv, int slot, String material, String name, List<String> lore) {
        try {
            Object stack = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", material));
            Object meta = Reflect.call(stack, "getItemMeta");
            Reflect.call(meta, "setDisplayName", name); Reflect.call(meta, "setLore", lore);
            Reflect.call(stack, "setItemMeta", meta); Reflect.call(inv, "setItem", slot, stack);
        } catch (Exception ignored) { }
    }
    private Object arrayOf(String type, Object item) { Object a = Array.newInstance(Reflect.type(type), 1); Array.set(a, 0, item); return a; }
    private void open(Object player, Object inv) { Reflect.call(player, "openInventory", inv); }
    private int onlineCount() { Object players = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers"); return players instanceof Collection<?> c ? c.size() : 0; }
    private boolean hasStaff(Object sender) { try { return db.staffLevel(db.rank(uuid(sender))) >= 1; } catch (Exception e) { return false; } }
    private boolean hasAdmin(Object sender) { try { return db.staffLevel(db.rank(uuid(sender))) >= 2; } catch (Exception e) { return false; } }
    private void broadcast(String message) { Reflect.callStatic("org.bukkit.Bukkit", "broadcastMessage", message); }
    private List<String> topHeartLore() {
        List<String> lore = new ArrayList<>();
        try { int i = 1; for (String[] row : life.top(5)) lore.add("§e" + i++ + ". §f" + row[2] + " §c" + row[1] + "❤"); }
        catch (Exception ignored) { }
        if (lore.isEmpty()) lore.add("§7Chưa có dữ liệu"); return lore;
    }
}
