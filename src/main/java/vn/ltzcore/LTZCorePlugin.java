package vn.ltzcore;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import vn.ltzcore.auth.AuthManager;
import vn.ltzcore.core.Reflect;
import vn.ltzcore.economy.EconomyManager;
import vn.ltzcore.gui.GuiManager;
import vn.ltzcore.lifesteal.LifeStealManager;
import vn.ltzcore.storage.Database;
import vn.ltzcore.util.MoneyFormat;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class LTZCorePlugin extends JavaPlugin {
    private Database db;
    private AuthManager auth;
    private EconomyManager economy;
    private LifeStealManager life;
    private GuiManager gui;
    private HavenExpansion expansion;
    private final Map<UUID,TpaRequest> tpaRequests = new ConcurrentHashMap<>();
    private final Map<UUID,Map<String,Boolean>> playerSettingsCache = new ConcurrentHashMap<>();
    private final Map<UUID,long[]> pendingStats = new ConcurrentHashMap<>();
    private final Map<UUID,long[]> cachedBaseStats = new ConcurrentHashMap<>();
    private final Map<UUID,TeamInvite> teamInvites = new ConcurrentHashMap<>();
    private final Set<UUID> teamCreateDrafts = ConcurrentHashMap.newKeySet();
    private final Set<UUID> teamChatToggled = ConcurrentHashMap.newKeySet();
    private final Map<UUID,String> playerTeamNames = new ConcurrentHashMap<>();
    private final Map<UUID,BaitBaseSnapshot> lastBaitBases = new ConcurrentHashMap<>();
    private final List<BaitBaseZone> activeBaitBases = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<UUID,Long> baitAlertCooldowns = new ConcurrentHashMap<>();
    private final Set<UUID> announcedJoins = ConcurrentHashMap.newKeySet();
    private final Map<Long,UUID> spawnedNpcEntities = new ConcurrentHashMap<>();
    private final Map<UUID,Long> npcClickCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID,Long> lobbyAuthPromptAt = new ConcurrentHashMap<>();
    private final Map<UUID,Long> enderChestClickCooldowns = new ConcurrentHashMap<>();
    private volatile boolean spawningHavenNpc = false;
    private final java.util.concurrent.atomic.AtomicInteger motdPingFrame = new java.util.concurrent.atomic.AtomicInteger(0);
    private final Map<UUID,Long> joinedAt = new ConcurrentHashMap<>();
    private final Map<UUID,Object> scoreboards = new ConcurrentHashMap<>();
    private final Map<UUID,Object> objectives = new ConcurrentHashMap<>();
    private final Map<UUID,List<String>> scoreEntries = new ConcurrentHashMap<>();
    private final Map<UUID,Object> staffAttachments = new ConcurrentHashMap<>();
    private final Map<UUID,UUID> rtpOperations = new ConcurrentHashMap<>();
    private final Map<UUID,Object> rtpDestinations = new ConcurrentHashMap<>();
    private final Map<UUID,Object> rtpOrigins = new ConcurrentHashMap<>();
    private final Map<UUID,Long> rtpCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID,Long> combatTaggedUntil = new ConcurrentHashMap<>();
    private final Map<UUID,Long> shardOnlineSince = new ConcurrentHashMap<>();
    private final Map<UUID,Map<String,String[]>> spawnSelections = new ConcurrentHashMap<>();
    private final Map<UUID,Long> spawnProtectionWarnings = new ConcurrentHashMap<>();
    private final Set<UUID> frozenPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanishedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spawnNightVisionPlayers = ConcurrentHashMap.newKeySet();
    private volatile SpawnRegion spawnRegionCache;
    private volatile boolean shardActionBarWarningLogged;
    private record SpawnRegion(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}
    private record TpaRequest(UUID requester, boolean here) {}
    private record TeamInvite(long teamId, String teamName, UUID inviterId, String inviterName, long expiresAt) {}
    private record SavedBlock(int x, int y, int z, String material) {}
    private record BaitBaseSnapshot(String world, int spawnerX, int spawnerY, int spawnerZ, List<SavedBlock> blocks) {}
    private record BaitBaseZone(UUID creator, String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    @Override public void onEnable() {
        saveDefaultConfig();
        // Merge newly introduced default paths into existing user config without overwriting custom values.
        try { Reflect.call(Reflect.call(getConfig(), "options"), "copyDefaults", true); Reflect.call(this, "saveConfig"); } catch (Exception e) { getLogger().warning("Could not merge default config keys: "+e.getMessage()); }
        try { migrateShopPriceProfile(); } catch(Exception e) { getLogger().warning("Shop price migration skipped: "+e.getMessage()); }
        migrateHavenLinks();
        try { saveResource("messages.yml",false); } catch(Exception ignored) {}
        try { saveResource("scoreboard.yml",false); } catch(Exception ignored) {}
        try {
            db = new Database(new File(getDataFolder(), "database.db"));
            loadSpawnRegionCache();
            auth = new AuthManager(db);
            economy = new EconomyManager(db);
            life = new LifeStealManager(this, db,
                    cfgInt("lifesteal.starting-hearts",10), cfgInt("lifesteal.maximum-hearts",20),
                    cfgInt("lifesteal.hearts-per-kill",1), cfgInt("lifesteal.hearts-lost",1),
                    cfgInt("lifesteal.duration-seconds",0));
            gui = new GuiManager(this,db,economy,life,this::awardLifeStealRewards);
            expansion = new HavenExpansion(this, db, economy, this::admin, this::isInSpawnRegion);
            gui.setExpansion(expansion);
            registerListeners();
            expansion.registerListeners();
            Reflect.scheduleRepeating(this,this::updateAllScoreboards,20L,Math.max(20,cfgInt("scoreboard.update-interval-ticks",20)));
            Reflect.scheduleRepeating(this,this::sendLobbyAuthReminders,20L,Math.max(20,cfgInt("lobby.auth-reminder-interval-ticks",100)));
            // One shared 1-second ticker handles shard accrual and the action-bar countdown.
            // It does not create per-player tasks and only persists a reward once a full minute has elapsed.
            Reflect.scheduleRepeating(this,this::updateShardStatusAndActionBars,20L,20L);
            Reflect.scheduleRepeating(this,this::flushAllPendingStats,600L,600L);
            Reflect.scheduleLater(this,this::respawnAllNpcs,40L);
            Reflect.scheduleRepeating(this,this::sweepBlockedMobs,40L,40L);
            try {
                int vanillaSpawnRadius = ((Number) Reflect.callStatic("org.bukkit.Bukkit", "getSpawnRadius")).intValue();
                if (vanillaSpawnRadius > 0) {
                    try {
                        Reflect.callStatic("org.bukkit.Bukkit", "setSpawnRadius", 0);
                        getLogger().info("Disabled vanilla spawn-protection (" + vanillaSpawnRadius + " -> 0) so Members can click NPCs and Ender Chests at Spawn.");
                    } catch (Exception setEx) {
                        getLogger().warning("IMPORTANT: Set spawn-protection=0 in server.properties (currently " + vanillaSpawnRadius + "), otherwise Minecraft blocks Members from clicking NPCs & Ender Chests at Spawn!");
                    }
                }
            } catch (Exception ignored) { }
            getLogger().info("LTZCore 0.5.21-Haven-ACBan enabled. Lobby, SMP resume position, SkinsRestorer and Paragon ACBan integration are ready.");
        } catch (Exception e) {
            getLogger().log(Level.SEVERE,"LTZCore failed to initialize. Check SQLite library download and database permissions.",e);
            Reflect.callStatic("org.bukkit.Bukkit","getPluginManager");
            Reflect.call(Reflect.callStatic("org.bukkit.Bukkit","getPluginManager"),"disablePlugin",this);
        }
    }

    @Override public void onDisable() {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (raw instanceof Iterable<?> players) {
                for (Object p : players) {
                    try {
                        if (p != null && isPlayer(p) && auth != null && auth.isAuthenticated(uuid(p))) {
                            savePlayerSmpLocation(p);
                        }
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
        if (gui != null) {
            try { gui.flushSellInventories(); } catch (Exception ignored) { }
            try { gui.flushEnderChests(); } catch (Exception ignored) { }
        }
        try { flushAllPendingStats(); } catch (Exception ignored) { }
        try { Reflect.call(Reflect.callStatic("org.bukkit.Bukkit","getScheduler"),"cancelTasks",this); } catch(Exception ignored) {}
        if(db!=null) try { db.close(); } catch(Exception e) { getLogger().log(Level.WARNING,"Could not close SQLite cleanly",e); }
        getLogger().info("LTZCore disabled.");
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name=command.getName().toLowerCase(Locale.ROOT);
        boolean player=isPlayer(sender);
        UUID uuid=player?uuid(sender):null;
        if(player && !auth.isAuthenticated(uuid) && !isAuthenticationCommand(name)) {
            send(sender,"§cBạn cần xác thực trước. Dùng /dn <mật khẩu> hoặc /dk <mật khẩu> <xác nhận>."); return true;
        }
        try {
            switch(name) {
                case "dk", "register", "reg", "havenregister", "ltzregister" -> register(sender,args);
                case "dn", "l", "ltzlogin", "login", "havenlogin" -> login(sender,args);
                case "logout" -> {
                    if(!player){send(sender,"Chỉ người chơi mới dùng được lệnh này.");break;}
                    savePlayerSmpLocation(sender);
                    auth.clear(uuid);
                    lobbyAuthPromptAt.remove(uuid);
                    shardOnlineSince.remove(uuid);
                    refreshStaffPermissions(sender);
                    try{Reflect.call(sender,"updateCommands");}catch(Exception ignored){}
                    send(sender,"§eBạn đã đăng xuất.");
                    teleportToLobbySpawn(sender);
                    sendLobbyAuthPrompt(sender);
                }
                case "changepassword" -> changePassword(sender,args);
                case "resetpassword" -> resetPassword(sender,args);
                case "menu" -> { requirePlayer(sender);gui.openMain(sender); }
                case "discord" -> discordCommand(sender);
                case "lifesteal" -> lifeSteal(sender,args);
                case "bal","balance" -> { requirePlayer(sender);send(sender,"§eSố dư: §6$"+MoneyFormat.compact(economy.balance(uuid))); }
                case "pay" -> pay(sender,args);
                case "baltop" -> baltop(sender);
                case "eco","economy","money" -> eco(sender,args);
                case "shop" -> {
                    requirePlayer(sender);
                    if (args.length > 0) gui.openShopCategory(sender, args[0]);
                    else gui.openShop(sender);
                }
                case "sell" -> sell(sender,args);
                case "rank" -> rank(sender,args);
                case "sethome" -> setHome(sender,args);
                case "home" -> home(sender,args);
                case "homes" -> listHomes(sender);
                case "delhome" -> deleteHome(sender,args);
                case "tpa" -> tpa(sender,args);
                case "tpahere" -> tpaHere(sender,args);
                case "tpaccept" -> tpAccept(sender);
                case "tpdeny" -> tpDeny(sender);
                case "spawn" -> teleportSetting(sender,"spawn");
                case "lobby" -> { requirePlayer(sender); savePlayerSmpLocation(sender); teleportToLobbySpawn(sender); }
                case "setlobby", "setlobbyspawn" -> setLobbySpawn(sender);
                case "setspawn" -> setSpawn(sender);
                case "rtp" -> randomTeleport(sender,args);
                case "warp" -> warp(sender,args);
                case "setwarp" -> setWarp(sender,args);
                case "delwarp" -> deleteWarp(sender,args);
                case "code" -> code(sender,args);
                case "redeem" -> redeem(sender,args);
                case "crates", "crate" -> send(sender,"§cHệ thống crate đã được tắt trên Haven SMP.");
                case "daily" -> daily(sender);
                case "playtime" -> playtime(sender);
                case "playreward" -> playtimeReward(sender);
                case "streak" -> streak(sender);
                case "shard","shards" -> shard(sender,args);
                case "giveshard" -> shard(sender,new String[]{"give", args.length>0?args[0]:"", args.length>1?args[1]:""});
                case "shardtop" -> shardTop(sender);
                case "shardshop" -> { requirePlayer(sender); gui.openShopCategory(sender,"shards"); }
                case "heartshop" -> { requirePlayer(sender); gui.openHeartShop(sender); }
                case "bounty" -> bounty(sender,args);
                case "bounties" -> bountyTop(sender,args);
                case "spawnregion", "region" -> spawnRegion(sender,args);
                case "ban" -> punish(sender,args,"BAN");
                case "unban" -> unpunish(sender,args,"BAN");
                case "acban" -> acBanCommand(sender,args);
                case "ackick" -> acKickCommand(sender,args);
                case "acbanreset" -> acBanResetCommand(sender,args);
                case "mute" -> punish(sender,args,"MUTE");
                case "unmute" -> unpunish(sender,args,"MUTE");
                case "freeze" -> freeze(sender,args);
                case "vanish" -> vanish(sender,args);
                case "giveitem" -> giveItem(sender,args);
                case "playerinfo" -> playerInfo(sender,args);
                case "spawner","ah","orders","order","tool" -> expansion.command(sender,name,args);
                case "setting","settings","caidat" -> { requirePlayer(sender); gui.openSettings(sender); }
                case "stats","stat","thongke" -> statsCommand(sender,args);
                case "spec","gmsp" -> specCommand(sender);
                case "gms" -> gmsCommand(sender);
                case "gamemode","gm" -> gamemodeCommand(sender,args);
                case "tp" -> tpCommand(sender,args);
                case "kick" -> kickCommand(sender,args);
                case "invsee" -> invseeCommand(sender,args);
                case "staffchat","sc" -> staffChatCommand(sender,args);
                case "team","teams" -> teamCommand(sender,args);
                case "tc","teamchat" -> teamChatCommand(sender,args);
                case "baitbase","fakebase","trapbase","wizoxbase" -> baitBaseCommand(sender,args);
                case "addstaff","setstaff" -> addStaffCommand(sender,args);
                case "removestaff","delstaff" -> removeStaffCommand(sender,args);
                case "ec","echest","enderchest" -> enderChest(sender,args);
                case "npc" -> npcCommand(sender,args);
                case "ltzcore" -> admin(sender,args);
                default -> send(sender,"§cLệnh chưa được hỗ trợ.");
            }
        } catch (Exception e) {
            getLogger().log(Level.WARNING,"Command /"+name+" failed",e);
            send(sender,"§cĐã xảy ra lỗi. Hãy báo admin và kiểm tra console.");
        }
        return true;
    }

    private void registerListeners() {
        Reflect.registerEvent(this,"org.bukkit.event.server.ServerListPingEvent",this::onServerListPing,"HIGH",false);
        registerProtection("org.bukkit.event.player.PlayerLoginEvent",this::onPlayerLogin);
        try {
            Reflect.registerEvent(this,"org.bukkit.event.player.PlayerJoinEvent",this::autoHideSkinsRestorerLauncherWarning,"LOWEST",false);
        } catch (Exception e) {
            getLogger().warning("Could not register SkinsRestorer warning integration: " + e.getMessage());
        }
        register("org.bukkit.event.player.PlayerJoinEvent",this::onJoin);
        register("org.bukkit.event.player.PlayerQuitEvent",this::onQuit);
        register("org.bukkit.event.player.PlayerMoveEvent",this::onMove);
        register("org.bukkit.event.player.PlayerTeleportEvent",this::onTeleportNightVision);
        register("org.bukkit.event.player.PlayerCommandPreprocessEvent",this::onCommandPreprocess);
        register("org.bukkit.event.player.PlayerCommandSendEvent",this::onCommandSend);
        register("org.bukkit.event.player.AsyncPlayerChatEvent",this::onChat);
        register("org.bukkit.event.player.PlayerInteractEvent",this::lockEvent);
        Reflect.registerEvent(this,"org.bukkit.event.player.PlayerInteractEvent",this::onEnderChestInteract,"LOWEST",false);
        registerProtection("org.bukkit.event.player.PlayerInteractEvent",this::onSpawnProtection);
        register("org.bukkit.event.player.PlayerDropItemEvent",this::lockEvent);
        registerProtection("org.bukkit.event.player.PlayerDropItemEvent",this::onSpawnDrop);
        register("org.bukkit.event.block.BlockBreakEvent",this::lockEvent);
        register("org.bukkit.event.block.BlockPlaceEvent",this::lockEvent);
        registerProtection("org.bukkit.event.block.BlockBreakEvent",this::onSpawnProtection);
        registerProtection("org.bukkit.event.block.BlockPlaceEvent",this::onSpawnProtection);
        registerProtection("org.bukkit.event.block.BlockIgniteEvent",this::onSpawnIgnite);
        registerProtection("org.bukkit.event.player.PlayerBucketEmptyEvent",this::onSpawnProtection);
        registerProtection("org.bukkit.event.player.PlayerBucketFillEvent",this::onSpawnProtection);
        registerProtection("org.bukkit.event.block.BlockBurnEvent",this::onSpawnProtection);
        registerProtection("org.bukkit.event.block.BlockFromToEvent",this::onSpawnFlow);
        registerProtection("org.bukkit.event.block.BlockSpreadEvent",this::onSpawnSpread);
        registerProtection("org.bukkit.event.block.BlockPistonExtendEvent",this::onSpawnPiston);
        registerProtection("org.bukkit.event.block.BlockPistonRetractEvent",this::onSpawnPiston);
        registerProtection("org.bukkit.event.entity.EntityChangeBlockEvent",this::onSpawnEntityBlock);
        registerProtection("org.bukkit.event.entity.EntityExplodeEvent",this::onSpawnExplosion);
        registerProtection("org.bukkit.event.block.BlockExplodeEvent",this::onSpawnExplosion);
        registerProtection("org.bukkit.event.entity.EntityDamageByEntityEvent",this::onSpawnPvp);
        registerProtection("org.bukkit.event.entity.EntityDamageByEntityEvent",this::onTeamFriendlyFire);
        register("org.bukkit.event.entity.EntityDamageByEntityEvent",this::onCombatDamage);
        Reflect.registerEvent(this,"org.bukkit.event.player.PlayerInteractAtEntityEvent",this::onNpcInteract,"LOWEST",false);
        Reflect.registerEvent(this,"org.bukkit.event.player.PlayerArmorStandManipulateEvent",this::onNpcInteract,"LOWEST",false);
        Reflect.registerEvent(this,"org.bukkit.event.player.PlayerInteractEntityEvent",this::onPlayerOrNpcInteract,"LOWEST",false);
        Reflect.registerEvent(this,"org.bukkit.event.entity.EntityDamageByEntityEvent",this::onNpcLeftClick,"LOWEST",false);
        register("org.bukkit.event.world.ChunkLoadEvent",this::onChunkLoadNpcs);
        registerProtection("org.bukkit.event.player.PlayerInteractEntityEvent",this::onSpawnEntityInteract);
        registerProtection("org.bukkit.event.player.PlayerArmorStandManipulateEvent",this::onSpawnEntityInteract);
        registerProtection("org.bukkit.event.hanging.HangingBreakByEntityEvent",this::onSpawnHangingBreak);
        try { Reflect.registerEvent(this,"com.destroystokyo.paper.event.entity.PreCreatureSpawnEvent",this::onPreCreatureSpawn,"LOWEST",false); } catch (Exception ignored) { }
        Reflect.registerEvent(this,"org.bukkit.event.entity.CreatureSpawnEvent",this::onSpawnCreature,"LOWEST",false);
        Reflect.registerEvent(this,"org.bukkit.event.entity.CreatureSpawnEvent",this::onMobSpawnSetting,"LOWEST",false);
        try { Reflect.registerEvent(this,"org.bukkit.event.entity.EntityTargetLivingEntityEvent",this::onEntityTargetProtection,"HIGHEST",false); } catch (Exception ignored) { }
        register("org.bukkit.event.inventory.InventoryClickEvent",this::onInventoryClick);
        register("org.bukkit.event.inventory.InventoryDragEvent",this::onInventoryDrag);
        register("org.bukkit.event.inventory.InventoryCloseEvent",this::onInventoryClose);
        registerProtection("org.bukkit.event.entity.EntityDamageEvent",this::onEntityDamage);
        register("org.bukkit.event.entity.EntityPickupItemEvent",this::onPickup);
        register("org.bukkit.event.inventory.CraftItemEvent",this::onCraftSellLore);
        register("org.bukkit.event.inventory.InventoryOpenEvent",this::onInventoryOpenSellLore);
        register("org.bukkit.event.entity.ItemSpawnEvent",this::onItemSpawnSellLore);
        register("org.bukkit.event.block.BlockDropItemEvent",this::onBlockDropSellLore);
        register("org.bukkit.event.player.PlayerItemHeldEvent",this::onItemHeldSellLore);
        register("org.bukkit.event.inventory.InventoryClickEvent",this::onGlobalClickSellLore);
        register("org.bukkit.event.player.PlayerRespawnEvent",this::onRespawnNightVision);
        register("org.bukkit.event.player.PlayerItemConsumeEvent",this::onConsumeMilkNightVision);
        register("org.bukkit.event.entity.PlayerDeathEvent",this::onDeath);
        register("org.bukkit.event.entity.EntityDeathEvent",this::onEntityDeathStat);
        try { Reflect.registerEvent(this,"org.bukkit.event.block.BlockBreakEvent",this::onBlockBreakStat,"MONITOR",true); } catch (Exception ignored) { }
        try { Reflect.registerEvent(this,"org.bukkit.event.block.BlockBreakEvent",this::onBaitBaseTrigger,"MONITOR",false); } catch (Exception ignored) { }
        try { Reflect.registerEvent(this,"org.bukkit.event.player.PlayerInteractEvent",this::onBaitBaseInteract,"MONITOR",false); } catch (Exception ignored) { }
        try { Reflect.registerEvent(this,"org.bukkit.event.block.BlockPlaceEvent",this::onBlockPlaceStat,"MONITOR",true); } catch (Exception ignored) { }
        register("org.bukkit.event.player.PlayerRespawnEvent",this::onRespawn);
    }
    private void register(String event,java.util.function.Consumer<Object> consumer){try{Reflect.registerEvent(this,event,consumer);}catch(Exception e){getLogger().warning("Could not register listener for "+event+": "+e.getMessage());}}
    private void registerProtection(String event,java.util.function.Consumer<Object> consumer){try{Reflect.registerEvent(this,event,consumer,"HIGHEST",false);}catch(Exception e){getLogger().warning("Could not register protection listener for "+event+": "+e.getMessage());}}

    private void onCombatDamage(Object event) {
        try {
            Object victim = Reflect.call(event, "getEntity");
            Object damager = Reflect.call(event, "getDamager");
            if (!cfgBoolean("combat-log.enabled", true)) return;
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            try { if (((Number) Reflect.call(event, "getFinalDamage")).doubleValue() <= 0.0) return; } catch (Exception ignored) { }
            if (!isPlayer(damager)) { try { Object shooter = Reflect.call(damager, "getShooter"); if (isPlayer(shooter)) damager = shooter; } catch (Exception ignored) { } }
            if (!isPlayer(victim) || !isPlayer(damager)) return;
            UUID victimId = uuid(victim), damagerId = uuid(damager);
            if (!auth.isAuthenticated(victimId) || !auth.isAuthenticated(damagerId)) return;
            if (victimId.equals(damagerId)) return;
            int seconds = Math.max(1, cfgInt("combat-log.tag-seconds", 20));
            // Every valid hit refreshes BOTH players to a fresh 20-second combat window.
            // The shared one-second ticker renders the remaining time in the Action Bar only.
            long until = System.currentTimeMillis() + seconds * 1000L;
            combatTaggedUntil.put(victimId, until);
            combatTaggedUntil.put(damagerId, until);
            refreshStatusActionBar(victim);
            refreshStatusActionBar(damager);
        } catch (Exception ignored) { }
    }

    private void applyCombatLogoutPenalty(Object player, UUID id) {
        Long until = combatTaggedUntil.remove(id);
        if (!cfgBoolean("combat-log.enabled", true) || !cfgBoolean("combat-log.drop-inventory-on-quit", true) || until == null || until <= System.currentTimeMillis()) return;
        try {
            Object location = Reflect.call(player, "getLocation");
            Object world = Reflect.call(location, "getWorld");
            Object inventory = Reflect.call(player, "getInventory");
            Object contents = Reflect.call(inventory, "getStorageContents");
            if (contents instanceof Object[] items) {
                for (Object stack : items) {
                    if (stack == null) continue;
                    Object type = Reflect.call(stack, "getType");
                    if (type == null || String.valueOf(type).equals("AIR")) continue;
                    Reflect.call(world, "dropItemNaturally", location, stack);
                }
            }
            Object armor = Reflect.call(inventory, "getArmorContents");
            if (armor instanceof Object[] items) {
                for (Object stack : items) {
                    if (stack == null) continue;
                    Object type = Reflect.call(stack, "getType");
                    if (type == null || String.valueOf(type).equals("AIR")) continue;
                    Reflect.call(world, "dropItemNaturally", location, stack);
                }
            }
            Object offhand = Reflect.call(inventory, "getItemInOffHand");
            if (offhand != null && !String.valueOf(Reflect.call(offhand, "getType")).equals("AIR")) Reflect.call(world, "dropItemNaturally", location, offhand);
            Reflect.call(inventory, "clear");
            try { Reflect.call(player, "setHealth", 0.0); } catch (Exception ignored) { }
            broadcast("§c§lCOMBAT LOG §f" + name(player) + " §7đã thoát khi đang combat và bị mất toàn bộ đồ.");
        } catch (Exception e) {
            getLogger().warning("Could not apply combat-log penalty for " + name(player) + ": " + e.getMessage());
        }
    }

    private long totalPlaytimeSeconds(UUID id) {
        try {
            long saved = db.playtime(id);
            long sessionStart = joinedAt.getOrDefault(id, System.currentTimeMillis());
            return saved + Math.max(0, (System.currentTimeMillis() - sessionStart) / 1000L);
        } catch (Exception e) { return 0L; }
    }

    private String formatPlaytime(long seconds) {
        long hours = seconds / 3600L, minutes = (seconds % 3600L) / 60L;
        if (hours >= 24) return (hours / 24) + "d " + (hours % 24) + "h";
        return hours + "h " + minutes + "m";
    }

    private String scoreboardTeamName(Object player) {
        try {
            UUID id = uuid(player);
            String cached = playerTeamNames.get(id);
            if (cached == null) {
                String[] t = db.teamOfPlayer(id);
                cached = t == null ? "" : t[1];
                playerTeamNames.put(id, cached);
            }
            return cached.isBlank() ? "§7None" : "§b" + cached;
        } catch (Exception e) { return "§7None"; }
    }

    private void migrateShopPriceProfile() {
        if (cfgInt("shop.price-profile", 0) >= 9) return;
        Map<String, Long> values = new LinkedHashMap<>();
        // Classic DonutSMP per-item shop prices (End, Nether, Gear, Food)
        values.put("ender_chest", 2500L); values.put("ender_pearl", 75L);
        values.put("end_stone", 16L); values.put("dragon_breath", 1000L);
        values.put("end_rod", 100L); values.put("chorus_fruit", 108L);
        values.put("popped_chorus_fruit", 24L); values.put("shulker_shell", 350L);
        values.put("shulker_box", 800L);
        values.put("blaze_rod", 150L); values.put("nether_wart", 96L);
        values.put("glowstone_dust", 15L); values.put("magma_cream", 96L);
        values.put("ghast_tear", 350L); values.put("quartz", 30L);
        values.put("soul_sand", 50L); values.put("magma_block", 35L);
        values.put("crying_obsidian", 150L);
        values.put("obsidian", 100L); values.put("end_crystal", 250L);
        values.put("respawn_anchor", 500L); values.put("glowstone", 100L);
        values.put("totem_of_undying", 1500L); values.put("golden_apple", 250L);
        values.put("experience_bottle", 100L); values.put("arrow_of_slow_falling", 500L);
        values.put("potato", 96L); values.put("sweet_berries", 50L);
        values.put("melon_slice", 36L); values.put("carrot", 96L);
        values.put("apple", 25L); values.put("cooked_chicken", 48L);
        values.put("cooked_beef", 35L); values.put("golden_carrot", 120L);
        try {
            Object config = getConfig();
            for (Map.Entry<String, Long> entry : values.entrySet()) {
                Reflect.call(config, "set", "shop.prices." + entry.getKey(), entry.getValue());
            }
            // Move Shard display off the Action Bar onto the Scoreboard on upgrade.
            Reflect.call(config, "set", "shards.actionbar.enabled", false);
            Reflect.call(config, "set", "scoreboard.update-interval-ticks", 20);
            Reflect.call(config, "set", "spawners.max-stack", 258);
            Reflect.call(config, "set", "spawners.access-mode", "PUBLIC");
            Reflect.call(config, "set", "discord.invite-url", "https://discord.gg/C4Myre2ZP4");
            Reflect.call(config, "set", "sell.default-price", 2L);
            Reflect.call(config, "set", "rtp.generate-chunks", true);
            Reflect.call(config, "set", "rtp.nether-radius", 1000);
            Reflect.call(config, "set", "rtp.nether-min-distance", 150);
            Reflect.call(config, "set", "rtp.end-radius", 2500);
            Reflect.call(config, "set", "rtp.end-min-distance", 1050);
            Reflect.call(config, "set", "motd.enabled", true);
            Reflect.call(config, "set", "motd.center", true);
            Reflect.call(config, "set", "motd.sparkle", true);
            Reflect.call(config, "set", "motd.ip", "havens.mcsmp.club");
            Reflect.call(config, "set", "motd.line1", "<sparkle_l> <gradient:#FFB300:#FFF7C2:#FF8C00:%phase%><bold>HAVEN SMP</bold></gradient> <gray>•</gray> <gradient:#FFE082:#FFFFFF:#FFB300:%phase%>SURVIVAL 1.21</gradient> <sparkle_r>");
            Reflect.call(config, "set", "motd.line2", "<sparkle_r> <gray>IP:</gray> <gradient:#00E5FF:#FFFFFF:#FFD54F:%phase%><bold>%ip%</bold></gradient> <dark_gray>|</dark_gray> <gradient:#FFD54F:#FFF8E1:#FF9800:%phase%>Economy • PvP</gradient> <sparkle_l>");
            Reflect.call(config, "set", "shop.price-profile", 9);
            saveConfig();
        } catch (Exception e) { getLogger().warning("Could not migrate shop prices: " + e.getMessage()); }
    }

    private void migrateHavenLinks() {
        try {
            Object config = getConfig();
            boolean changed = false;
            String currentIp = cfgString("motd.ip", "havens.mcsmp.club");
            String trimmedIp = currentIp == null ? "" : currentIp.trim();
            if (trimmedIp.isEmpty() || trimmedIp.equalsIgnoreCase("haven.mcshost.com") || trimmedIp.equalsIgnoreCase("havens.mcshost.com")) {
                Reflect.call(config, "set", "motd.ip", "havens.mcsmp.club");
                changed = true;
            }
            String currentDiscord = cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4");
            String trimmedDiscord = currentDiscord == null ? "" : currentDiscord.trim();
            if (trimmedDiscord.isEmpty() || trimmedDiscord.equalsIgnoreCase("https://discord.gg/V8XZvaG6WJ")) {
                Reflect.call(config, "set", "discord.invite-url", "https://discord.gg/C4Myre2ZP4");
                changed = true;
            }
            if (changed) saveConfig();
        } catch (Exception e) {
            getLogger().warning("Could not migrate Haven IP/Discord settings: " + e.getMessage());
        }
    }

    private static final String[] MOTD_SHIMMER_PHASES = {"-0.80", "-0.45", "-0.10", "0.25", "0.60", "0.90"};
    private static final String[][] MOTD_SPARKLES = {
            {"<#FFF9C4>✦</#FFF9C4>", "<#FFD54F>✧</#FFD54F>"},
            {"<#FFFFFF>✧</#FFFFFF>", "<#FFE082>✦</#FFE082>"},
            {"<#FFD54F>⋆</#FFD54F>", "<#FFFFFF>✦</#FFFFFF>"},
            {"<#80DEEA>✦</#80DEEA>", "<#FFF9C4>✧</#FFF9C4>"},
            {"<#FFE082>✧</#FFE082>", "<#80DEEA>✦</#80DEEA>"},
            {"<#FFFFFF>✦</#FFFFFF>", "<#FFB300>⋆</#FFB300>"}
    };

    private void onServerListPing(Object event) {
        try {
            if (!cfgBoolean("motd.enabled", true)) return;
            boolean center = cfgBoolean("motd.center", true);
            boolean sparkle = cfgBoolean("motd.sparkle", true);
            String ip = cfgString("motd.ip", "havens.mcsmp.club");

            int frame = sparkle ? Math.floorMod(motdPingFrame.getAndIncrement(), MOTD_SHIMMER_PHASES.length) : 0;
            String phase = sparkle ? MOTD_SHIMMER_PHASES[frame] : "0.00";
            String spLeft = MOTD_SPARKLES[frame][0];
            String spRight = MOTD_SPARKLES[frame][1];

            int online = 0;
            int max = 100;
            try { online = ((Number) Reflect.call(event, "getNumPlayers")).intValue(); } catch (Exception ignored) { }
            try { max = ((Number) Reflect.call(event, "getMaxPlayers")).intValue(); } catch (Exception ignored) { }

            String raw1 = cfgString("motd.line1",
                    "<sparkle_l> <gradient:#FFB300:#FFF7C2:#FF8C00:%phase%><bold>HAVEN SMP</bold></gradient> <gray>•</gray> <gradient:#FFE082:#FFFFFF:#FFB300:%phase%>SURVIVAL 1.21</gradient> <sparkle_r>");
            String raw2 = cfgString("motd.line2",
                    "<sparkle_r> <gray>IP:</gray> <gradient:#00E5FF:#FFFFFF:#FFD54F:%phase%><bold>%ip%</bold></gradient> <dark_gray>|</dark_gray> <gradient:#FFD54F:#FFF8E1:#FF9800:%phase%>Economy • PvP</gradient> <sparkle_l>");

            String l1 = applyMotdPlaceholders(raw1, ip, online, max, phase, spLeft, spRight);
            String l2 = applyMotdPlaceholders(raw2, ip, online, max, phase, spLeft, spRight);

            if (center) {
                l1 = centerMotdLine(l1, 260);
                l2 = centerMotdLine(l2, 260);
            }

            String combined = l1 + "\n" + l2;
            try {
                Object mm = Reflect.callStatic("net.kyori.adventure.text.minimessage.MiniMessage", "miniMessage");
                Object comp = Reflect.call(mm, "deserialize", combined);
                Reflect.call(event, "motd", comp);
                return;
            } catch (Exception ignored) { }

            // Safe legacy fallback if running on a server fork without Paper Adventure MOTD
            String legacy1 = "§e✦ §6§lHAVEN SMP §7• §eSURVIVAL 1.21 §e✦";
            String legacy2 = "§b✧ §7IP: §b§l" + ip + " §8| §eEconomy • PvP §b✧";
            if (center) {
                legacy1 = centerMotdLine(legacy1, 260);
                legacy2 = centerMotdLine(legacy2, 260);
            }
            Reflect.call(event, "setMotd", legacy1 + "\n" + legacy2);
        } catch (Exception ignored) { }
    }

    private String applyMotdPlaceholders(String raw, String ip, int online, int max, String phase, String spLeft, String spRight) {
        String s = raw == null ? "" : raw;
        s = s.replace("%ip%", ip)
                .replace("%online%", String.valueOf(online))
                .replace("%max%", String.valueOf(max))
                .replace("%phase%", phase)
                .replace("<sparkle_l>", spLeft)
                .replace("<sparkle_r>", spRight);
        if (!s.contains("<") && s.contains("&")) {
            s = convertLegacyToMiniMessage(s);
        }
        return s;
    }

    private String convertLegacyToMiniMessage(String input) {
        if (input == null) return "";
        return input.replace('§', '&').replace("&0", "<black>").replace("&1", "<dark_blue>").replace("&2", "<dark_green>")
                .replace("&3", "<dark_aqua>").replace("&4", "<dark_red>").replace("&5", "<dark_purple>")
                .replace("&6", "<gold>").replace("&7", "<gray>").replace("&8", "<dark_gray>")
                .replace("&9", "<blue>").replace("&a", "<green>").replace("&b", "<aqua>")
                .replace("&c", "<red>").replace("&d", "<light_purple>").replace("&e", "<yellow>")
                .replace("&f", "<white>").replace("&l", "<bold>").replace("&o", "<italic>")
                .replace("&n", "<underlined>").replace("&m", "<strikethrough>").replace("&r", "<reset>");
    }

    private String centerMotdLine(String line, int targetPx) {
        int px = measureMinecraftPixels(line);
        if (px <= 0 || px >= targetPx) return line;
        int padSpaces = (targetPx - px) / 8; // 2 sides * 4px per space
        if (padSpaces <= 0) return line;
        return " ".repeat(padSpaces) + line;
    }

    private int measureMinecraftPixels(String text) {
        int total = 0;
        boolean bold = false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '<') {
                int end = text.indexOf('>', i + 1);
                if (end > i) {
                    String tag = text.substring(i + 1, end).toLowerCase(Locale.ROOT).trim();
                    if (tag.equals("bold") || tag.equals("b")) bold = true;
                    else if (tag.equals("/bold") || tag.equals("/b") || tag.equals("reset")) bold = false;
                    i = end;
                    continue;
                }
            }
            if ((c == '§' || c == '&') && i + 1 < len) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                if (code == 'l') bold = true;
                else if (code == 'r' || (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) bold = false;
                i++;
                continue;
            }
            total += minecraftCharPixelWidth(c, bold);
        }
        return total;
    }

    private int minecraftCharPixelWidth(char c, boolean bold) {
        int w = switch (c) {
            case 'i', '!', ':', ';', '|', '.', ',', '\'' -> 2;
            case 'l', '`' -> 3;
            case ' ', 't', 'I', '[', ']', '"' -> 4;
            case 'f', 'k', '<', '>', '(', ')', '{', '}' -> 5;
            case '•', '⋆' -> 4;
            case '✦', '✧', '▸', '▪' -> 6;
            case '@', '~' -> 7;
            default -> 6;
        };
        if (bold && c != ' ') w += 1;
        return w;
    }

    private void onPlayerLogin(Object event) {
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player == null) return;
            UUID id = uuid(player);
            String[] ban = db.activePunishment(id, "BAN");
            if (ban != null) {
                long expiresAt = parseLong(ban[2], 0L);
                String screen = buildBanScreen(ban[1], expiresAt, ban[3]);
                Reflect.call(event, "disallow",
                        Reflect.enumValue("org.bukkit.event.player.PlayerLoginEvent$Result", "KICK_BANNED"),
                        screen);
            }
        } catch (Exception ignored) { }
    }

    private void autoHideSkinsRestorerLauncherWarning(Object event) {
        if (!cfgBoolean("integrations.skinsrestorer.auto-hide-launcher-warning", true)) return;
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !isPlayer(player)) return;
            Object pm = Reflect.callStatic("org.bukkit.Bukkit", "getPluginManager");
            Object srPlugin = pm == null ? null : Reflect.call(pm, "getPlugin", "SkinsRestorer");
            if (srPlugin == null || !Boolean.TRUE.equals(Reflect.call(srPlugin, "isEnabled"))) return;
            UUID id = uuid(player);
            String key = "integration.skinsrestorer.launcher-warning-dismissed." + id;
            if ("1".equals(db.getSetting(key, "0"))) return;
            boolean hadPerm = Boolean.TRUE.equals(Reflect.call(player, "hasPermission", "skinsrestorer.command"));
            Object tempAttachment = null;
            try {
                if (!hadPerm) {
                    tempAttachment = Reflect.call(player, "addAttachment", this);
                    Reflect.call(tempAttachment, "setPermission", "skinsrestorer.command", true);
                    Reflect.call(player, "recalculatePermissions");
                }
                Object dispatched = Reflect.callStatic("org.bukkit.Bukkit", "dispatchCommand", player, "skin notification ignore-cracked-client");
                if (Boolean.TRUE.equals(dispatched)) {
                    db.setting(key, "1");
                    getLogger().fine("Automatically dismissed the SkinsRestorer launcher warning for " + name(player) + ".");
                } else {
                    getLogger().fine("SkinsRestorer notification command was unavailable for " + name(player) + ".");
                }
            } finally {
                if (tempAttachment != null) {
                    try { Reflect.call(tempAttachment, "remove"); } catch (Exception ignored) { }
                    try { Reflect.call(player, "recalculatePermissions"); } catch (Exception ignored) { }
                }
            }
        } catch (Exception e) {
            getLogger().fine("SkinsRestorer launcher warning auto-hide skipped: " + e.getMessage());
        }
    }

    private void onJoin(Object event) {
        try { Reflect.call(event, "setJoinMessage", new Object[]{null}); } catch (Exception ignored) { }
        Object player=Reflect.call(event,"getPlayer"); UUID id=uuid(player); auth.clear(id); refreshStaffPermissions(player); lobbyAuthPromptAt.remove(id); joinedAt.put(id,System.currentTimeMillis()); loadPlayerSettings(id); refreshPlayerTeamCache(id);
        try { cachedBaseStats.put(id, db.playerStats(id)); } catch (Exception ignored) { }
        try {
            String[] ban = db.activePunishment(id,"BAN");
            if (ban != null) {
                Reflect.call(player,"kickPlayer",buildBanScreen(ban[1], parseLong(ban[2], 0L), ban[3]));
                return;
            }
        } catch(Exception ignored) {}
        // Preserve existing registered player's SMP position if server restarted/crashed before onQuit ran.
        // Brand-new unregistered players are NOT saved so their first click on NPC SMP sends them to /setspawn.
        try {
            if (auth.isRegistered(id) && !isLobbyWorld(Reflect.call(player, "getWorld"))) {
                savePlayerSmpLocation(player);
            }
        } catch (Exception ignored) { }
        for (UUID vanished : vanishedPlayers) { Object hidden = Reflect.callStatic("org.bukkit.Bukkit","getPlayer",vanished); if(hidden!=null) try{Reflect.call(player,"hidePlayer",this,hidden);}catch(Exception ignored){} }
        long joinDelay = Math.max(1L, cfgInt("lobby.join-teleport-delay-ticks", 2));
        Reflect.scheduleLater(this, () -> {
            try {
                if (!Boolean.TRUE.equals(Reflect.call(player, "isOnline"))) return;
                teleportToLobbySpawn(player);
                sendLobbyAuthPrompt(player);
            } catch (Exception e) {
                getLogger().warning("Could not place " + name(player) + " in the Lobby: " + e.getMessage());
            }
        }, joinDelay);
        Reflect.scheduleLater(this, () -> {
            try {
                if (Boolean.TRUE.equals(Reflect.call(player, "isOnline")) && !auth.isAuthenticated(id)) {
                    teleportToLobbySpawn(player);
                }
            } catch (Exception e) {
                getLogger().fine("Lobby join teleport retry skipped: " + e.getMessage());
            }
        }, 20L);
        Reflect.scheduleLater(this, () -> syncSpawnNightVision(player), 4L);
        Reflect.scheduleLater(this,()->{try{if(Boolean.TRUE.equals(Reflect.call(player,"isOnline"))&&!auth.isAuthenticated(id))Reflect.call(player,"kickPlayer","§cBạn đã hết thời gian đăng nhập.");}catch(Exception ignored){}},cfgInt("authentication.timeout-seconds",120)*20L);
    }

    private void sendLobbyAuthPrompt(Object player) {
        if (player == null || auth == null) return;
        UUID id = uuid(player);
        if (auth.isAuthenticated(id)) return;
        long now = System.currentTimeMillis();
        long last = lobbyAuthPromptAt.getOrDefault(id, 0L);
        if (now - last < 5000L) return;
        lobbyAuthPromptAt.put(id, now);
        if (isOwnerName(name(player)) && !auth.isRegistered(id)) {
            send(player, "§6Tài khoản Owner Haven SMP chưa được thiết lập. Hãy nhờ console chạy: ltzcore ownerpassword.");
        } else if (auth.isRegistered(id)) {
            send(player, "§6§lHAVEN §8» §eĐăng nhập bằng §a/dn <mật khẩu>§e để tiếp tục.");
        } else {
            send(player, "§6§lHAVEN §8» §eĐăng ký bằng §a/dk <mật khẩu> <xác nhận>§e để bắt đầu.");
        }
    }

    private void sendLobbyAuthReminders() {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (!(raw instanceof Iterable<?> players)) return;
            String lobbyWorld = cfgString("lobby.world", "haven_lobby");
            for (Object player : players) {
                if (player == null || auth.isAuthenticated(uuid(player))) continue;
                Object world = Reflect.call(player, "getWorld");
                if (world != null && String.valueOf(Reflect.call(world, "getName")).equalsIgnoreCase(lobbyWorld)) {
                    sendLobbyAuthPrompt(player);
                }
            }
        } catch (Exception e) {
            getLogger().fine("Lobby auth reminder skipped: " + e.getMessage());
        }
    }

    private boolean isLobbyWorld(Object world) {
        if (world == null) return false;
        try {
            return isLobbyWorldName(String.valueOf(Reflect.call(world, "getName")));
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isLobbyWorldName(String worldName) {
        if (worldName == null || worldName.isBlank()) return false;
        return worldName.equalsIgnoreCase(cfgString("lobby.world", "haven_lobby"));
    }

    private String smpLastLocationKey(UUID id) {
        return "smp.lastloc." + id;
    }

    private void savePlayerSmpLocation(Object player) {
        if (player == null || !isPlayer(player)) return;
        try {
            Object loc = Reflect.call(player, "getLocation");
            saveSmpLocationObject(uuid(player), loc);
        } catch (Exception ignored) { }
    }

    private void saveSmpLocationObject(UUID id, Object loc) {
        if (id == null || loc == null || db == null) return;
        try {
            Object world = Reflect.call(loc, "getWorld");
            if (world == null || isLobbyWorld(world)) return;
            String worldName = String.valueOf(Reflect.call(world, "getName"));
            String encoded = worldName + ";"
                    + number(Reflect.call(loc, "getX")) + ";"
                    + number(Reflect.call(loc, "getY")) + ";"
                    + number(Reflect.call(loc, "getZ")) + ";"
                    + ((Number) Reflect.call(loc, "getYaw")).floatValue() + ";"
                    + ((Number) Reflect.call(loc, "getPitch")).floatValue();
            db.setting(smpLastLocationKey(id), encoded);
        } catch (Exception e) {
            getLogger().warning("Could not save SMP last location: " + e.getMessage());
        }
    }

    private boolean teleportToSavedSmpLocation(Object player) {
        if (player == null || !isPlayer(player) || db == null) return false;
        try {
            String saved = db.getSetting(smpLastLocationKey(uuid(player)), "");
            if (saved == null || saved.isBlank()) return false;
            String[] p = saved.split(";");
            if (p.length < 6) return false;
            String worldName = p[0];
            if (isLobbyWorldName(worldName)) return false;
            Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", worldName);
            if (world == null) return false;
            Object loc = Reflect.construct("org.bukkit.Location",
                    world,
                    Double.parseDouble(p[1]),
                    Double.parseDouble(p[2]),
                    Double.parseDouble(p[3]),
                    Float.parseFloat(p[4]),
                    Float.parseFloat(p[5]));
            if (Boolean.TRUE.equals(Reflect.call(player, "teleport", loc))) {
                send(player, "§aĐã quay lại vị trí cũ tại §eHaven SMP§a!");
                return true;
            }
        } catch (Exception e) {
            getLogger().warning("Could not restore SMP last location: " + e.getMessage());
        }
        return false;
    }

    private boolean enterSmpFromNpc(Object player) {
        if (teleportToSavedSmpLocation(player)) {
            return true;
        }
        boolean ok = teleportToSmpSpawn(player);
        if (ok) {
            savePlayerSmpLocation(player);
        }
        return ok;
    }

    private boolean teleportToLobbySpawn(Object player) {
        if (!cfgBoolean("lobby.enabled", true)) return false;
        try {
            String lobbyWorldName = cfgString("lobby.world", "haven_lobby");
            Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", lobbyWorldName);
            if (world == null) {
                getLogger().warning("Lobby world '" + lobbyWorldName + "' is not loaded. Create/load it before players join.");
                send(player, "§cKhông tìm thấy world Lobby '" + lobbyWorldName + "'. Hãy báo Admin.");
                return false;
            }
            Object targetLoc = null;
            String saved = db.getSetting("lobby.spawn", "");
            if (saved != null && !saved.isBlank()) {
                try {
                    String[] p = saved.split(";", -1);
                    if (p.length >= 6 && p[0].equalsIgnoreCase(lobbyWorldName)) {
                        targetLoc = Reflect.construct("org.bukkit.Location",
                                world,
                                Double.parseDouble(p[1]),
                                Double.parseDouble(p[2]),
                                Double.parseDouble(p[3]),
                                Float.parseFloat(p[4]),
                                Float.parseFloat(p[5]));
                    }
                } catch (Exception ignored) {
                    getLogger().warning("Saved Lobby point is invalid; using the world's spawn instead.");
                }
            }
            if (targetLoc == null) {
                targetLoc = Reflect.call(world, "getSpawnLocation");
            }
            if (Boolean.TRUE.equals(Reflect.call(player, "teleport", targetLoc))) {
                return true;
            }
            send(player, "§cKhông thể dịch chuyển vào Lobby. Hãy báo Admin.");
            return false;
        } catch (Exception e) {
            getLogger().warning("Lobby teleport failed: " + e.getMessage());
            return false;
        }
    }

    private boolean teleportToSmpSpawn(Object player) {
        try {
            String lobbyWorldName = cfgString("lobby.world", "haven_lobby");
            String saved = db.getSetting("spawn", "");
            if (saved != null && !saved.isBlank()) {
                String[] p = saved.split(";");
                if (p.length >= 6 && !p[0].equalsIgnoreCase(lobbyWorldName)) {
                    Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", p[0]);
                    if (world != null) {
                        Object loc = Reflect.construct("org.bukkit.Location",
                                world,
                                Double.parseDouble(p[1]),
                                Double.parseDouble(p[2]),
                                Double.parseDouble(p[3]),
                                Float.parseFloat(p[4]),
                                Float.parseFloat(p[5]));
                        if (Boolean.TRUE.equals(Reflect.call(player, "teleport", loc))) {
                            send(player, "§aĐã vào §eHaven SMP§a. Chúc bạn chơi vui vẻ!");
                            return true;
                        }
                    }
                }
            }
            String smpWorldName = cfgString("smp.spawn-world", "world");
            Object smpWorld = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", smpWorldName);
            if (smpWorld == null) {
                send(player, "§cKhông tìm thấy world SMP '" + smpWorldName + "'. Admin hãy chỉnh smp.spawn-world hoặc dùng /setspawn tại SMP.");
                return false;
            }
            Object spawnLoc = Reflect.call(smpWorld, "getSpawnLocation");
            if (Boolean.TRUE.equals(Reflect.call(player, "teleport", spawnLoc))) {
                send(player, "§aĐã vào §eHaven SMP§a. Chúc bạn chơi vui vẻ!");
                return true;
            }
            send(player, "§cKhông thể dịch chuyển đến spawn SMP.");
            return false;
        } catch (Exception e) {
            getLogger().warning("SMP spawn teleport failed: " + e.getMessage());
            send(player, "§cKhông thể vào spawn SMP. Hãy báo Admin.");
            return false;
        }
    }

    private void showWelcomeNpcMessage(Object player) {
        send(player, "§6§l✦ HAVEN SMP ✦");
        send(player, "§fXin chào §e" + name(player) + "§f, chào mừng bạn đến với Haven!");
        send(player, "§7IP: §b§l" + cfgString("motd.ip", "havens.mcsmp.club"));
        send(player, "§7Discord: §b§n" + cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4"));
        send(player, "§eNhấn NPC §aHAVEN SMP §eđể bắt đầu sinh tồn.");
        send(player, "§7Lệnh nhanh: §f/rtp §8• §f/sell §8• §f/shop §8• §f/menu §8• §f/discord");
        playUiSound(player, "entity.player.levelup");
    }

    private void onQuit(Object event) {
        try { Reflect.call(event, "setQuitMessage", new Object[]{null}); } catch (Exception ignored) { }
        Object player=Reflect.call(event,"getPlayer"); UUID id=uuid(player);
        boolean wasAuthed = auth.isAuthenticated(id);
        if (wasAuthed) {
            savePlayerSmpLocation(player);
        }
        applyCombatLogoutPenalty(player, id);
        auth.clear(id);
        if (wasAuthed && announcedJoins.remove(id) && !vanishedPlayers.contains(id)) {
            String rPrefix = "§7[Member] ";
            try { rPrefix = rankPrefix(db.rank(id)); } catch (Exception ignored) { }
            broadcastJoinQuit("§c« " + rPrefix + "§f" + name(player) + " §7đã rời server.");
        }
        cachedBaseStats.remove(id); scoreboards.remove(id);objectives.remove(id);scoreEntries.remove(id);
        if(gui!=null) { gui.returnOpenSellIfAny(player); gui.cancelCrateOpen(id); gui.cleanupPlayer(id); }
        long joined=joinedAt.getOrDefault(id,System.currentTimeMillis()); joinedAt.remove(id);
        try { db.addPlaytime(id,Math.max(0,(System.currentTimeMillis()-joined)/1000L)); } catch(Exception ignored){}
        tpaRequests.remove(id);tpaRequests.values().removeIf(r -> id.equals(r.requester()));
        playerSettingsCache.remove(id);
        flushPendingStats(id);
        teamInvites.remove(id);
        teamCreateDrafts.remove(id);
        teamChatToggled.remove(id);
        playerTeamNames.remove(id);
        baitAlertCooldowns.remove(id);
        npcClickCooldowns.remove(id);
        lobbyAuthPromptAt.remove(id);
        enderChestClickCooldowns.remove(id);
        spawnProtectionWarnings.remove(id);
        rtpOperations.remove(id);
        rtpDestinations.remove(id);
        rtpOrigins.remove(id);
        rtpCooldowns.remove(id);
        shardOnlineSince.remove(id);
        spawnNightVisionPlayers.remove(id);
        removeStaffPermissions(player);
    }
    private void onMove(Object event) {
        Object player=Reflect.call(event,"getPlayer");
        UUID id = uuid(player);
        if(frozenPlayers.contains(id)) { Reflect.call(event,"setCancelled",true); return; }
        Object from=Reflect.call(event,"getFrom"),to=Reflect.call(event,"getTo");
        if(!auth.isAuthenticated(id)) {
            if(to==null){Reflect.call(event,"setCancelled",true);return;}
            boolean moved=number(Reflect.call(from,"getX"))!=number(Reflect.call(to,"getX"))||number(Reflect.call(from,"getY"))!=number(Reflect.call(to,"getY"))||number(Reflect.call(from,"getZ"))!=number(Reflect.call(to,"getZ"));
            if(moved)Reflect.call(event,"setCancelled",true);
            return;
        }
        if(from!=null && to!=null) {
            int fx=((Number)Reflect.call(from,"getBlockX")).intValue(), tx=((Number)Reflect.call(to,"getBlockX")).intValue();
            int fy=((Number)Reflect.call(from,"getBlockY")).intValue(), ty=((Number)Reflect.call(to,"getBlockY")).intValue();
            int fz=((Number)Reflect.call(from,"getBlockZ")).intValue(), tz=((Number)Reflect.call(to,"getBlockZ")).intValue();
            if(fx!=tx || fy!=ty || fz!=tz) syncSpawnNightVisionAt(player, to);
        }
    }
    private void onTeleportNightVision(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player != null && isPlayer(player)) {
                UUID pid = uuid(player);
                if (auth != null && auth.isAuthenticated(pid)) {
                    Object from = Reflect.call(event, "getFrom");
                    Object to = Reflect.call(event, "getTo");
                    if (from != null && to != null
                            && !isLobbyWorld(Reflect.call(from, "getWorld"))
                            && isLobbyWorld(Reflect.call(to, "getWorld"))) {
                        saveSmpLocationObject(pid, from);
                    }
                }
                Reflect.scheduleLater(this, () -> syncSpawnNightVision(player), 1L);
            }
        } catch (Exception ignored) { }
    }
    private boolean isAuthenticationCommand(String command) {
        if (command == null) return false;
        String root = command.toLowerCase(Locale.ROOT);
        int namespace = root.lastIndexOf(':');
        if (namespace >= 0) root = root.substring(namespace + 1);
        return Set.of("dn", "l", "ltzlogin", "login", "havenlogin",
                "dk", "register", "reg", "ltzregister", "havenregister").contains(root);
    }

    private void onCommandPreprocess(Object event) {
        Object player=Reflect.call(event,"getPlayer");
        String message=String.valueOf(Reflect.call(event,"getMessage"));
        String lower=message.toLowerCase(Locale.ROOT).trim();
        // Resolve the command root independently of arguments and plugin namespace.
        // This keeps LTZCore authentication available even when another plugin owns /login or /register.
        String rawCommand = lower.length() > 1 ? lower.substring(1).trim() : "";
        String commandToken = rawCommand.isEmpty() ? "" : rawCommand.split("\\s+", 2)[0];
        String root = commandToken.substring(commandToken.lastIndexOf(':') + 1);
        if(!auth.isAuthenticated(uuid(player))) {
            if(!isAuthenticationCommand(root)) Reflect.call(event,"setCancelled",true);
            return;
        }
        String[] parts=rawCommand.isEmpty()?new String[0]:rawCommand.split("\\s+");
        if(parts.length==0)return;
        if(!admin(player) && !isPublicSurvivalRoot(root) && !(staff(player) && isStaffRoot(root))) {
            Reflect.call(event,"setCancelled",true);
            send(player,"§cUnknown command.");
            return;
        }
        if(root.equals("lifesteal") && parts.length>1 && Set.of("start","stop","admin","revive","reload").contains(parts[1]) && !admin(player)) {
            Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
        }
        if(root.equals("shard") && parts.length>1 && parts[1].equals("give") && !admin(player)) {
            Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
        }
        if(root.equals("rank") && parts.length>1 && Set.of("create","delete","set","prefix","confirm","pending").contains(parts[1]) && !admin(player)) {
            Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
        }
        if(root.equals("spawner") && parts.length>1 && Set.of("give","reload","remove","panel").contains(parts[1]) && !admin(player)) {
            Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
        }
        if(root.equals("tool") && !admin(player)) {
            Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
        }
        if(root.equals("skin") && parts.length >= 2 && parts[1].equals("reload")) {
            if(parts.length > 2 && !admin(player)) {
                Reflect.call(event,"setCancelled",true); send(player,"§cUnknown command."); return;
            }
            if(parts.length == 2 && isSkinsRestorerEnabled()) {
                Reflect.call(event,"setMessage","/skin update");
            }
        }
    }

    private void onCommandSend(Object event) {
        try {
            Object player=Reflect.call(event,"getPlayer");
            Object raw=Reflect.call(event,"getCommands");
            if(!(raw instanceof Set<?> set)) return;
            @SuppressWarnings("unchecked") Set<Object> commands=(Set<Object>)set;
            if(!auth.isAuthenticated(uuid(player))) {
                commands.removeIf(value -> {
                    String s = String.valueOf(value).toLowerCase(Locale.ROOT);
                    return s.contains(":") || !Set.of("dn", "dk").contains(s);
                });
                return;
            }
            if(admin(player)) return; // Authenticated Admin/Owner sees the full command tree.
            boolean isStaffMember = staff(player);
            commands.removeIf(value -> {
                String s = String.valueOf(value).toLowerCase(Locale.ROOT);
                if (s.contains(":")) return true; // Hide all plugin/minecraft namespaces (ltzcore:*, bukkit:*, etc.)
                return !isMemberTabVisible(s) && !(isStaffMember && isStaffTabVisible(s));
            });
        } catch(Exception ignored) {}
    }

    /** Clean curated TAB list shown to normal Members (like DonutSMP/KingSMP). Extra aliases still work when typed. */
    private boolean isMemberTabVisible(String cmd) {
        return Set.of(
                "shop","sell","ah","order","orders","bal","pay","baltop",
                "rtp","spawn","lobby","home","sethome","homes","delhome","tpa","tpahere","tpaccept","tpdeny","warp",
                "skin","team","tc","stats","setting","menu","rank",
                "shard","shardshop","shardtop","spawner","bounty","bounties",
                "daily","playtime","playreward","redeem","discord","changepassword","logout"
        ).contains(cmd);
    }

    private boolean isStaffTabVisible(String cmd) {
        return Set.of(
                "spec","gms","gm","tp","vanish","invsee","kick","freeze",
                "ban","unban","mute","unmute","playerinfo","sc","ec","baitbase"
        ).contains(cmd);
    }

    private String commandRoot(String command) {
        String root=command.toLowerCase(Locale.ROOT);
        int colon=root.lastIndexOf(':'); if(colon>=0)root=root.substring(colon+1);
        return root;
    }

    private boolean isPublicSurvivalRoot(String root) {
        return Set.of(
                "dk","register","reg","ltzregister","havenregister","dn","l","ltzlogin","login","havenlogin",
                "logout","changepassword","menu","discord","lifesteal",
                "bal","balance","pay","baltop","shop","sell","rank",
                "sethome","home","homes","delhome","tpa","tpahere","tpaccept","tpdeny",
                "spawn","lobby","rtp","warp","daily","playtime","playreward","streak",
                "shard","shardtop","shardshop","heartshop","bounty","bounties",
                "redeem","spawner","ah","orders","order","skin","skins","setting","settings","caidat","stats","stat","thongke","team","teams","tc","teamchat"
        ).contains(root);
    }

    private boolean isStaffRoot(String root) {
        return Set.of(
                "spec","gmsp","gms","gamemode","gm","tp","kick","invsee",
                "staffchat","sc","vanish","freeze","ban","unban","mute","unmute","playerinfo",
                "ec","echest","enderchest","baitbase","fakebase","trapbase","wizoxbase"
        ).contains(root);
    }

    private void onChat(Object event) {
        Object player=Reflect.call(event,"getPlayer");
        UUID pid=uuid(player);
        if(!auth.isAuthenticated(pid)) { Reflect.call(event,"setCancelled",true); return; }
        if(teamCreateDrafts.contains(pid)) {
            Reflect.call(event,"setCancelled",true);
            String msg=String.valueOf(Reflect.call(event,"getMessage")).trim();
            Reflect.scheduleLater(this,()->completeTeamCreateDraft(player,msg),1L);
            return;
        }
        try { if(isPunished(pid,"MUTE")) { Reflect.call(event,"setCancelled",true); send(player,"§cBạn đang bị mute."); return; } } catch(Exception ignored) {}
        if(teamChatToggled.contains(pid)) {
            Reflect.call(event,"setCancelled",true);
            String msg=String.valueOf(Reflect.call(event,"getMessage"));
            Reflect.scheduleLater(this,()->sendTeamChatMessage(player,msg),1L);
            return;
        }
        try {
            String rank=db.rank(uuid(player));
            String prefix=db.rankPrefix(rank).replace("%","%%");
            String format=prefix+" §f"+name(player)+" §8» §f%2$s";
            Reflect.call(event,"setFormat",format);
            if (!staff(player)) {
                Object rec = Reflect.call(event, "getRecipients");
                if (rec instanceof Set<?> set) {
                    UUID senderId = uuid(player);
                    set.removeIf(recipient -> {
                        try {
                            UUID rid = uuid(recipient);
                            return !senderId.equals(rid) && !isPlayerSettingEnabled(rid, "global_chat");
                        } catch (Exception ignored) { return false; }
                    });
                }
            }
        } catch(Exception ignored) {}
    }
    private void lockEvent(Object event) {
        Object player=null;try{player=Reflect.call(event,"getPlayer");}catch(Exception ignored){}
        if(player!=null&&!auth.isAuthenticated(uuid(player)))Reflect.call(event,"setCancelled",true);
    }
    private void onInventoryClick(Object event) {
        Object player=Reflect.call(event,"getWhoClicked");if(!auth.isAuthenticated(uuid(player))){Reflect.call(event,"setCancelled",true);return;}
        gui.handleClick(event);
    }
    private void onInventoryDrag(Object event) {
        Object player=Reflect.call(event,"getWhoClicked");if(!auth.isAuthenticated(uuid(player))){Reflect.call(event,"setCancelled",true);return;}
        boolean handled = gui != null && gui.handleDrag(event);
        if (handled) return;
        try {String title=String.valueOf(Reflect.call(Reflect.call(event,"getView"),"getTitle"));if((gui!=null&&gui.isOurTitle(title))||title.startsWith("§8LTZCore")||title.startsWith("§8Haven SMP")||title.equals(GuiManager.LIFE)||title.equals(GuiManager.ADMIN))Reflect.call(event,"setCancelled",true);}catch(Exception ignored){}
    }
    private void onInventoryClose(Object event) {
        if (gui != null) gui.handleClose(event);
    }
    private void onEntityDamage(Object event) {
        try {
            Object entity=Reflect.call(event,"getEntity");
            if(getNpcIdFromEntity(entity) > 0L) { Reflect.call(event,"setCancelled",true); return; }
            if(isPlayer(entity)&&!auth.isAuthenticated(uuid(entity))){Reflect.call(event,"setCancelled",true);return;}
            // A player inside any protected spawn cuboid is immune to every damage cause.
            if(isPlayer(entity)&&isInSpawnRegion(Reflect.call(entity,"getLocation"))) {
                Reflect.call(event,"setCancelled",true);
            }
        } catch(Exception ignored) {}
    }
    private void onPickup(Object event) {
        try {
            Object entity=Reflect.call(event,"getEntity");
            if(!isPlayer(entity)) return;
            if(!auth.isAuthenticated(uuid(entity))) { Reflect.call(event,"setCancelled",true); return; }
            if(gui != null) {
                Object itemEntity = Reflect.call(event, "getItem");
                if(itemEntity != null) {
                    Object stack = Reflect.call(itemEntity, "getItemStack");
                    gui.applySellUnitLore(stack);
                    Reflect.call(itemEntity, "setItemStack", stack);
                }
            }
        } catch(Exception ignored) {}
    }

    private void onCraftSellLore(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled")) || gui == null) return;
            Object who = Reflect.call(event, "getWhoClicked");
            if (who != null && isPlayer(who)) {
                Reflect.scheduleLater(this, () -> gui.tagPlayerInventorySellLore(who), 1L);
            }
        } catch (Exception ignored) { }
    }

    public void applyItemSellLore(Object stack) {
        if (gui != null && stack != null) gui.applySellUnitLore(stack);
    }

    private void onInventoryOpenSellLore(Object event) {
        try {
            if (gui == null) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player != null && isPlayer(player) && auth.isAuthenticated(uuid(player))) {
                gui.tagPlayerInventorySellLore(player);
                Object view = Reflect.call(event, "getView");
                String title = view == null ? "" : String.valueOf(Reflect.call(view, "getTitle"));
                boolean isPluginMenu = gui.isOurTitle(title) || (expansion != null && expansion.isExpansionTitle(title));
                if (!isPluginMenu) {
                    Object top = Reflect.call(event, "getInventory");
                    if (top != null) {
                        int size = ((Number) Reflect.call(top, "getSize")).intValue();
                        gui.tagInventorySellLore(top, size);
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    private void onItemSpawnSellLore(Object event) {
        try {
            if (gui == null || Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object itemEnt = Reflect.call(event, "getEntity");
            if (itemEnt == null) return;
            Object stack = Reflect.call(itemEnt, "getItemStack");
            if (stack != null) {
                gui.applySellUnitLore(stack);
                Reflect.call(itemEnt, "setItemStack", stack);
            }
        } catch (Exception ignored) { }
    }

    private void onBlockDropSellLore(Object event) {
        try {
            if (gui == null || Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object items = Reflect.call(event, "getItems");
            if (items instanceof Iterable<?> list) {
                for (Object itemEnt : list) {
                    Object stack = Reflect.call(itemEnt, "getItemStack");
                    if (stack != null) {
                        gui.applySellUnitLore(stack);
                        Reflect.call(itemEnt, "setItemStack", stack);
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    private void onItemHeldSellLore(Object event) {
        try {
            if (gui == null) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !auth.isAuthenticated(uuid(player))) return;
            int slot = ((Number) Reflect.call(event, "getNewSlot")).intValue();
            Object inv = Reflect.call(player, "getInventory");
            Object stack = Reflect.call(inv, "getItem", slot);
            if (stack != null) gui.applySellUnitLore(stack);
        } catch (Exception ignored) { }
    }

    private void onGlobalClickSellLore(Object event) {
        try {
            if (gui == null || Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object view = Reflect.call(event, "getView");
            String title = view == null ? "" : String.valueOf(Reflect.call(view, "getTitle"));
            if (gui.isOurTitle(title) || (expansion != null && expansion.isExpansionTitle(title))) return;
            Object who = Reflect.call(event, "getWhoClicked");
            if (who == null || !isPlayer(who) || !auth.isAuthenticated(uuid(who))) return;
            Object current = Reflect.call(event, "getCurrentItem");
            if (current != null) gui.applySellUnitLore(current);
            Object cursor = Reflect.call(event, "getCursor");
            if (cursor != null) gui.applySellUnitLore(cursor);
            Reflect.scheduleLater(this, () -> {
                try {
                    if (Boolean.TRUE.equals(Reflect.call(who, "isOnline"))) {
                        gui.tagPlayerInventorySellLore(who);
                    }
                } catch (Exception ignored) { }
            }, 1L);
        } catch (Exception ignored) { }
    }

    private void onRespawnNightVision(Object event) {
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player != null && isPlayer(player)) {
                Reflect.scheduleLater(this, () -> applyNightVisionSetting(player), 2L);
            }
        } catch (Exception ignored) { }
    }

    private void onConsumeMilkNightVision(Object event) {
        try {
            Object item = Reflect.call(event, "getItem");
            if (item != null && "MILK_BUCKET".equals(String.valueOf(Reflect.call(item, "getType")))) {
                Object player = Reflect.call(event, "getPlayer");
                if (player != null) Reflect.scheduleLater(this, () -> applyNightVisionSetting(player), 2L);
            }
        } catch (Exception ignored) { }
    }
    private void onDeath(Object event) {
        Object victim=Reflect.call(event,"getEntity"); Object killer=null;
        try {
            if (isPlayer(victim) && isPlayerSettingEnabled(uuid(victim), "death_coords")) {
                Object loc = Reflect.call(victim, "getLocation");
                String w = String.valueOf(Reflect.call(Reflect.call(loc, "getWorld"), "getName"));
                int x = ((Number) Reflect.call(loc, "getBlockX")).intValue();
                int y = ((Number) Reflect.call(loc, "getBlockY")).intValue();
                int z = ((Number) Reflect.call(loc, "getBlockZ")).intValue();
                send(victim, "§c☠ §7Tọa độ bạn vừa chết: §f" + w + " §8| §eX: " + x + " Y: " + y + " Z: " + z);
            }
        } catch (Exception ignored) { }
        try { killer=Reflect.call(victim,"getKiller"); } catch(Exception ignored) {}
        try {
            if (isPlayer(victim)) {
                UUID vid = uuid(victim);
                incrementStat(vid, 0, 1, 0, 0, 0);
                if (killer != null && isPlayer(killer) && !uuid(killer).equals(vid)) {
                    incrementStat(uuid(killer), 1, 0, 0, 0, 0);
                }
            }
        } catch (Exception ignored) { }
        life.onKill(killer,victim);
        if(killer!=null) try { long reward=db.claimBounty(uuid(victim),uuid(killer)); if(reward>0) { send(killer,"§6Bạn nhận được bounty §e$"+MoneyFormat.compact(reward)+"§6!"); broadcast("§6[Bounty] §e"+name(killer)+" §7đã nhận §6$"+MoneyFormat.compact(reward)+" §7từ bounty của §f"+name(victim)+"§7."); } } catch(Exception ignored) {}
    }
    private void onRespawn(Object event) { life.onRespawn(Reflect.call(event,"getPlayer")); }

    /** Keep inventory items safe inside the protected spawn: cancel the drop before an item entity is created. */
    private void onSpawnDrop(Object event) {
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !isPlayer(player) || !auth.isAuthenticated(uuid(player))) return;
            if (admin(player) && cfgBoolean("spawn-region.allow-staff-drop", false)) return;
            boolean inside = isInSpawnRegion(Reflect.call(player, "getLocation"));
            try {
                Object dropped = Reflect.call(event, "getItemDrop");
                if (dropped != null) inside = inside || isInSpawnRegion(Reflect.call(dropped, "getLocation"));
            } catch (Exception ignored) { }
            if (!inside) return;
            Reflect.call(event, "setCancelled", true);
            warnSpawnProtection(player, "Ném vật phẩm (đã giữ nguyên trong túi)");
        } catch (Exception e) {
            getLogger().fine("Spawn item-drop protection skipped: " + e.getMessage());
        }
    }

    private void warnSpawnProtection(Object player, String action) {
        if (player == null || !isPlayer(player)) return;
        try {
            UUID id=uuid(player);
            long now=System.currentTimeMillis();
            long previous=spawnProtectionWarnings.getOrDefault(id,0L);
            if(now-previous<1200L) return;
            spawnProtectionWarnings.put(id,now);
            String detail = action.startsWith("Ném vật phẩm")
                    ? "không thể ném đồ trong khu spawn; vật phẩm vẫn được giữ trong túi."
                    : action+" không được phép trong khu vực bảo vệ.";
            send(player,"§c§lHAVEN SPAWN §8» §c"+detail);
        } catch(Exception ignored) { }
    }

    private void onSpawnProtection(Object event) {
        try {
            String eventName=event.getClass().getSimpleName();
            Object player=null;
            try { player=Reflect.call(event,"getPlayer"); } catch(Exception ignored) { }
            if(player!=null && admin(player)) return;

            Object block=null;
            for(String method:List.of("getBlockPlaced","getBlock","getClickedBlock","getBlockClicked")) {
                try { block=Reflect.call(event,method); if(block!=null) break; } catch(Exception ignored) { }
            }
            boolean playerInside=player!=null && isInSpawnRegion(Reflect.call(player,"getLocation"));
            boolean blockInside=block!=null && isInSpawnRegion(Reflect.call(block,"getLocation"));
            boolean protectedAction=playerInside||blockInside;

            if(eventName.equals("PlayerBucketEmptyEvent") || eventName.equals("PlayerBucketFillEvent")) {
                try {
                    Object clicked=Reflect.call(event,"getBlockClicked");
                    Object face=Reflect.call(event,"getBlockFace");
                    Object target=Reflect.call(clicked,"getRelative",face);
                    protectedAction=protectedAction || isInSpawnRegion(Reflect.call(target,"getLocation"));
                } catch(Exception ignored) { }
            }
            if(!protectedAction) return;

            // Allow players to right-click Ender Chests and utility stations inside Spawn without cancellation.
            if(eventName.equals("PlayerInteractEvent") && player!=null && block!=null
                    && String.valueOf(Reflect.call(event,"getAction")).contains("RIGHT_CLICK_BLOCK")) {
                String bType = String.valueOf(Reflect.call(block,"getType"));
                if (Set.of("ENDER_CHEST", "CRAFTING_TABLE", "ANVIL", "CHIPPED_ANVIL", "DAMAGED_ANVIL",
                        "ENCHANTING_TABLE", "GRINDSTONE", "SMITHING_TABLE", "STONECUTTER",
                        "LOOM", "CARTOGRAPHY_TABLE", "BELL").contains(bType)) {
                    boolean sneakingWithItem = Boolean.TRUE.equals(Reflect.call(player, "isSneaking"));
                    if (sneakingWithItem) {
                        Object held = Reflect.call(event, "getItem");
                        sneakingWithItem = held != null && !"AIR".equals(String.valueOf(Reflect.call(held, "getType")));
                    }
                    if (!sneakingWithItem) return;
                }
            }

            // Inside the cuboid, ordinary interaction is disabled too (chests, doors,
            // buttons, entities and item-use). Players can still use commands and GUIs.
            Reflect.call(event,"setCancelled",true);
            if(player!=null) {
                String action=switch(eventName) {
                    case "BlockBreakEvent" -> "Phá block";
                    case "BlockPlaceEvent" -> "Đặt block";
                    case "PlayerBucketEmptyEvent","PlayerBucketFillEvent" -> "Dùng xô";
                    case "PlayerInteractEvent" -> "Tương tác";
                    default -> "Hành động này";
                };
                warnSpawnProtection(player,action);
            }
        } catch(Exception ignored) { }
    }

    private void onSpawnExplosion(Object event) {
        try {
            Object raw = Reflect.call(event,"blockList");
            if (raw instanceof List<?> blocks) {
                @SuppressWarnings("unchecked") List<Object> mutable = (List<Object>) blocks;
                mutable.removeIf(block -> {
                    try { return isInSpawnRegion(Reflect.call(block,"getLocation")); }
                    catch(Exception ignored) { return false; }
                });
            }
        } catch(Exception ignored) { }
    }

    private void onSpawnPvp(Object event) {
        try {
            Object victim=Reflect.call(event,"getEntity");
            if(getNpcIdFromEntity(victim) > 0L) { Reflect.call(event,"setCancelled",true); return; }
            Object damager=Reflect.call(event,"getDamager");
            Object shooter=damager;
            try { Object possible=Reflect.call(damager,"getShooter"); if(possible!=null) shooter=possible; } catch(Exception ignored) { }
            boolean attackerInside=isPlayer(shooter)&&isInSpawnRegion(Reflect.call(shooter,"getLocation"));
            boolean victimInside=isPlayer(victim)&&isInSpawnRegion(Reflect.call(victim,"getLocation"));
            if(attackerInside||victimInside) {
                Reflect.call(event,"setCancelled",true);
                if(isPlayer(shooter)) warnSpawnProtection(shooter,"Tấn công người chơi");
                if(isPlayer(victim)) warnSpawnProtection(victim,"PvP");
            }
        } catch(Exception ignored) { }
    }

    private void onPreCreatureSpawn(Object event) {
        try {
            if (spawningHavenNpc) return;
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object location = Reflect.call(event, "getLocation");
            if (location == null) return;
            String type = String.valueOf(Reflect.call(event, "getType"));
            String reason = String.valueOf(Reflect.call(event, "getReason"));
            if (isInSpawnRegion(location)) {
                if ("ARMOR_STAND".equals(type) && ("CUSTOM".equals(reason) || "DEFAULT".equals(reason))) return;
                Reflect.call(event, "setCancelled", true);
                return;
            }
            if (isNaturalHostileSpawnReason(reason) && isHostileTypeName(type) && shouldBlockHostileMobAt(location)) {
                Reflect.call(event, "setCancelled", true);
            }
        } catch (Exception ignored) { }
    }

    private void onSpawnCreature(Object event) {
        try {
            if (spawningHavenNpc) return;
            Object entity = null;
            try { entity = Reflect.call(event, "getEntity"); } catch (Exception ignored) { }
            if (entity != null) {
                String type = String.valueOf(Reflect.call(entity, "getType"));
                String reason = String.valueOf(Reflect.call(event, "getSpawnReason"));
                if ("ARMOR_STAND".equals(type) && ("CUSTOM".equals(reason) || "DEFAULT".equals(reason))) return;
                if (getNpcIdFromEntity(entity) > 0L) return;
            }
            Object location = Reflect.call(event, "getLocation");
            if (isInSpawnRegion(location)) Reflect.call(event, "setCancelled", true);
        } catch (Exception ignored) { }
    }

    private void onEntityTargetProtection(Object event) {
        try {
            Object target = Reflect.call(event, "getTarget");
            if (target == null || !isPlayer(target)) return;
            Object entity = Reflect.call(event, "getEntity");
            if (isInSpawnRegion(Reflect.call(target, "getLocation"))) {
                Reflect.call(event, "setCancelled", true);
                try { Reflect.call(event, "setTarget", new Object[]{null}); } catch (Exception ignored) { }
                return;
            }
            UUID tid = uuid(target);
            if (auth.isAuthenticated(tid) && !isPlayerSettingEnabled(tid, "mob_spawn") && isHostileMob(entity)) {
                Reflect.call(event, "setCancelled", true);
                try { Reflect.call(event, "setTarget", new Object[]{null}); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
    }

    private void onSpawnFlow(Object event) {
        try {
            Object from=Reflect.call(event,"getBlock"); Object to=Reflect.call(event,"getToBlock");
            if(isInSpawnRegion(Reflect.call(from,"getLocation"))||isInSpawnRegion(Reflect.call(to,"getLocation"))) Reflect.call(event,"setCancelled",true);
        } catch(Exception ignored) { }
    }
    private void onSpawnSpread(Object event) {
        try {
            Object target=Reflect.call(event,"getBlock");
            Object source=Reflect.call(event,"getSource");
            if(isInSpawnRegion(Reflect.call(target,"getLocation"))||isInSpawnRegion(Reflect.call(source,"getLocation"))) Reflect.call(event,"setCancelled",true);
        } catch(Exception ignored) { }
    }

    private void onSpawnPiston(Object event) {
        try {
            Object piston=Reflect.call(event,"getBlock");
            if(isInSpawnRegion(Reflect.call(piston,"getLocation"))) { Reflect.call(event,"setCancelled",true); return; }
            Object raw=Reflect.call(event,"getBlocks");
            Object direction=Reflect.call(event,"getDirection");
            int dx=((Number)Reflect.call(direction,"getModX")).intValue();
            int dy=((Number)Reflect.call(direction,"getModY")).intValue();
            int dz=((Number)Reflect.call(direction,"getModZ")).intValue();
            if(raw instanceof Iterable<?> blocks) for(Object block:blocks) {
                Object loc=Reflect.call(block,"getLocation");
                if(isInSpawnRegion(loc)) { Reflect.call(event,"setCancelled",true); return; }
                Object moved=Reflect.call(block,"getRelative",direction);
                if(isInSpawnRegion(Reflect.call(moved,"getLocation"))) { Reflect.call(event,"setCancelled",true); return; }
                // Retraction pulls blocks in the opposite direction; check both destinations conservatively.
                Object world=Reflect.call(loc,"getWorld");
                int x=(int)Math.floor(number(Reflect.call(loc,"getX")));
                int y=(int)Math.floor(number(Reflect.call(loc,"getY")));
                int z=(int)Math.floor(number(Reflect.call(loc,"getZ")));
                Object opposite=Reflect.call(world,"getBlockAt",x-dx,y-dy,z-dz);
                if(isInSpawnRegion(Reflect.call(opposite,"getLocation"))) { Reflect.call(event,"setCancelled",true); return; }
            }
        } catch(Exception ignored) { }
    }
    private void onSpawnIgnite(Object event) {
        try {
            Object block=Reflect.call(event,"getBlock"); Object igniter=null;
            try { igniter=Reflect.call(event,"getPlayer"); } catch(Exception ignored) { }
            if(igniter!=null&&admin(igniter))return;
            boolean inside=isInSpawnRegion(Reflect.call(block,"getLocation")) || (igniter!=null&&isInSpawnRegion(Reflect.call(igniter,"getLocation")));
            if(inside) { Reflect.call(event,"setCancelled",true); warnSpawnProtection(igniter,"Đốt block"); }
        } catch(Exception ignored) { }
    }

    private void onSpawnEntityBlock(Object event) {
        try { Object block=Reflect.call(event,"getBlock"); if(isInSpawnRegion(Reflect.call(block,"getLocation"))) Reflect.call(event,"setCancelled",true); }
        catch(Exception ignored) { }
    }
    private void onSpawnEntityInteract(Object event) {
        try {
            Object player=Reflect.call(event,"getPlayer");
            Object target=null;
            try { target=Reflect.call(event,"getRightClicked"); } catch(Exception ignored) { }
            String evName = event.getClass().getSimpleName();
            if (target != null && getNpcIdFromEntity(target) > 0L) {
                if (evName.equals("PlayerArmorStandManipulateEvent")) {
                    Reflect.call(event, "setCancelled", true);
                }
                return;
            }
            if(admin(player)) return;
            if (!evName.equals("PlayerArmorStandManipulateEvent") && target != null) {
                if (isPlayer(target) && Boolean.TRUE.equals(Reflect.call(player, "isSneaking"))) return;
            }
            boolean inside=isInSpawnRegion(Reflect.call(player,"getLocation"));
            if(target!=null) inside=inside||isInSpawnRegion(Reflect.call(target,"getLocation"));
            if(inside) { Reflect.call(event,"setCancelled",true); warnSpawnProtection(player,"Tương tác với entity"); }
        } catch(Exception ignored) { }
    }
    private void onSpawnHangingBreak(Object event) {
        try {
            Object remover=Reflect.call(event,"getRemover"); if(remover!=null&&admin(remover)) return;
            Object entity=Reflect.call(event,"getEntity");
            boolean inside=entity!=null&&isInSpawnRegion(Reflect.call(entity,"getLocation"));
            if(remover!=null&&isPlayer(remover)) inside=inside||isInSpawnRegion(Reflect.call(remover,"getLocation"));
            if(inside) { Reflect.call(event,"setCancelled",true); warnSpawnProtection(remover,"Phá vật trang trí"); }
        } catch(Exception ignored) { }
    }

    private boolean isInSpawnRegion(Object location) {
        try {
            SpawnRegion region = spawnRegionCache;
            if (region == null || location == null) return false;
            String world = String.valueOf(Reflect.call(Reflect.call(location,"getWorld"),"getName"));
            if(!world.equalsIgnoreCase(region.world())) return false;
            int x = ((Number)Reflect.call(location,"getBlockX")).intValue();
            int y = ((Number)Reflect.call(location,"getBlockY")).intValue();
            int z = ((Number)Reflect.call(location,"getBlockZ")).intValue();
            boolean fullHeight = cfgBoolean("spawn-region.protect-full-height", true);
            boolean verticalMatch = fullHeight || (y>=region.minY()&&y<=region.maxY());
            return x>=region.minX()&&x<=region.maxX()&&verticalMatch&&z>=region.minZ()&&z<=region.maxZ();
        } catch(Exception e) { return false; }
    }

    private void loadSpawnRegionCache() throws Exception {
        String data=db.getSetting("spawnregion","");
        if(data.isBlank()){spawnRegionCache=null;return;}
        String[] p=data.split(";");
        if(p.length!=7){spawnRegionCache=null;return;}
        int x1=Integer.parseInt(p[1]),y1=Integer.parseInt(p[2]),z1=Integer.parseInt(p[3]);
        int x2=Integer.parseInt(p[4]),y2=Integer.parseInt(p[5]),z2=Integer.parseInt(p[6]);
        spawnRegionCache=new SpawnRegion(p[0],Math.min(x1,x2),Math.min(y1,y2),Math.min(z1,z2),Math.max(x1,x2),Math.max(y1,y2),Math.max(z1,z2));
    }

    private void spawnRegion(CommandSender sender, String[] args) throws Exception {
        if(!admin(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length==0) { send(sender,"§e/region pos1 | pos2 | create | info | clear"); send(sender,"§7Có thể dùng /region create <x1> <y1> <z1> <x2> <y2> <z2>."); return; }
        String sub=args[0].toLowerCase(Locale.ROOT);
        if(sub.equals("clear")||sub.equals("delete")) {
            db.setting("spawnregion",""); spawnRegionCache=null;
            syncAllSpawnNightVision();
            send(sender,"§aĐã xóa vùng bảo vệ spawn."); return;
        }
        if(sub.equals("info")) {
            SpawnRegion r=spawnRegionCache;
            send(sender,r==null?"§cChưa thiết lập vùng spawn.":"§aSpawn region: §f"+r.world()+" X:"+r.minX()+".."+r.maxX()+" Y:"+r.minY()+".."+r.maxY()+" Z:"+r.minZ()+".."+r.maxZ());
            return;
        }
        if(!isPlayer(sender)) { send(sender,"§cLệnh chọn vùng cần chạy trong game."); return; }
        UUID playerId=uuid(sender);
        Map<String,String[]> selection=spawnSelections.computeIfAbsent(playerId,k->new ConcurrentHashMap<>());
        if(sub.equals("pos1")||sub.equals("pos2")) {
            Object loc=Reflect.call(sender,"getLocation"), world=Reflect.call(loc,"getWorld");
            String[] point={String.valueOf(Reflect.call(world,"getName")),String.valueOf(Reflect.call(loc,"getBlockX")),String.valueOf(Reflect.call(loc,"getBlockY")),String.valueOf(Reflect.call(loc,"getBlockZ"))};
            selection.put(sub,point);
            send(sender,"§aĐã chọn §e"+sub+" §atại §f"+point[0]+" "+point[1]+" "+point[2]+" "+point[3]);
            return;
        }
        if(sub.equals("create") && args.length==7) {
            Object world=Reflect.call(Reflect.call(sender,"getLocation"),"getWorld");
            String worldName=String.valueOf(Reflect.call(world,"getName"));
            try {
                String[] a={worldName,args[1],args[2],args[3]};
                String[] b={worldName,args[4],args[5],args[6]};
                saveSpawnRegion(sender,a,b);
            } catch(NumberFormatException ex) { send(sender,"§cTọa độ phải là số nguyên hợp lệ."); }
            return;
        }
        if(sub.equals("create")||sub.equals("save")) {
            if(!selection.containsKey("pos1")||!selection.containsKey("pos2")) { send(sender,"§cHãy chọn /region pos1 và /region pos2 trước."); return; }
            String[] a=selection.get("pos1"),b=selection.get("pos2");
            if(!a[0].equalsIgnoreCase(b[0])) { send(sender,"§cHai vị trí phải thuộc cùng một world."); return; }
            saveSpawnRegion(sender,a,b); return;
        }
        send(sender,"§e/region pos1 | pos2 | create | info | clear");
    }

    private void saveSpawnRegion(CommandSender sender,String[] a,String[] b) throws Exception {
        int x1=Integer.parseInt(a[1]),y1=Integer.parseInt(a[2]),z1=Integer.parseInt(a[3]);
        int x2=Integer.parseInt(b[1]),y2=Integer.parseInt(b[2]),z2=Integer.parseInt(b[3]);
        SpawnRegion region=new SpawnRegion(a[0],Math.min(x1,x2),Math.min(y1,y2),Math.min(z1,z2),Math.max(x1,x2),Math.max(y1,y2),Math.max(z1,z2));
        db.setting("spawnregion",String.join(";",a[0],String.valueOf(x1),String.valueOf(y1),String.valueOf(z1),String.valueOf(x2),String.valueOf(y2),String.valueOf(z2)));
        spawnRegionCache=region;
        int purgedMobs = purgeSpawnRegionMobs();
        syncAllSpawnNightVision();
        send(sender,"§aĐã tạo cuboid bảo vệ spawn thành công.");
        send(sender,"§7World: §f"+region.world()+" §7X: §f"+region.minX()+".."+region.maxX()+" §7Y: §f"+region.minY()+".."+region.maxY()+" §7Z: §f"+region.minZ()+".."+region.maxZ());
        send(sender,"§7Đã bật chặn break/place/interact/PvP/damage/mob spawn trong vùng cho member.");
        if (purgedMobs > 0) send(sender,"§7Đã tự động dọn §e"+purgedMobs+" §7mob có sẵn trong khu Spawn.");
    }

    private boolean isInCombat(UUID id) {
        if (!cfgBoolean("combat-log.enabled", true)) return false;
        Long until = combatTaggedUntil.get(id);
        return until != null && until > System.currentTimeMillis();
    }

    private void onEnderChestInteract(Object event) {
        try {
            if (!cfgBoolean("enderchest.enabled", true) || !cfgBoolean("enderchest.intercept-block", true)) return;
            String action = String.valueOf(Reflect.call(event, "getAction"));
            if (!action.contains("RIGHT_CLICK_BLOCK")) return;
            Object block = Reflect.call(event, "getClickedBlock");
            if (block == null || !"ENDER_CHEST".equals(String.valueOf(Reflect.call(block, "getType")))) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !auth.isAuthenticated(uuid(player))) return;
            if (Boolean.TRUE.equals(Reflect.call(player, "isSneaking"))) {
                Object held = Reflect.call(event, "getItem");
                if (held != null && !"AIR".equals(String.valueOf(Reflect.call(held, "getType")))) return;
            }
            Reflect.call(event, "setCancelled", true);
            UUID pid = uuid(player);
            long now = System.currentTimeMillis();
            if (now - enderChestClickCooldowns.getOrDefault(pid, 0L) < 250L) return;
            enderChestClickCooldowns.put(pid, now);
            if (isInCombat(pid) && !admin(player) && cfgBoolean("enderchest.block-in-combat", true)) {
                send(player, "§cBạn không thể mở Ender Chest khi đang trong combat!");
                return;
            }
            gui.openEnderChest(player, pid, name(player), player, block);
        } catch (Exception e) {
            getLogger().warning("Could not open expanded Ender Chest on interact: " + e.getMessage());
        }
    }

    private void enderChest(CommandSender sender, String[] args) {
        requirePlayer(sender);
        if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
        if (!cfgBoolean("enderchest.enabled", true)) { send(sender, "§cEnder Chest mở rộng đang tắt."); return; }
        if (args.length > 0) {
            if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
            if (online != null) {
                gui.openEnderChest(sender, uuid(online), name(online), online);
            } else {
                Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", args[0]);
                UUID targetId = (UUID) Reflect.call(offline, "getUniqueId");
                gui.openEnderChest(sender, targetId, args[0], null);
            }
            return;
        }
        UUID id = uuid(sender);
        if (isInCombat(id) && !admin(sender) && cfgBoolean("enderchest.block-in-combat", true)) {
            send(sender, "§cBạn không thể mở Ender Chest khi đang trong combat!");
            return;
        }
        gui.openEnderChest(sender, id, name(sender), sender);
    }

    private long shardsPerMinuteForRank(String rank) {
        if (rank == null) return 0L;
        return switch (rank.toLowerCase(Locale.ROOT)) {
            case "+" -> Math.max(0L, cfgLong("shards.per-minute.plus", 2L));
            case "++" -> Math.max(0L, cfgLong("shards.per-minute.double-plus", 5L));
            case "+++" -> Math.max(0L, cfgLong("shards.per-minute.triple-plus", 8L));
            case "staff", "admin", "owner" -> Math.max(0L, cfgLong("shards.per-minute.staff", 8L));
            default -> {
                try { yield db.staffLevel(rank) >= 1 ? Math.max(0L, cfgLong("shards.per-minute.staff", 8L)) : 0L; }
                catch (Exception e) { yield 0L; }
            }
        };
    }

    private boolean isShardEligibleRank(String rank) {
        return shardsPerMinuteForRank(rank) > 0L;
    }

    private void updateShardStatusAndActionBars() {
        try {
            long now = System.currentTimeMillis();
            boolean shardsEnabled = cfgBoolean("shards.enabled", true);
            boolean shardActionBarEnabled = cfgBoolean("shards.actionbar.enabled", false);
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (!(raw instanceof Collection<?> players)) return;
            Set<UUID> eligibleNow = new HashSet<>();
            Map<UUID, Long> grants = new LinkedHashMap<>();
            List<Object> authedPlayers = new ArrayList<>();
            Map<UUID, Long> playerRates = new HashMap<>();
            Map<UUID, Long> playerNextSecs = new HashMap<>();

            for (Object player : players) {
                syncSpawnNightVision(player);
                UUID id = uuid(player);
                if (!auth.isAuthenticated(id)) continue;
                authedPlayers.add(player);
                String rank = db.rank(id);
                long ratePerMin = shardsEnabled ? shardsPerMinuteForRank(rank) : 0L;
                playerRates.put(id, ratePerMin);
                if (ratePerMin > 0L) {
                    eligibleNow.add(id);
                    Long since = shardOnlineSince.putIfAbsent(id, now);
                    if (since == null) since = now;
                    long minutes = Math.max(0L, (now - since) / 60_000L);
                    if (minutes > 0L) {
                        grants.put(id, Math.multiplyExact(minutes, ratePerMin));
                        since = since + minutes * 60_000L;
                        shardOnlineSince.put(id, since);
                    }
                    playerNextSecs.put(id, vn.ltzcore.util.ShardCountdown.secondsUntilNext(since, now));
                }
            }
            if (!grants.isEmpty()) {
                db.addShardsBatch(grants);
            }
            for (Object player : authedPlayers) {
                UUID id = uuid(player);
                long ratePerMin = playerRates.getOrDefault(id, 0L);
                long nextSecs = playerNextSecs.getOrDefault(id, 0L);
                long combatUntil = combatTaggedUntil.getOrDefault(id, 0L);
                if (combatUntil > 0L && combatUntil <= now) {
                    combatTaggedUntil.remove(id, combatUntil);
                    combatUntil = 0L;
                }
                long combatSeconds = combatUntil > now ? (combatUntil - now + 999L) / 1000L : 0L;
                String status = buildStatusActionBar(id, ratePerMin, nextSecs, shardActionBarEnabled, combatSeconds);
                if (!status.isEmpty()) sendActionBar(player, status);
            }
            shardOnlineSince.keySet().removeIf(id -> !eligibleNow.contains(id));
        } catch (Exception e) {
            getLogger().warning("Shard/combat Action Bar ticker failed: " + e.getMessage());
        }
    }

    /** Shard balance and combat countdown share one Action Bar; no shard wallet messages are sent to chat. */
    private String buildStatusActionBar(UUID id, long ratePerMin, long secondsUntilNext, boolean shardActionBarEnabled, long combatSeconds) throws Exception {
        List<String> parts = new ArrayList<>();
        if (shardActionBarEnabled) {
            long balance = db.shardBalance(id);
            String shardText = "§d✦ §fShard: §d" + MoneyFormat.compact(balance);
            if (ratePerMin > 0L) shardText += " §8(§7+" + ratePerMin + " sau §e"
                    + vn.ltzcore.util.ShardCountdown.format(secondsUntilNext) + "§8)";
            parts.add(shardText);
        }
        if (combatSeconds > 0L) parts.add("§c⚔ Combat: §f" + combatSeconds + "s");
        return String.join(" §8| ", parts);
    }

    /** Immediately refreshes the combined Action Bar after login, shard changes or a combat hit. */
    private void notifyShardWallet(Object player, boolean ignoredChat) {
        refreshStatusActionBar(player);
    }

    private void refreshStatusActionBar(Object player) {
        try {
            if (player == null || !isPlayer(player) || !auth.isAuthenticated(uuid(player))) return;
            UUID id = uuid(player);
            long now = System.currentTimeMillis();
            long ratePerMin = cfgBoolean("shards.enabled", true) ? shardsPerMinuteForRank(db.rank(id)) : 0L;
            long next = 0L;
            if (ratePerMin > 0L) {
                Long since = shardOnlineSince.putIfAbsent(id, now);
                if (since == null) since = now;
                next = vn.ltzcore.util.ShardCountdown.secondsUntilNext(since, now);
            }
            long until = combatTaggedUntil.getOrDefault(id, 0L);
            long combatSeconds = until > now ? (until - now + 999L) / 1000L : 0L;
            String status = buildStatusActionBar(id, ratePerMin, next, cfgBoolean("shards.actionbar.enabled", false), combatSeconds);
            if (!status.isEmpty()) sendActionBar(player, status);
        } catch (Exception e) {
            getLogger().fine("Could not refresh status Action Bar: " + e.getMessage());
        }
    }

    /** Sends compact status immediately above the hotbar (Action Bar). */
    private void sendActionBar(Object player, String legacyText) {
        String firstFailure = null;
        try {
            Object serializer = Reflect.callStatic("net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer", "legacySection");
            Object component = Reflect.call(serializer, "deserialize", legacyText);
            Reflect.call(player, "sendActionBar", component);
            return;
        } catch (Exception e) {
            firstFailure = e.getMessage();
        }
        // Paper keeps the Bungee action-bar bridge for compatibility; fall back if Adventure reflection is unavailable.
        try {
            Object spigot = Reflect.call(player, "spigot");
            Object type = Reflect.enumValue("net.md_5.bungee.api.ChatMessageType", "ACTION_BAR");
            Object components = Reflect.callStatic("net.md_5.bungee.api.chat.TextComponent", "fromLegacyText", legacyText);
            Reflect.call(spigot, "sendMessage", type, components);
        } catch (Exception e) {
            if (!shardActionBarWarningLogged) {
                shardActionBarWarningLogged = true;
                getLogger().warning("Could not send Haven status Action Bar. Adventure: " + firstFailure + "; Bungee: " + e.getMessage());
            }
        }
    }

    private record ResolvedTarget(UUID uuid, String name, Object onlinePlayer) {}

    private ResolvedTarget resolvePlayerTarget(String input) {
        if (input == null || input.isBlank()) return null;
        try {
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", input.trim());
            if (online != null) return new ResolvedTarget(uuid(online), name(online), online);
        } catch (Exception ignored) { }
        try {
            String[] found = db.findUserByName(input.trim());
            if (found != null) {
                UUID id = UUID.fromString(found[0]);
                Object online = null;
                try { online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", id); } catch (Exception ignored) { }
                return new ResolvedTarget(id, found[1], online);
            }
        } catch (Exception ignored) { }
        try {
            Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", input.trim());
            if (offline != null && Boolean.TRUE.equals(Reflect.call(offline, "hasPlayedBefore"))) {
                UUID id = (UUID) Reflect.call(offline, "getUniqueId");
                String offName = String.valueOf(Reflect.call(offline, "getName"));
                return new ResolvedTarget(id, (offName == null || "null".equals(offName)) ? input.trim() : offName, null);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private long parseNonNegativeAmount(String input) {
        if (input == null) return -1L;
        String clean = input.trim().replace("$", "").replace(",", "").replace("_", "");
        if ("0".equals(clean)) return 0L;
        return MoneyFormat.parse(input);
    }

    private void eco(CommandSender sender, String[] args) throws Exception {
        if (!admin(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 2) {
            send(sender, "§e/eco <give|take|set|reset|check> <player> [amount]");
            return;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        ResolvedTarget target = resolvePlayerTarget(args[1]);
        if (target == null) {
            send(sender, "§cKhông tìm thấy người chơi §f" + args[1] + "§c.");
            return;
        }
        switch (sub) {
            case "check", "bal", "balance" -> {
                long bal = economy.balance(target.uuid());
                send(sender, "§eMoney của §f" + target.name() + "§e: §a$" + MoneyFormat.compact(bal) + " §7($" + bal + ")");
            }
            case "reset", "clear" -> {
                long old = economy.balance(target.uuid());
                db.setBalance(target.uuid(), 0L);
                if (old > 0L) db.logTransaction(target.uuid(), null, old, "ADMIN_RESET");
                send(sender, "§aĐã xóa toàn bộ Money của §f" + target.name() + " §7(trước đó: $" + MoneyFormat.compact(old) + ")§a.");
                if (target.onlinePlayer() != null) {
                    updateScoreboard(target.onlinePlayer());
                    send(target.onlinePlayer(), "§eSố dư Money của bạn đã được Admin đặt lại về §a$0§e.");
                }
            }
            case "set" -> {
                if (args.length < 3) { send(sender, "§e/eco set <player> <amount>"); return; }
                long amount = parseNonNegativeAmount(args[2]);
                if (amount < 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố tiền không hợp lệ."); return; }
                db.setBalance(target.uuid(), amount);
                db.logTransaction(null, target.uuid(), amount, "ADMIN_SET");
                send(sender, "§aĐã đặt Money của §f" + target.name() + " §athành §6$" + MoneyFormat.compact(amount) + "§a.");
                if (target.onlinePlayer() != null) updateScoreboard(target.onlinePlayer());
            }
            case "give", "add" -> {
                if (args.length < 3) { send(sender, "§e/eco give <player> <amount>"); return; }
                long amount = MoneyFormat.parse(args[2]);
                if (amount <= 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố tiền không hợp lệ."); return; }
                economy.deposit(target.uuid(), amount, "ADMIN_GIVE");
                long nowBal = economy.balance(target.uuid());
                send(sender, "§aĐã cộng §6$" + MoneyFormat.compact(amount) + " §acho §f" + target.name() + " §7(hiện có: $" + MoneyFormat.compact(nowBal) + ")§a.");
                if (target.onlinePlayer() != null) updateScoreboard(target.onlinePlayer());
            }
            case "take", "remove" -> {
                if (args.length < 3) { send(sender, "§e/eco take <player> <amount>"); return; }
                long amount = MoneyFormat.parse(args[2]);
                if (amount <= 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố tiền không hợp lệ."); return; }
                long current = economy.balance(target.uuid());
                long next = Math.max(0L, current - amount);
                db.setBalance(target.uuid(), next);
                if (current - next > 0L) db.logTransaction(target.uuid(), null, current - next, "ADMIN_TAKE");
                send(sender, "§aĐã trừ §6$" + MoneyFormat.compact(current - next) + " §acủa §f" + target.name() + " §7(còn lại: $" + MoneyFormat.compact(next) + ")§a.");
                if (target.onlinePlayer() != null) updateScoreboard(target.onlinePlayer());
            }
            default -> send(sender, "§e/eco <give|take|set|reset|check> <player> [amount]");
        }
    }

    private void shard(CommandSender sender, String[] args) throws Exception {
        if (args.length > 0) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (Set.of("give", "add", "take", "remove", "set", "reset", "clear", "check").contains(sub)) {
                if (!admin(sender)) { send(sender, "§cUnknown command."); return; }
                if (args.length < 2) { send(sender, "§e/shard <give|take|set|reset|check> <player> [amount]"); return; }
                ResolvedTarget target = resolvePlayerTarget(args[1]);
                if (target == null) { send(sender, "§cKhông tìm thấy người chơi §f" + args[1] + "§c."); return; }
                switch (sub) {
                    case "check" -> {
                        long bal = db.shardBalance(target.uuid());
                        send(sender, "§dShard của §f" + target.name() + "§d: §f" + MoneyFormat.compact(bal) + " §7(" + bal + ")");
                    }
                    case "reset", "clear" -> {
                        long old = db.shardBalance(target.uuid());
                        db.setShards(target.uuid(), 0L, "ADMIN_RESET");
                        send(sender, "§aĐã xóa toàn bộ Shard của §f" + target.name() + " §7(trước đó: " + MoneyFormat.compact(old) + ")§a.");
                        if (target.onlinePlayer() != null) { updateScoreboard(target.onlinePlayer()); notifyShardWallet(target.onlinePlayer(), false); }
                    }
                    case "set" -> {
                        if (args.length < 3) { send(sender, "§e/shard set <player> <amount>"); return; }
                        long amount = parseNonNegativeAmount(args[2]);
                        if (amount < 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố lượng không hợp lệ."); return; }
                        db.setShards(target.uuid(), amount, "ADMIN_SET");
                        send(sender, "§aĐã đặt Shard của §f" + target.name() + " §athành §d" + MoneyFormat.compact(amount) + "§a.");
                        if (target.onlinePlayer() != null) { updateScoreboard(target.onlinePlayer()); notifyShardWallet(target.onlinePlayer(), false); }
                    }
                    case "give", "add" -> {
                        if (args.length < 3) { send(sender, "§e/shard give <player> <amount>"); return; }
                        long amount = MoneyFormat.parse(args[2]);
                        if (amount <= 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố lượng không hợp lệ."); return; }
                        db.addShards(target.uuid(), amount, "ADMIN_GIVE");
                        long nowBal = db.shardBalance(target.uuid());
                        send(sender, "§aĐã cộng §d" + MoneyFormat.compact(amount) + " Shard §acho §f" + target.name() + " §7(hiện có: " + MoneyFormat.compact(nowBal) + ")§a.");
                        if (target.onlinePlayer() != null) { updateScoreboard(target.onlinePlayer()); notifyShardWallet(target.onlinePlayer(), false); }
                    }
                    case "take", "remove" -> {
                        if (args.length < 3) { send(sender, "§e/shard take <player> <amount>"); return; }
                        long amount = MoneyFormat.parse(args[2]);
                        if (amount <= 0L || amount > 1_000_000_000_000_000L) { send(sender, "§cSố lượng không hợp lệ."); return; }
                        long next = db.takeShards(target.uuid(), amount, "ADMIN_TAKE");
                        send(sender, "§aĐã trừ Shard của §f" + target.name() + " §7(còn lại: §d" + MoneyFormat.compact(next) + "§7)§a.");
                        if (target.onlinePlayer() != null) { updateScoreboard(target.onlinePlayer()); notifyShardWallet(target.onlinePlayer(), false); }
                    }
                }
                return;
            }
        }
        requirePlayer(sender);
        UUID id = uuid(sender);
        updateScoreboard(sender);
        long bal = db.shardBalance(id);
        long rate = shardsPerMinuteForRank(db.rank(id));
        send(sender, "§d✦ §fShard của bạn: §d" + MoneyFormat.compact(bal) + (rate > 0L ? " §7(§e+" + rate + "/phút§7)" : ""));
    }

    private void shardTop(CommandSender sender) throws Exception {
        if (!isPlayer(sender)) { send(sender, "Lệnh này chỉ dùng trong game."); return; }
        gui.openShardTop(sender);
    }

    private void bounty(CommandSender sender,String[] args) throws Exception {
        requirePlayer(sender);
        if(args.length<2) { send(sender,"§e/bounty <player> <amount> §7(ví dụ 5k, 2.5m, 1b)"); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]);
        if(target==null) { send(sender,"§cMục tiêu cần đang online."); return; }
        long amount=MoneyFormat.parse(args[1]);
        if(amount<Math.max(1,cfgInt("lifesteal.bounty-minimum",100))||amount>1_000_000_000_000L||uuid(target).equals(uuid(sender))) { send(sender,"§cSố tiền không hợp lệ hoặc thấp hơn mức bounty tối thiểu §6$"+cfgInt("lifesteal.bounty-minimum",100)+"§c."); return; }
        if(db.createBounty(uuid(target),uuid(sender),amount)) {
            send(sender,"§aĐã đặt bounty §6$"+MoneyFormat.compact(amount)+" §alên "+name(target)+".");
            send(target,"§cBạn đang bị truy nã! Bounty hiện tại: §6$"+MoneyFormat.compact(db.bountyTotal(uuid(target)))+"§c.");
        } else send(sender,"§cKhông đủ tiền hoặc không thể tạo bounty.");
    }

    private void bountyTop(CommandSender sender,String[] args) throws Exception {
        if(args.length>0) {
            Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[0]); UUID id=(UUID)Reflect.call(target,"getUniqueId");
            send(sender,"§6Bounty của §f"+args[0]+"§6: §e$"+MoneyFormat.compact(db.bountyTotal(id))); return;
        }
        send(sender,"§6§lHAVEN SMP — TOP BOUNTY"); int i=1;
        for(String[] row:db.bountyTop(10)) send(sender,"§e"+i++ +". §f"+row[2]+" §7- §6$"+MoneyFormat.compact(Long.parseLong(row[1])));
    }

    private String formatPunishDuration(long millis) {
        if (millis <= 0L) return "Vĩnh viễn";
        long totalSec = Math.max(1L, (millis + 999L) / 1000L);
        long days = totalSec / 86400L;
        long hours = (totalSec % 86400L) / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append(" ngày ");
        if (hours > 0) sb.append(hours).append(" giờ ");
        if (mins > 0) sb.append(mins).append(" phút ");
        if (sb.length() == 0 && secs > 0) sb.append(secs).append(" giây");
        return sb.toString().trim();
    }

    private String buildBanScreen(String reason, long expiresAt, String staffName) {
        String discordUrl = cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4");
        String durText = expiresAt <= 0L
                ? "Vĩnh viễn"
                : formatPunishDuration(Math.max(1000L, expiresAt - System.currentTimeMillis()));
        String by = (staffName == null || staffName.isBlank()) ? "Staff" : staffName;
        String why = (reason == null || reason.isBlank()) ? "Vi phạm quy định server" : reason;
        return "§c§lBẠN ĐÃ BỊ CẤM KHỎI HAVEN SMP\n\n"
                + "§7Lý do: §f" + why + "\n"
                + "§7Thời gian còn lại: §e" + durText + "\n"
                + "§7Người ban: §f" + by + "\n\n"
                + "§7Nếu muốn kháng cáo, hãy truy cập Discord:\n"
                + "§b§n" + discordUrl;
    }

    private void punish(CommandSender sender,String[] args,String type) throws Exception {
        if(!staff(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length<3) { send(sender,"§e/"+(type.equals("BAN")?"ban":"mute")+" <player> <30m|2h|7d|perm> <lý do>"); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[0]);
        UUID id=(UUID)Reflect.call(target,"getUniqueId");
        String targetDisplay = args[0];
        try {
            Object exact = Reflect.call(target, "getName");
            if (exact != null && !String.valueOf(exact).isBlank()) targetDisplay = String.valueOf(exact);
        } catch (Exception ignored) { }
        if(isPlayer(sender) && db.staffLevel(db.rank(id)) >= db.staffLevel(db.rank(uuid(sender)))) { send(sender,"§cKhông thể phạt người có rank ngang hoặc cao hơn bạn."); return; }
        long duration=parseDuration(args[1]);
        if(duration<0) { send(sender,"§eThời hạn: 30m, 2h, 7d hoặc perm."); return; }
        String reason=String.join(" ",Arrays.copyOfRange(args,2,args.length));
        long expires=duration==0?0:System.currentTimeMillis()+duration;
        String staffName=isPlayer(sender)?name(sender):"CONSOLE";
        db.addPunishment(id,type,reason,expires,staffName);
        Object online=Reflect.callStatic("org.bukkit.Bukkit","getPlayer",id);
        if(type.equals("BAN")) {
            if(online!=null) Reflect.call(online,"kickPlayer",buildBanScreen(reason,expires,staffName));
            String durLabel = formatPunishDuration(duration);
            broadcast("§8§m────────────────────────────────────");
            broadcast("  §c§lTHÔNG BÁO XỬ PHẠT §8• §4BAN");
            broadcast("  §7Người bị ban: §f" + targetDisplay);
            broadcast("  §7Bởi: §e" + staffName);
            broadcast("  §7Lý do: §f" + reason);
            broadcast("  §7Thời gian: §6" + durLabel);
            broadcast("§8§m────────────────────────────────────");
        } else {
            if(online!=null) send(online,"§cBạn đã bị mute (" + formatPunishDuration(duration) + ") bởi §e" + staffName + "§c. Lý do: §f" + reason);
            send(sender,"§aĐã mute §f"+targetDisplay+" §7(" + formatPunishDuration(duration) + ")§a.");
        }
    }

    private void unpunish(CommandSender sender,String[] args,String type) throws Exception {
        if(!staff(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length<1) { send(sender,"§e/"+(type.equals("BAN")?"unban":"unmute")+" <player>"); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[0]); UUID id=(UUID)Reflect.call(target,"getUniqueId");
        send(sender,db.removePunishment(id,type)?"§aĐã gỡ "+type+" cho "+args[0]+".":"§cKhông tìm thấy án phạt.");
    }

    private static final String[] AC_BAN_LADDER = { "3d", "7d", "14d", "30d", "60d", "365d", "perm" };

    private void notifyOwners(String message) {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (raw instanceof Collection<?> players) {
                for (Object p : players) {
                    if (owner(p)) send(p, message);
                }
            }
        } catch (Exception ignored) { }
        getLogger().info(message.replaceAll("§.", ""));
    }

    private UUID resolvePlayerUuid(String input, String[] outName) throws Exception {
        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", input);
        if (online != null) {
            outName[0] = name(online);
            return uuid(online);
        }
        String[] found = db.findUserByName(input);
        if (found != null) {
            outName[0] = found[1];
            return UUID.fromString(found[0]);
        }
        Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", input);
        outName[0] = input;
        try {
            Object exact = Reflect.call(offline, "getName");
            if (exact != null && !String.valueOf(exact).isBlank()) outName[0] = String.valueOf(exact);
        } catch (Exception ignored) { }
        return (UUID) Reflect.call(offline, "getUniqueId");
    }

    private void acBanCommand(CommandSender sender, String[] args) throws Exception {
        if (!owner(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 2) { send(sender, "§e/acban <player> <check>"); return; }

        String[] nameHolder = new String[1];
        UUID id = resolvePlayerUuid(args[0], nameHolder);
        String targetDisplay = nameHolder[0];

        if (db.staffLevel(db.rank(id)) >= 3 || isOwnerName(targetDisplay)) {
            notifyOwners("§8[§cAC§8] §7Bỏ qua lệnh ban nhầm Owner §f" + targetDisplay + "§7.");
            return;
        }

        String checkRaw = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
        String checkLower = checkRaw.toLowerCase(Locale.ROOT);

        String durationToken;
        String publicReason;
        String ownerDetail;

        if (checkLower.contains("totem")) {
            durationToken = cfgString("anticheat.autototem-duration", "8h").trim();
            publicReason = "Phát hiện gian lận (AutoTotem)";
            ownerDetail = "AutoTotem";
        } else {
            String strikeKey = "ac.ban.strikes." + id;
            int strikes = Math.max(0, parseInt(db.getSetting(strikeKey, "0"), 0)) + 1;
            db.setting(strikeKey, String.valueOf(strikes));

            String ladderRaw = cfgString("anticheat.escalation-ladder", "3d,7d,14d,30d,60d,365d,perm");
            List<String> steps = new ArrayList<>();
            for (String part : ladderRaw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) steps.add(trimmed);
            }
            if (steps.isEmpty()) steps = Arrays.asList(AC_BAN_LADDER);
            int idx = Math.min(strikes - 1, steps.size() - 1);
            durationToken = steps.get(idx);

            publicReason = "Phát hiện gian lận (Lần " + strikes + ")";
            ownerDetail = "Lần " + strikes + " | " + checkRaw;
        }

        long duration = parseDuration(durationToken);
        if (duration < 0L) duration = parseDuration("3d");
        long expires = duration == 0L ? 0L : System.currentTimeMillis() + duration;

        db.addPunishment(id, "BAN", publicReason, expires, "Hệ thống");

        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", id);
        if (online != null) {
            Reflect.call(online, "kickPlayer", buildBanScreen(publicReason, expires, "Hệ thống"));
        }

        notifyOwners("§8[§cAC§8] §f" + targetDisplay + " §7bị ban §e" + formatPunishDuration(duration)
                + " §8(§c" + ownerDetail + "§8)");
    }

    private void acKickCommand(CommandSender sender, String[] args) throws Exception {
        if (!owner(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/ackick <player> [check]"); return; }

        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
        if (online == null) return;
        UUID id = uuid(online);
        String targetDisplay = name(online);
        if (db.staffLevel(db.rank(id)) >= 3 || isOwnerName(targetDisplay)) return;

        String checkRaw = args.length >= 2
                ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim()
                : "Mod/Hành vi không hợp lệ";
        Reflect.call(online, "kickPlayer",
                "§c§lHAVEN SMP\n\n§7Phát hiện hành vi hoặc mod không được phép sử dụng.\n§7Nếu bị nhầm, hãy báo lại qua Discord:\n§b§n"
                        + cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4"));

        notifyOwners("§8[§cAC§8] §f" + targetDisplay + " §7bị kick ẩn §8(§e" + checkRaw + "§8)");
    }

    private void acBanResetCommand(CommandSender sender, String[] args) throws Exception {
        if (!owner(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/acbanreset <player> [check|số_lần]"); return; }

        String[] nameHolder = new String[1];
        UUID id = resolvePlayerUuid(args[0], nameHolder);
        String targetDisplay = nameHolder[0];
        String strikeKey = "ac.ban.strikes." + id;

        if (args.length >= 2 && args[1].equalsIgnoreCase("check")) {
            int current = Math.max(0, parseInt(db.getSetting(strikeKey, "0"), 0));
            send(sender, "§8[§cAC§8] §f" + targetDisplay + " §7hiện có §e" + current + " §7lần vi phạm hack.");
            return;
        }

        int newCount = 0;
        if (args.length >= 2) {
            newCount = parseInt(args[1], -1);
            if (newCount < 0 || newCount > 100) {
                send(sender, "§cSố lần phải từ 0 đến 100.");
                return;
            }
        }
        db.setting(strikeKey, String.valueOf(newCount));
        send(sender, "§aĐã đặt số lần vi phạm AC của §f" + targetDisplay + " §avề §e" + newCount + "§a.");
    }

    private boolean isPunished(UUID id,String type) throws Exception { return db.activePunishment(id,type)!=null; }
    private long parseDuration(String token) {
        if(token.equalsIgnoreCase("perm")||token.equals("0")) return 0;
        try { char unit=Character.toLowerCase(token.charAt(token.length()-1)); long n=Long.parseLong(token.substring(0,token.length()-1)); if(n<=0) return -1; return Math.multiplyExact(n,switch(unit){case 's'->1000L;case 'm'->60_000L;case 'h'->3_600_000L;case 'd'->86_400_000L;default->-1L;}); } catch(Exception e) { return -1; }
    }

    private void freeze(CommandSender sender,String[] args) {
        if(!staff(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length<1) { send(sender,"§e/freeze <player>"); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]); if(target==null) { send(sender,"§cNgười chơi không online."); return; }
        try { if(isPlayer(sender) && db.staffLevel(db.rank(uuid(target))) >= db.staffLevel(db.rank(uuid(sender)))) { send(sender,"§cKhông thể freeze người có rank ngang hoặc cao hơn."); return; } } catch(Exception ignored) { }
        UUID id=uuid(target); if(frozenPlayers.add(id)) send(target,"§cBạn đã bị freeze."); else { frozenPlayers.remove(id); send(target,"§aBạn đã được unfreeze."); }
        send(sender,"§aĐã cập nhật trạng thái freeze cho "+name(target)+".");
    }

    private void vanish(CommandSender sender,String[] args) {
        if(!staff(sender)||!isPlayer(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length>0 && !admin(sender)) { send(sender,"§cRank Staff chỉ có thể dùng /vanish cho bản thân."); return; }
        Object target=args.length>0?Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]):sender;
        if(target==null||!isPlayer(target)) { send(sender,"§cNgười chơi không online."); return; }
        UUID id=uuid(target); boolean hide=vanishedPlayers.add(id);
        Object raw=Reflect.callStatic("org.bukkit.Bukkit","getOnlinePlayers");
        if(raw instanceof Collection<?> players) for(Object viewer:players) if(!uuid(viewer).equals(id)) {
            try { if(hide) Reflect.call(viewer,"hidePlayer",this,target); else Reflect.call(viewer,"showPlayer",this,target); } catch(Exception ignored) { }
        }
        send(target,hide?"§7Bạn đã vanish.":"§aBạn đã unvanish.");
    }

    private void giveItem(CommandSender sender,String[] args) {
        if(!admin(sender)||args.length<3) { send(sender,"§cUnknown command."); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]); int amount=parseInt(args[2],-1);
        if(target==null||amount<1||amount>64) { send(sender,"§cNgười chơi hoặc số lượng không hợp lệ."); return; }
        try {
            Object material=Reflect.enumValue("org.bukkit.Material",args[1].toUpperCase(Locale.ROOT));
            Object stack=Reflect.construct("org.bukkit.inventory.ItemStack",material,amount);
            if(gui!=null)gui.applySellUnitLore(stack);
            // Use Inventory#addItem(ItemStack...) through a correctly typed single-element array.
            Object array=java.lang.reflect.Array.newInstance(Reflect.type("org.bukkit.inventory.ItemStack"),1); java.lang.reflect.Array.set(array,0,stack);
            Object leftovers=Reflect.call(Reflect.call(target,"getInventory"),"addItem",array);
            if(leftovers instanceof Map<?,?> map&&!map.isEmpty()) for(Object leftover:map.values()) Reflect.call(Reflect.call(target,"getWorld"),"dropItemNaturally",Reflect.call(target,"getLocation"),leftover);
            send(sender,"§aĐã tặng vật phẩm cho "+name(target)+".");
        } catch(Exception e) { send(sender,"§cMaterial không hợp lệ hoặc không thể giao vật phẩm."); }
    }

    private void playerInfo(CommandSender sender,String[] args) throws Exception {
        if(!staff(sender)) { send(sender,"§cUnknown command."); return; }
        if(args.length<1) { send(sender,"§e/playerinfo <player>"); return; }
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[0]); UUID id=(UUID)Reflect.call(target,"getUniqueId");
        send(sender,"§6Player: §f"+args[0]+" §7UUID: §f"+id);
        send(sender,"§7Rank: "+db.rankPrefix(db.rank(id))+" §7Money: §6$"+MoneyFormat.compact(db.balance(id)));
        send(sender,"§7Homes: §f"+db.homeCount(id)+" §7Playtime: §f"+db.playtime(id)+"s");
    }

    private void register(CommandSender sender,String[] args) {
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới đăng ký được.");return;}
        if(isOwnerName(name(sender))){send(sender,"§cTài khoản Owner chỉ được khởi tạo từ console. Hãy nhờ console chạy lệnh: ltzcore ownerpassword.");return;}
        if(args.length<2){send(sender,"§eCách dùng: /dk <mật khẩu> <xác nhận>");return;}
        AuthManager.Result r=auth.register(uuid(sender),name(sender),args[0],args[1]);
        switch(r){case OK->{UUID sid=uuid(sender);lobbyAuthPromptAt.remove(sid);shardOnlineSince.put(sid,System.currentTimeMillis());refreshStaffPermissions(sender);try{Reflect.call(sender,"updateCommands");}catch(Exception ignored){}send(sender,"§aĐăng ký thành công! Bạn đã đăng nhập.");updateScoreboard(sender);syncAllNameTags();notifyShardWallet(sender, true);life.applyOnJoin(sender);applyNightVisionSetting(sender);gui.tagPlayerInventorySellLore(sender);if(announcedJoins.add(sid)&&!vanishedPlayers.contains(sid)){String rp="§7[Member] ";try{rp=rankPrefix(db.rank(sid));}catch(Exception ignored){}broadcastJoinQuit("§a» "+rp+"§f"+name(sender)+" §7đã vào server.");}send(sender,"§eNhấn NPC §a§lHAVEN SMP §eđể vào thế giới sinh tồn.");}case ALREADY_REGISTERED->send(sender,"§cTài khoản đã đăng ký. Hãy dùng /dn.");case TOO_SHORT->send(sender,"§cMật khẩu cần ít nhất 8 ký tự.");case BAD_PASSWORD->send(sender,"§cHai mật khẩu không trùng nhau.");default->send(sender,"§cKhông thể đăng ký, thử lại sau.");}
    }
    private void login(CommandSender sender,String[] args) {
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới đăng nhập được.");return;}
        if(args.length<1){send(sender,"§eCách dùng: /dn <mật khẩu>");return;}
        AuthManager.Result r=auth.login(uuid(sender),args[0]);
        switch(r){case OK->{
            UUID lid = uuid(sender);
            try { if(isOwnerName(name(sender))) db.setRank(lid,"Owner",0); } catch(Exception ignored) {}
            lobbyAuthPromptAt.remove(lid);
            send(sender,"§aĐăng nhập thành công!");
            refreshStaffPermissions(sender);
            try { Reflect.call(sender,"updateCommands"); } catch(Exception ignored) {}
            shardOnlineSince.put(lid,System.currentTimeMillis());
            updateScoreboard(sender);
            syncAllNameTags();
            notifyShardWallet(sender, true);
            life.applyOnJoin(sender);
            applyNightVisionSetting(sender);
            gui.tagPlayerInventorySellLore(sender);
            if (announcedJoins.add(lid) && !vanishedPlayers.contains(lid)) {
                String rp = "§7[Member] ";
                try { rp = rankPrefix(db.rank(lid)); } catch (Exception ignored) { }
                broadcastJoinQuit("§a» " + rp + "§f" + name(sender) + " §7đã vào server.");
            }
            send(sender,"§eNhấn NPC §a§lHAVEN SMP §eđể vào thế giới sinh tồn.");
        }case NOT_REGISTERED->send(sender,"§cBạn chưa đăng ký. Dùng /dk <mật khẩu> <xác nhận>.");case LOCKED->send(sender,"§cBạn nhập sai quá nhiều. Thử lại sau "+Math.max(1,auth.lockRemaining(uuid(sender))/1000)+" giây.");case BAD_PASSWORD->send(sender,"§cMật khẩu không chính xác.");default->send(sender,"§cKhông thể đăng nhập.");}
    }
    private void changePassword(CommandSender sender,String[] args){if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới dùng được.");return;}if(args.length<2){send(sender,"§e/changepassword <mật khẩu cũ> <mật khẩu mới>");return;}AuthManager.Result r=auth.changePassword(uuid(sender),args[0],args[1]);send(sender,r==AuthManager.Result.OK?"§aĐã đổi mật khẩu.":r==AuthManager.Result.TOO_SHORT?"§cMật khẩu mới cần ít nhất 8 ký tự.":"§cKhông đổi được mật khẩu. Kiểm tra mật khẩu cũ.");}
    private void resetPassword(CommandSender sender,String[] args){if(!admin(sender)){send(sender,"§cBạn không có quyền.");return;}if(args.length<2){send(sender,"§e/resetpassword <player> <mật khẩu mới>");return;}Object offline=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[0]);UUID id=(UUID)Reflect.call(offline,"getUniqueId");AuthManager.Result r=auth.adminReset(id,args[1]);send(sender,r==AuthManager.Result.OK?"§aĐã reset mật khẩu.":"§cKhông thể reset mật khẩu.");}

    private void lifeSteal(CommandSender sender,String[] args) throws Exception {
        if(args.length==0||args[0].equalsIgnoreCase("gui")){requirePlayer(sender);gui.openLife(sender);return;}
        String sub=args[0].toLowerCase(Locale.ROOT);
        if(sub.equals("status")){send(sender,"§eLifeSteal: "+(life.enabled()?"§aON":"§cOFF")+" §7| còn "+life.remainingSeconds()+" giây");return;}
        if(sub.equals("start")||sub.equals("stop")){if(!lifeAdmin(sender)){send(sender,"§cBạn không có quyền quản lý event.");return;}if(sub.equals("start")){life.start();broadcast("§aLifeSteal Event đã bắt đầu!");}else{life.stop();awardLifeStealRewards();broadcast("§cLifeSteal Event đã kết thúc. SMP trở về bình thường.");}return;}
        if(sub.equals("admin")){if(!lifeAdmin(sender)){send(sender,"§cBạn không có quyền.");return;}requirePlayer(sender);gui.openAdmin(sender);return;}
        if(sub.equals("revive")){if(!lifeAdmin(sender)||args.length<2){send(sender,"§c/lifesteal revive <player>");return;}Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[1]);UUID id=(UUID)Reflect.call(target,"getUniqueId");send(sender,life.revive(id,cfgInt("lifesteal.revive-hearts",5))?"§aĐã revive người chơi.":"§cKhông thể revive.");return;}
        send(sender,"§e/lifesteal [gui|status|start|stop|admin|revive <player>]");
    }

    private void pay(CommandSender sender,String[] args) {
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới chuyển tiền được.");return;}if(args.length<2){send(sender,"§e/pay <player> <số tiền> §7(ví dụ 5k, 2.5m, 1b)");return;}
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]);if(target==null){send(sender,"§cNgười chơi không online.");return;}
        long amount=MoneyFormat.parse(args[1]);if(amount<=0){send(sender,"§cSố tiền không hợp lệ. Dùng ví dụ 5k, 2.5m hoặc 1b.");return;}
        UUID to=uuid(target);
        if(!isPlayerSettingEnabled(to,"pay") && !admin(sender)){send(sender,"§c"+name(target)+" đã tắt nhận tiền (/pay) trong /setting.");return;}
        if(economy.pay(uuid(sender),to,amount)){send(sender,"§aĐã chuyển §6$"+MoneyFormat.compact(amount)+" §acho "+name(target)+".");send(target,"§aBạn nhận được §6$"+MoneyFormat.compact(amount)+" §atừ "+name(sender)+".");playUiSound(target,"entity.experience_orb.pickup");}else send(sender,"§cKhông đủ tiền hoặc giao dịch không hợp lệ.");
    }
private void baltop(CommandSender sender){send(sender,"§6§lTOP BALANCE");int i=1;for(String[] row:economy.top(10))send(sender,"§e"+i++ +". §f"+row[2]+" §7- §6$"+MoneyFormat.compact(Long.parseLong(row[1])));}
    private void sell(CommandSender sender,String[] args){
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới bán đồ được.");return;}
        if(args.length==0){gui.openSell(sender);return;}
        if(!args[0].equalsIgnoreCase("hand")){send(sender,"§e/sell [hand] - mở Sell GUI hoặc bán vật phẩm đang cầm");return;}
        gui.sellHandStack(sender);
    }

    private void rank(CommandSender sender,String[] args) throws Exception {
        if(args.length==0){if(isPlayer(sender))gui.openRanks(sender);else rankList(sender);return;}
        String sub=args[0].toLowerCase(Locale.ROOT);
        if(sub.equals("list")){rankList(sender);return;}
        if(sub.equals("info")&&args.length>=2){String r=args[1];if(!db.rankExists(r)){send(sender,"§cRank không tồn tại.");return;}send(sender,"§6Rank §f"+r+" §7| Prefix: "+db.rankPrefix(r)+" §7| Home: "+db.homeLimit(r)+" §7| Staff: "+db.staffLevel(r));return;}
        if(sub.equals("buy")&&args.length>=2){
            requirePlayer(sender); String requested=args[1];
            if(requested.equals("+")) gui.purchaseRankMoney(sender, "+", cfgLong("rank-shop.prices.plus", 50_000));
            else if(requested.equals("++")) gui.purchaseRankMoney(sender, "++", cfgLong("rank-shop.prices.double-plus", 100_000));
            else if(requested.equals("+++")) gui.purchaseRankMoney(sender, "+++", cfgLong("rank-shop.prices.triple-plus", 500_000));
            else send(sender,"§cRank có thể mua: +, ++, +++.");
            return;
        }
        if(sub.equals("pending")){
            if(!admin(sender)){send(sender,"§cUnknown command.");return;}
            send(sender,"§6§lPENDING RANK PAYMENTS");
            for(String[] row:db.pendingRankPurchases(20)) send(sender,"§e#"+row[0]+" §f"+row[1]+" §7→ §b"+row[2]+" §7| §6"+row[3]+" VND");
            return;
        }
        if(sub.equals("confirm")){
            if(!admin(sender)||args.length<2){send(sender,"§cUnknown command.");return;}
            long requestId=parseLong(args[1],-1); if(requestId<1){send(sender,"§cMã yêu cầu không hợp lệ.");return;}
            String[] confirmed=db.confirmRankPurchase(requestId);
            if(confirmed==null){send(sender,"§cYêu cầu không tồn tại hoặc đã được xử lý.");return;}
            UUID targetId=UUID.fromString(confirmed[0]); Object online=Reflect.callStatic("org.bukkit.Bukkit","getPlayer",targetId);
            if(online!=null){refreshStaffPermissions(online);updateScoreboard(online);syncAllNameTags();try{Reflect.call(online,"updateCommands");}catch(Exception ignored){}send(online,"§aThanh toán đã xác nhận! Rank của bạn: §e"+confirmed[2]+"§a.");}
            send(sender,"§aĐã xác nhận đơn #"+requestId+" và cấp rank "+confirmed[2]+" cho "+confirmed[1]+".");
            return;
        }
        if(sub.equals("create")){
            if(!admin(sender)){send(sender,"§cUnknown command.");return;}
            if(args.length<4){send(sender,"§e/rank create <name> <prefix> <homeLimit> [normal|staff|admin|owner]");return;}
            String rankName=args[1]; if(!rankName.matches("[-A-Za-z0-9_+]{1,16}")){send(sender,"§cTên rank chỉ được gồm chữ, số, _, +, - và tối đa 16 ký tự.");return;}
            if(db.rankExists(rankName)){send(sender,"§cRank đã tồn tại.");return;}
            int home=parseInt(args[3],-1);if(home<1||home>100){send(sender,"§cHome limit phải từ 1 đến 100.");return;}
            int level=0;String role=args.length>=5?args[4].toLowerCase(Locale.ROOT):"normal";
            if(!role.equals("normal")){
                if(!owner(sender)){send(sender,"§cChỉ Owner mới được tạo rank có quyền quản trị.");return;}
                if(role.equals("staff"))level=1;else if(role.equals("admin"))level=2;else if(role.equals("owner"))level=3;else{send(sender,"§cRole phải là normal, staff, admin hoặc owner.");return;}
            }
            int priority=100;for(String[] row:db.rankDefinitions())priority=Math.max(priority,parseInt(row[3],0)+10);
            db.createRank(rankName,colorize(args[2]),home,priority,level);
            send(sender,"§aĐã tạo rank §f"+rankName+" §7(prefix="+colorize(args[2])+", homes="+home+", staff="+role+").");return;
        }
        if(sub.equals("set")){
            if(!admin(sender)){send(sender,"§cUnknown command.");return;}
            if(args.length<3){send(sender,"§e/rank set <player> <rank> [days]");return;}
            String targetRank=args[2];if(!db.rankExists(targetRank)){send(sender,"§cRank không tồn tại. Dùng /rank list.");return;}
            int targetLevel=db.staffLevel(targetRank);if(targetLevel>=2&&!owner(sender)){send(sender,"§cChỉ Owner mới được cấp rank Admin/Owner.");return;}
            Object target=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",args[1]);UUID id=(UUID)Reflect.call(target,"getUniqueId");
            int existingLevel=db.staffLevel(db.rank(id));
            if(existingLevel>=2&&!owner(sender)){send(sender,"§cChỉ Owner mới được thay đổi rank của Admin/Owner.");return;}
            long expires=0;if(args.length>=4){long days=parseLong(args[3],-1);if(days<1||days>3650){send(sender,"§cSố ngày phải từ 1 đến 3650.");return;}expires=System.currentTimeMillis()+days*86_400_000L;}
            db.setRank(id,targetRank,expires);send(sender,"§aĐã đặt rank "+targetRank+" cho "+args[1]+(expires>0?" trong "+args[3]+" ngày":""));
            Object online=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[1]);if(online!=null){refreshStaffPermissions(online);updateScoreboard(online);syncAllNameTags();try{Reflect.call(online,"updateCommands");}catch(Exception ignored){}send(online,"§aRank của bạn đã được cập nhật thành §f"+targetRank+"§a.");}
            return;
        }
        if(sub.equals("delete")){
            if(!admin(sender)||args.length<2){send(sender,"§cUnknown command.");return;}
            String r=args[1];if(db.staffLevel(r)>0&&!owner(sender)){send(sender,"§cChỉ Owner mới xóa được rank staff.");return;}
            send(sender,db.deleteRank(r)?"§aĐã xóa rank. Người đang dùng rank này được chuyển về Member.":"§cKhông thể xóa rank này.");return;
        }
        if(sub.equals("prefix")){
            if(!admin(sender)||args.length<3){send(sender,"§cUnknown command.");return;}
            if(db.staffLevel(args[1])>0&&!owner(sender)){send(sender,"§cChỉ Owner được sửa prefix staff.");return;}
            db.updateRankPrefix(args[1],colorize(args[2]));syncAllNameTags();send(sender,"§aĐã cập nhật prefix rank.");return;
        }
        if(isPlayer(sender))gui.openRanks(sender);else send(sender,"§e/rank list | info | create | set | delete | prefix");
    }

    private void createRankPayment(CommandSender sender,String rank,int price) throws Exception {
        UUID id=uuid(sender); if(db.rankPriority(db.rank(id))>=db.rankPriority(rank)){send(sender,"§cBạn đã có rank này hoặc rank cao hơn.");return;}
        long requestId=db.createRankPurchase(id,name(sender),rank,price);
        send(sender,"§aĐã tạo yêu cầu mua rank §e"+rank+" §7(#"+requestId+")");
        send(sender,"§eChuyển §6"+String.format(Locale.US,"%,d",price)+" VND §etới §f"+cfgString("rank-payment.bank-name","Chưa cấu hình ngân hàng")+" §7- §f"+cfgString("rank-payment.account-name","Haven SMP"));
        send(sender,"§eSTK: §f"+cfgString("rank-payment.account-number","CHUA-CAU-HINH")+" §e| Nội dung: §f"+cfgString("rank-payment.content-prefix","HAVEN")+requestId);
        send(sender,"§7Admin chỉ xác nhận sau khi đã kiểm tra giao dịch thực tế.");
    }

    private void rankList(CommandSender sender) throws Exception {
        send(sender,"§6§lHAVEN SMP — RANKS");
        for(String[] row:db.rankDefinitions()){int lvl=Integer.parseInt(row[4]);String tag=lvl>=3?" §6| OWNER":lvl==2?" §c| ADMIN":lvl==1?" §3| STAFF":"";send(sender,row[1]+" §f"+row[0]+" §7| homes: "+row[2]+tag);}
    }

    private void setHome(CommandSender sender,String[] args) throws Exception {
        requirePlayer(sender);
        if(args.length==0){gui.openSetHome(sender);return;}
        String home=args[0].toLowerCase(Locale.ROOT);
        if(!home.matches("[a-z0-9_-]{1,16}")){send(sender,"§cTên home không hợp lệ.");return;}
        int limit=homeLimit(db.rank(uuid(sender)));
        if(db.homeCount(uuid(sender))>=limit&&!db.homeNames(uuid(sender)).contains(home)){send(sender,"§cRank của bạn chỉ được đặt tối đa "+limit+" home.");return;}
        Object loc=Reflect.call(sender,"getLocation");Object world=Reflect.call(loc,"getWorld");
        db.saveHome(uuid(sender),home,String.valueOf(Reflect.call(world,"getName")),number(Reflect.call(loc,"getX")),number(Reflect.call(loc,"getY")),number(Reflect.call(loc,"getZ")),((Number)Reflect.call(loc,"getYaw")).floatValue(),((Number)Reflect.call(loc,"getPitch")).floatValue());
        send(sender,"§aĐã đặt home §e"+home+"§a.");
    }
    private void home(CommandSender sender,String[] args) throws Exception {
        requirePlayer(sender);
        if(args.length==0){gui.openHomeSelector(sender);return;}
        String home=args[0].toLowerCase(Locale.ROOT);String world=db.homeWorld(uuid(sender),home);double[] loc=db.home(uuid(sender),home);
        if(loc==null||world==null){gui.openHomeSelector(sender);send(sender,"§cKhông tìm thấy home §e"+home+"§c.");return;}
        teleport(sender,world,loc);send(sender,"§aĐã dịch chuyển tới home §e"+home+"§a.");
    }
    private void listHomes(CommandSender sender){if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới dùng được.");return;}gui.openHomeSelector(sender);}
    private void deleteHome(CommandSender sender,String[] args) throws Exception {
        requirePlayer(sender);
        if(args.length==0){gui.openHomeSelector(sender);send(sender,"§eTrong bảng Homes, click phải vào home để xóa.");return;}
        gui.openHomeDeleteConfirm(sender, args[0]);
    }
    private int homeLimit(String rank){try{return db.homeLimit(rank);}catch(Exception e){return 1;}}

    private void tpa(CommandSender sender,String[] args){sendTpaRequest(sender,args,false);}
    private void tpaHere(CommandSender sender,String[] args){sendTpaRequest(sender,args,true);}
    private void sendTpaRequest(CommandSender sender,String[] args,boolean here){
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới dùng được.");return;}
        if(args.length==0){send(sender,here?"§e/tpahere <player>":"§e/tpa <player>");return;}
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[0]);
        if(target==null){send(sender,"§cNgười chơi không online.");return;}
        UUID from=uuid(sender),to=uuid(target);
        if(from.equals(to)){send(sender,"§cKhông thể tự gửi yêu cầu cho mình.");return;}
        if(!isPlayerSettingEnabled(to,"tpa")&&!admin(sender)){send(sender,"§c"+name(target)+" đã tắt nhận yêu cầu TPA trong /setting.");return;}
        TpaRequest req=new TpaRequest(from,here);
        tpaRequests.put(to,req);
        if(here){
            send(sender,"§aĐã gửi yêu cầu §e/tpahere §atới §f"+name(target)+"§a.");
            send(target,"§e"+name(sender)+" §7muốn dịch chuyển §fBẠN §7tới chỗ họ (§e/tpahere§7). Dùng §a/tpaccept §7hoặc §c/tpdeny§7.");
        } else {
            send(sender,"§aĐã gửi yêu cầu TPA tới §f"+name(target)+"§a.");
            send(target,"§e"+name(sender)+" §7muốn dịch chuyển tới bạn. Dùng §a/tpaccept §7hoặc §c/tpdeny§7.");
        }
        playUiSound(target,"entity.experience_orb.pickup");
        Reflect.scheduleLater(this,()->tpaRequests.remove(to,req),600L);
    }
    private void tpAccept(CommandSender sender){
        if(!isPlayer(sender)){send(sender,"Chỉ người chơi mới dùng được.");return;}
        UUID to=uuid(sender);
        TpaRequest req=tpaRequests.remove(to);
        if(req==null){send(sender,"§cBạn không có yêu cầu TPA nào.");return;}
        Object requester=Reflect.callStatic("org.bukkit.Bukkit","getPlayer",req.requester());
        if(requester==null){send(sender,"§cNgười gửi không còn online.");return;}
        if(req.here()){
            Reflect.call(sender,"teleport",Reflect.call(requester,"getLocation"));
            send(sender,"§aĐã chấp nhận §e/tpahere §avà dịch chuyển tới §f"+name(requester)+"§a.");
            send(requester,"§a"+name(sender)+" đã chấp nhận §e/tpahere §avà dịch chuyển tới bạn.");
        } else {
            Reflect.call(requester,"teleport",Reflect.call(sender,"getLocation"));
            send(sender,"§aĐã chấp nhận TPA.");
            send(requester,"§aYêu cầu TPA đã được chấp nhận.");
        }
        playUiSound(sender,"entity.enderman.teleport");
        playUiSound(requester,"entity.enderman.teleport");
    }
    private void tpDeny(CommandSender sender){
        if(!isPlayer(sender))return;
        TpaRequest req=tpaRequests.remove(uuid(sender));
        if(req==null){send(sender,"§cKhông có yêu cầu TPA.");return;}
        Object requester=Reflect.callStatic("org.bukkit.Bukkit","getPlayer",req.requester());
        if(requester!=null)send(requester,"§cYêu cầu "+(req.here()?"/tpahere":"/tpa")+" đã bị từ chối.");
        send(sender,"§eĐã từ chối yêu cầu dịch chuyển.");
    }

    private void setSpawn(CommandSender sender) throws Exception {if(!admin(sender)){send(sender,"§cBạn không có quyền.");return;}requirePlayer(sender);saveLocation("spawn",sender);send(sender,"§aĐã đặt spawn.");}
    private void setLobbySpawn(CommandSender sender) throws Exception {
        if(!admin(sender)){send(sender,"§cBạn không có quyền.");return;}
        requirePlayer(sender);
        Object loc = Reflect.call(sender, "getLocation");
        String currentWorld = String.valueOf(Reflect.call(Reflect.call(loc, "getWorld"), "getName"));
        String lobbyWorld = cfgString("lobby.world", "haven_lobby");
        if (!currentWorld.equalsIgnoreCase(lobbyWorld)) {
            send(sender, "§cHãy đứng trong world §e" + lobbyWorld + " §ctrước khi dùng /setlobby.");
            return;
        }
        saveLocation("lobby.spawn", sender);
        send(sender, "§aĐã lưu Lobby spawn chính xác tại §e" + currentWorld
                + " §7(X: " + String.format(Locale.US, "%.2f", number(Reflect.call(loc, "getX")))
                + ", Y: " + String.format(Locale.US, "%.2f", number(Reflect.call(loc, "getY")))
                + ", Z: " + String.format(Locale.US, "%.2f", number(Reflect.call(loc, "getZ"))) + ").");
    }
    private void teleportSetting(CommandSender sender,String key) throws Exception {requirePlayer(sender);teleportFromSetting(sender,key);}
    private void saveLocation(String key,Object player) throws Exception {Object loc=Reflect.call(player,"getLocation"),world=Reflect.call(loc,"getWorld");String v=Reflect.call(world,"getName")+";"+Reflect.call(loc,"getX")+";"+Reflect.call(loc,"getY")+";"+Reflect.call(loc,"getZ")+";"+Reflect.call(loc,"getYaw")+";"+Reflect.call(loc,"getPitch");db.setting(key,v);}
    private void teleportFromSetting(Object player,String key) throws Exception {String v=db.getSetting(key,"");if(v.isBlank()){send(player,"§cSpawn chưa được thiết lập.");return;}String[] p=v.split(";");if(p.length!=6){send(player,"§cDữ liệu tọa độ không hợp lệ.");return;}teleport(player,p[0],new double[]{Double.parseDouble(p[1]),Double.parseDouble(p[2]),Double.parseDouble(p[3]),Double.parseDouble(p[4]),Double.parseDouble(p[5])});}
    private void teleport(Object player,String worldName,double[] p) {Object world=Reflect.callStatic("org.bukkit.Bukkit","getWorld",worldName);if(world==null){send(player,"§cWorld không tồn tại hoặc chưa được tải.");return;}Object loc=Reflect.construct("org.bukkit.Location",world,p[0],p[1],p[2],(float)p[3],(float)p[4]);Reflect.call(player,"teleport",loc);}
    /**
     * Fast RTP: find a safe location in already-generated terrain while a fixed
     * five-second countdown runs. It never generates a new chunk during /rtp,
     * so terrain generation cannot stall a small server. The async callback is
     * delivered on Paper's main server thread before Bukkit block access.
     */
    private void randomTeleport(CommandSender sender, String[] args) {
        if (!isPlayer(sender)) {
            send(sender, "Chỉ người chơi mới dùng được.");
            return;
        }
        UUID playerId = uuid(sender);
        if (!auth.isAuthenticated(playerId)) return;

        // No argument -> open clean 3-world RTP selector GUI (Overworld / Nether / End)
        if (args == null || args.length == 0 || args[0].equalsIgnoreCase("gui") || args[0].equalsIgnoreCase("menu")) {
            gui.openRtpGui(sender);
            return;
        }

        String dimArg = args[0].toLowerCase(Locale.ROOT);
        String envKey;
        String dimLabel;
        if (Set.of("overworld", "world", "normal", "ow").contains(dimArg)) {
            envKey = "NORMAL";
            dimLabel = "§aOverworld";
        } else if (Set.of("nether", "world_nether", "the_nether").contains(dimArg)) {
            envKey = "NETHER";
            dimLabel = "§cNether";
        } else if (Set.of("end", "the_end", "world_the_end").contains(dimArg)) {
            envKey = "THE_END";
            dimLabel = "§5The End";
        } else {
            gui.openRtpGui(sender);
            return;
        }

        Object targetWorld = resolveRtpWorld(envKey);
        if (targetWorld == null) {
            send(sender, "§cThế giới " + dimLabel + " §chiện chưa được bật trên server.");
            return;
        }

        long now = System.currentTimeMillis();
        long cooldownMs = Math.max(0, cfgInt("rtp.cooldown-seconds", 30)) * 1000L;
        long lastUse = rtpCooldowns.getOrDefault(playerId, 0L);
        if (cooldownMs > 0 && now - lastUse < cooldownMs) {
            long remaining = (cooldownMs - (now - lastUse) + 999L) / 1000L;
            send(sender, "§cBạn cần chờ §e" + remaining + " giây §cnữa mới dùng được /rtp.");
            return;
        }
        UUID operation = UUID.randomUUID();
        if (rtpOperations.putIfAbsent(playerId, operation) != null) {
            send(sender, "§eYêu cầu /rtp trước đó vẫn đang xử lý.");
            return;
        }

        Object playerLocation = Reflect.call(sender, "getLocation");
        int centerX = 0;
        int centerZ = 0;
        int radius;
        int minDistance;
        if ("NORMAL".equals(envKey)) {
            Object spawn = Reflect.call(targetWorld, "getSpawnLocation");
            centerX = (int) Math.floor(number(Reflect.call(spawn, "getX")));
            centerZ = (int) Math.floor(number(Reflect.call(spawn, "getZ")));
            radius = Math.max(300, Math.min(10000, cfgInt("rtp.radius", 1500)));
            minDistance = Math.max(100, Math.min(radius - 1, cfgInt("rtp.min-distance", 300)));
        } else if ("NETHER".equals(envKey)) {
            radius = Math.max(200, Math.min(8000, cfgInt("rtp.nether-radius", 1000)));
            minDistance = Math.max(50, Math.min(radius - 1, cfgInt("rtp.nether-min-distance", 150)));
        } else {
            // Outer End islands begin beyond radius 1000 (radius 100..1000 is empty void)
            radius = Math.max(1200, Math.min(10000, cfgInt("rtp.end-radius", 2500)));
            minDistance = Math.max(1000, Math.min(radius - 1, cfgInt("rtp.end-min-distance", 1050)));
        }

        int attempts = Math.max(15, Math.min(120, cfgInt("rtp.max-attempts", 80)));
        int windowSeconds = Math.max(3, Math.min(8, cfgInt("rtp.search-window-seconds", 5)));

        rtpDestinations.remove(playerId);
        try { rtpOrigins.put(playerId, Reflect.call(playerLocation, "clone")); }
        catch (Exception ignored) { rtpOrigins.put(playerId, playerLocation); }

        send(sender, "§eRTP tới " + dimLabel + " §etrong §6" + windowSeconds + " giây§e... Đứng yên để dịch chuyển.");
        for (int remaining = windowSeconds - 1; remaining >= 1; remaining--) {
            final int seconds = remaining;
            Reflect.scheduleLater(this, () -> {
                if (operation.equals(rtpOperations.get(playerId))) {
                    Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", playerId);
                    if (online != null) send(online, "§eRTP sau §6" + seconds + "§e giây...");
                }
            }, (windowSeconds - remaining) * 20L);
        }

        Reflect.scheduleLater(this, () -> finishRandomTeleport(playerId, operation, dimLabel), windowSeconds * 20L);
        tryRandomTeleport(playerId, operation, targetWorld, envKey, centerX, centerZ, radius, minDistance, attempts, new Random());
    }

    private Object resolveRtpWorld(String envKey) {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getWorlds");
            if (raw instanceof Iterable<?> worlds) {
                for (Object w : worlds) {
                    String env = String.valueOf(Reflect.call(w, "getEnvironment"));
                    if (envKey.equalsIgnoreCase(env)) return w;
                }
            }
            String fallbackName = switch (envKey) {
                case "NETHER" -> "world_nether";
                case "THE_END" -> "world_the_end";
                default -> "world";
            };
            return Reflect.callStatic("org.bukkit.Bukkit", "getWorld", fallbackName);
        } catch (Exception e) {
            return null;
        }
    }

    private void finishRandomTeleport(UUID playerId, UUID operation, String dimLabel) {
        if (!operation.equals(rtpOperations.get(playerId))) return;
        Object destination = rtpDestinations.remove(playerId);
        Object origin = rtpOrigins.remove(playerId);
        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", playerId);
        rtpOperations.remove(playerId, operation);
        if (online == null || !Boolean.TRUE.equals(Reflect.call(online, "isOnline"))) return;
        if (destination == null) {
            send(online, "§cKhông tìm được vị trí an toàn tại " + dimLabel + " §ctrong 5 giây. Hãy thử lại!");
            return;
        }
        if (origin != null && !sameRtpPosition(origin, Reflect.call(online, "getLocation"))) {
            send(online, "§cRTP đã bị hủy vì bạn di chuyển.");
            return;
        }
        try {
            Object result = Reflect.call(online, "teleport", destination);
            if (Boolean.FALSE.equals(result)) {
                send(online, "§cDịch chuyển thất bại. Hãy thử lại.");
                return;
            }
            rtpCooldowns.put(playerId, System.currentTimeMillis());
            playUiSound(online, "entity.enderman.teleport");
            int tx = (int) Math.floor(number(Reflect.call(destination, "getX")));
            int ty = (int) Math.floor(number(Reflect.call(destination, "getY")));
            int tz = (int) Math.floor(number(Reflect.call(destination, "getZ")));
            send(online, "§aĐã RTP tới " + dimLabel + " §7(" + tx + ", " + ty + ", " + tz + ")§a!");
        } catch (Exception ex) {
            getLogger().warning("RTP teleport failed for " + playerId + ": " + ex.getMessage());
            send(online, "§cKhông thể dịch chuyển tới vị trí này. Hãy thử lại.");
        }
    }

    private boolean sameRtpPosition(Object a, Object b) {
        try {
            String aw = String.valueOf(Reflect.call(Reflect.call(a, "getWorld"), "getName"));
            String bw = String.valueOf(Reflect.call(Reflect.call(b, "getWorld"), "getName"));
            if (!aw.equals(bw)) return false;
            double dx = number(Reflect.call(a, "getX")) - number(Reflect.call(b, "getX"));
            double dy = number(Reflect.call(a, "getY")) - number(Reflect.call(b, "getY"));
            double dz = number(Reflect.call(a, "getZ")) - number(Reflect.call(b, "getZ"));
            return dx * dx + dy * dy + dz * dz < 0.04;
        } catch (Exception ignored) { return true; }
    }

    private void tryRandomTeleport(UUID playerId, UUID operation, Object world, String envKey,
                                   int centerX, int centerZ, int radius, int minDistance,
                                   int attemptsLeft, Random random) {
        if (!operation.equals(rtpOperations.get(playerId)) || rtpDestinations.containsKey(playerId)) return;
        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", playerId);
        if (online == null || !Boolean.TRUE.equals(Reflect.call(online, "isOnline"))) {
            rtpOperations.remove(playerId, operation);
            rtpOrigins.remove(playerId);
            return;
        }
        if (attemptsLeft <= 0) return;

        double angle = random.nextDouble() * Math.PI * 2.0;
        double distance = Math.sqrt(minDistance * (double) minDistance
                + random.nextDouble() * (radius * (double) radius - minDistance * (double) minDistance));
        int baseX = centerX + (int) Math.round(Math.cos(angle) * distance);
        int baseZ = centerZ + (int) Math.round(Math.sin(angle) * distance);
        int chunkX = Math.floorDiv(baseX, 16);
        int chunkZ = Math.floorDiv(baseZ, 16);
        boolean allowGen = cfgBoolean("rtp.generate-chunks", true);

        try {
            if (!allowGen) {
                boolean generated = Boolean.TRUE.equals(Reflect.call(world, "isChunkGenerated", chunkX, chunkZ));
                if (!generated) {
                    Reflect.scheduleLater(this, () -> tryRandomTeleport(playerId, operation, world, envKey,
                            centerX, centerZ, radius, minDistance, attemptsLeft - 1, random), 1L);
                    return;
                }
            }

            java.util.function.Consumer<Object> onChunkLoaded = chunk -> {
                if (!operation.equals(rtpOperations.get(playerId)) || rtpDestinations.containsKey(playerId)) return;
                Object currentPlayer = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", playerId);
                if (currentPlayer == null || !Boolean.TRUE.equals(Reflect.call(currentPlayer, "isOnline"))) {
                    rtpOperations.remove(playerId, operation);
                    rtpOrigins.remove(playerId);
                    return;
                }
                try {
                    if (chunk != null) {
                        Object safeLoc = findSafeRtpLocationInChunk(world, envKey, chunkX, chunkZ, random);
                        if (safeLoc != null) {
                            rtpDestinations.putIfAbsent(playerId, safeLoc);
                            return;
                        }
                    }
                } catch (Exception ex) {
                    getLogger().fine("RTP candidate rejected: " + ex.getMessage());
                }
                Reflect.scheduleLater(this, () -> tryRandomTeleport(playerId, operation, world, envKey,
                        centerX, centerZ, radius, minDistance, attemptsLeft - 1, random), 1L);
            };

            try {
                Reflect.call(world, "getChunkAtAsync", chunkX, chunkZ, allowGen, false, onChunkLoaded);
            } catch (Exception overloadFallback) {
                Reflect.call(world, "getChunkAtAsync", chunkX, chunkZ, allowGen, onChunkLoaded);
            }
        } catch (Exception ex) {
            getLogger().warning("Async RTP chunk request failed: " + ex.getMessage());
        }
    }

    private Object findSafeRtpLocationInChunk(Object world, String envKey, int chunkX, int chunkZ, Random random) {
        int originX = chunkX << 4;
        int originZ = chunkZ << 4;
        if ("NETHER".equals(envKey)) {
            for (int c = 0; c < 6; c++) {
                int x = originX + random.nextInt(16);
                int z = originZ + random.nextInt(16);
                // Scan safely below the Y=127 Bedrock ceiling and above the Y=31 lava sea
                for (int y = 115; y >= 32; y--) {
                    Object ground = Reflect.call(world, "getBlockAt", x, y, z);
                    if (!isSafeRtpGround(ground, true)) continue;
                    Object feet = Reflect.call(world, "getBlockAt", x, y + 1, z);
                    Object head = Reflect.call(world, "getBlockAt", x, y + 2, z);
                    Object above = Reflect.call(world, "getBlockAt", x, y + 3, z);
                    if (!isSafeRtpAir(feet) || !isSafeRtpAir(head)) continue;
                    if ("LAVA".equals(String.valueOf(Reflect.call(above, "getType")))) continue;
                    Object dest = Reflect.construct("org.bukkit.Location", world, x + 0.5, (double) (y + 1), z + 0.5, 0.0f, 0.0f);
                    if (!isInSpawnRegion(dest)) return dest;
                }
            }
            return null;
        }
        if ("THE_END".equals(envKey)) {
            int[][] samples = {{2, 2}, {2, 13}, {13, 2}, {13, 13}, {8, 8}, {random.nextInt(16), random.nextInt(16)}};
            for (int[] s : samples) {
                int x = originX + s[0];
                int z = originZ + s[1];
                int surfaceY = ((Number) Reflect.call(world, "getHighestBlockYAt", x, z)).intValue();
                if (surfaceY < 40 || surfaceY > 120) continue; // Reject empty void
                Object ground = Reflect.call(world, "getBlockAt", x, surfaceY, z);
                if (!isSafeRtpGround(ground, false)) continue;
                Object feet = Reflect.call(world, "getBlockAt", x, surfaceY + 1, z);
                Object head = Reflect.call(world, "getBlockAt", x, surfaceY + 2, z);
                if (!isSafeRtpAir(feet) || !isSafeRtpAir(head)) continue;
                // Require at least 2 neighboring solid blocks so players never spawn on a 1-block void ledge
                int neighbors = 0;
                if (isSolidBlock(Reflect.call(world, "getBlockAt", x + 1, surfaceY, z))) neighbors++;
                if (isSolidBlock(Reflect.call(world, "getBlockAt", x - 1, surfaceY, z))) neighbors++;
                if (isSolidBlock(Reflect.call(world, "getBlockAt", x, surfaceY, z + 1))) neighbors++;
                if (isSolidBlock(Reflect.call(world, "getBlockAt", x, surfaceY, z - 1))) neighbors++;
                if (neighbors < 2) continue;
                Object dest = Reflect.construct("org.bukkit.Location", world, x + 0.5, (double) (surfaceY + 1), z + 0.5, 0.0f, 0.0f);
                if (!isInSpawnRegion(dest)) return dest;
            }
            return null;
        }
        // Overworld (NORMAL)
        int minHeight = ((Number) Reflect.call(world, "getMinHeight")).intValue();
        int maxHeight = ((Number) Reflect.call(world, "getMaxHeight")).intValue();
        for (int c = 0; c < 4; c++) {
            int x = originX + random.nextInt(16);
            int z = originZ + random.nextInt(16);
            int surfaceY = ((Number) Reflect.call(world, "getHighestBlockYAt", x, z)).intValue();
            if (surfaceY < minHeight || surfaceY + 2 >= maxHeight) continue;
            Object ground = Reflect.call(world, "getBlockAt", x, surfaceY, z);
            if (!isSafeRtpGround(ground, false)) continue;
            Object feet = Reflect.call(world, "getBlockAt", x, surfaceY + 1, z);
            Object head = Reflect.call(world, "getBlockAt", x, surfaceY + 2, z);
            if (!isSafeRtpAir(feet) || !isSafeRtpAir(head)) continue;
            Object dest = Reflect.construct("org.bukkit.Location", world, x + 0.5, (double) (surfaceY + 1), z + 0.5, 0.0f, 0.0f);
            if (!isInSpawnRegion(dest)) return dest;
        }
        return null;
    }

    private boolean isSolidBlock(Object block) {
        if (block == null) return false;
        try {
            Object type = Reflect.call(block, "getType");
            return Boolean.TRUE.equals(Reflect.call(type, "isSolid"));
        } catch (Exception e) { return false; }
    }

    private boolean isSafeRtpGround(Object block, boolean nether) {
        if (block == null) return false;
        try {
            Object type = Reflect.call(block, "getType");
            if (!Boolean.TRUE.equals(Reflect.call(type, "isSolid"))) return false;
            String name = String.valueOf(type);
            if (nether && "BEDROCK".equals(name)) return false;
            return !Set.of("LAVA", "WATER", "MAGMA_BLOCK", "CACTUS", "FIRE", "SOUL_FIRE",
                    "CAMPFIRE", "SOUL_CAMPFIRE", "POWDER_SNOW", "SWEET_BERRY_BUSH",
                    "WITHER_ROSE", "POINTED_DRIPSTONE", "MANGROVE_ROOTS", "AIR", "CAVE_AIR", "VOID_AIR")
                    .contains(name) && !name.endsWith("LEAVES");
        } catch (Exception e) { return false; }
    }

    private boolean isSafeRtpAir(Object block) {
        if (block == null) return false;
        try {
            Object type = Reflect.call(block, "getType");
            String name = String.valueOf(type);
            if (Set.of("LAVA", "WATER", "FIRE", "SOUL_FIRE", "POWDER_SNOW", "SWEET_BERRY_BUSH", "WITHER_ROSE").contains(name)) {
                return false;
            }
            return Boolean.TRUE.equals(Reflect.call(block, "isPassable"));
        } catch (Exception e) { return false; }
    }

    private void warp(CommandSender sender,String[] args) throws Exception {if(args.length==0){send(sender,"§e/warp <tên>");return;}String world=db.warpWorld(args[0]);double[] p=db.warp(args[0]);if(world==null||p==null){send(sender,"§cWarp không tồn tại.");return;}requirePlayer(sender);teleport(sender,world,p);}
    private void setWarp(CommandSender sender,String[] args) throws Exception {if(!admin(sender)){send(sender,"§cBạn không có quyền.");return;}requirePlayer(sender);if(args.length==0){send(sender,"§e/setwarp <tên>");return;}Object loc=Reflect.call(sender,"getLocation"),world=Reflect.call(loc,"getWorld");db.saveWarp(args[0],String.valueOf(Reflect.call(world,"getName")),number(Reflect.call(loc,"getX")),number(Reflect.call(loc,"getY")),number(Reflect.call(loc,"getZ")),((Number)Reflect.call(loc,"getYaw")).floatValue(),((Number)Reflect.call(loc,"getPitch")).floatValue());send(sender,"§aĐã tạo warp.");}
    private void deleteWarp(CommandSender sender,String[] args) throws Exception {if(!admin(sender)){send(sender,"§cBạn không có quyền.");return;}if(args.length==0){send(sender,"§e/delwarp <tên>");return;}send(sender,db.deleteWarp(args[0])?"§aĐã xóa warp.":"§cWarp không tồn tại.");}

    private void code(CommandSender sender,String[] args) throws Exception {
        if(!admin(sender)){send(sender,"§cUnknown command.");return;}
        if(args.length>=4&&args[0].equalsIgnoreCase("create")) {
            // Backward compatibility: /code create <code> <money> <uses> [expiryDays]
            if(MoneyFormat.parse(args[2])>0) {
                long reward=MoneyFormat.parse(args[2]); int uses=(int)parseLong(args[3],1); long days=args.length>=5?parseLong(args[4],0):0;
                if(reward<0||uses<0||days<0) { send(sender,"§cThông số code không hợp lệ."); return; }
                db.createCode(args[1],reward,uses,days==0?0:System.currentTimeMillis()+days*86_400_000L);
                send(sender,"§aĐã tạo code §e"+args[1]+" §7thưởng $"+MoneyFormat.compact(reward)+", tổng lượt="+(uses==0?"không giới hạn":uses)+"."); return;
            }
            if(args.length<6) { send(sender,"§e/code create <code> <money|item|key|rank|shard> <value> <amount> <uses> [expiryDays]"); return; }
            String type=args[2].toLowerCase(Locale.ROOT), value=args[3]; if(type.equals("money")){long parsedMoney=MoneyFormat.parse(value);if(parsedMoney<=0){send(sender,"§cGiá trị tiền không hợp lệ. Ví dụ 5k, 2.5m hoặc 1b.");return;}value=Long.toString(parsedMoney);} int amount=parseInt(args[4],-1), uses=parseInt(args[5],-1); long days=args.length>=7?parseLong(args[6],0):0;
            if(amount<1||amount>10000||uses<0||days<0||days>3650) { send(sender,"§cSố lượng/lượt/ngày hết hạn không hợp lệ."); return; }
            if(type.equals("item")) Reflect.enumValue("org.bukkit.Material",value.toUpperCase(Locale.ROOT));
            if(type.equals("rank")&&!db.rankExists(value)) { send(sender,"§cRank thưởng chưa tồn tại."); return; }
            if(!Set.of("money","item","key","rank","shard").contains(type)) { send(sender,"§cLoại thưởng không hợp lệ."); return; }
            long expires=days==0?0:System.currentTimeMillis()+days*86_400_000L;
            db.createCodeReward(args[1],type,value,amount,uses,expires);
            send(sender,"§aĐã tạo code §e"+args[1]+" §7| reward="+type+":"+value+" x"+amount+" | uses="+(uses==0?"∞":uses)+"."); return;
        }
        if(args.length>=2&&args[0].equalsIgnoreCase("delete")){db.deleteCode(args[1]);send(sender,"§aĐã xóa code.");return;}
        if(args.length>=1&&args[0].equalsIgnoreCase("list")){
            send(sender,"§6§lHAVEN SMP — REDEEM CODES");
            for(String[] row:db.codeList(30)) send(sender,"§e"+row[0]+" §7| "+row[1]+":"+row[2]+" x"+row[3]+" §8uses="+row[4]+"/"+(row[5].equals("0")?"∞":row[5])+" active="+row[7]);
            return;
        }
        if(args.length>=2&&args[0].equalsIgnoreCase("info")){send(sender,db.codeInfo(args[1]));return;}
        if(args.length>=7&&args[0].equalsIgnoreCase("bulk")) {
            String prefix=args[1]; int count=parseInt(args[2],0); String type=args[3].toLowerCase(Locale.ROOT); String value=args[4]; if(type.equals("money")){long parsedMoney=MoneyFormat.parse(value);if(parsedMoney<=0){send(sender,"§cGiá trị tiền không hợp lệ. Ví dụ 5k, 2.5m hoặc 1b.");return;}value=Long.toString(parsedMoney);} int amount=parseInt(args[5],-1); int uses=parseInt(args[6],-1); long days=args.length>=8?parseLong(args[7],0):0;
            if(count<1||count>100||amount<1||uses<0||days<0||days>3650) { send(sender,"§cBulk phải từ 1–100 code và tham số hợp lệ."); return; }
            if(type.equals("item")) Reflect.enumValue("org.bukkit.Material",value.toUpperCase(Locale.ROOT));
            if(type.equals("rank")&&!db.rankExists(value)) { send(sender,"§cRank thưởng chưa tồn tại."); return; }
            long expires=days==0?0:System.currentTimeMillis()+days*86_400_000L; List<String> codes=new ArrayList<>();
            for(int i=0;i<count;i++){String generated=prefix+randomCode();db.createCodeReward(generated,type,value,amount,uses,expires);codes.add(generated);}
            send(sender,"§aĐã tạo "+count+" code:");
            for(int i=0;i<codes.size();i+=5) send(sender,"§f"+String.join("§7, §f",codes.subList(i,Math.min(i+5,codes.size()))));
            return;
        }
        send(sender,"§e/code create <code> <type> <value> <amount> <uses> [days] | /code delete <code> | /code bulk <prefix> <count> <type> <value> <amount> <uses> [days]");
    }

    private String randomCode(){String chars="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";StringBuilder b=new StringBuilder();java.security.SecureRandom random=new java.security.SecureRandom();for(int i=0;i<8;i++)b.append(chars.charAt(random.nextInt(chars.length())));return b.toString();}

    private void redeem(CommandSender sender,String[] args) throws Exception {
        requirePlayer(sender); if(args.length==0){send(sender,"§e/redeem <code>");return;}
        String[] reward=db.redeemCodeReward(args[0],uuid(sender));
        if(reward==null){send(sender,"§cCode không hợp lệ, hết hạn, hết lượt hoặc bạn đã sử dụng.");return;}
        String type=reward[0].toLowerCase(Locale.ROOT),value=reward[1];int amount=parseInt(reward[2],1);
        switch(type) {
            case "money" -> send(sender,"§aRedeem thành công! Tiền đã được cộng vào tài khoản.");
            case "item" -> { if(!giveMaterial(sender,value,amount)) send(sender,"§cCode đã được redeem nhưng không thể giao vật phẩm. Báo admin với tên code: "+args[0]); else send(sender,"§aBạn nhận được "+amount+"x "+value+"."); }
            case "key" -> { db.addKey(uuid(sender),value,amount); send(sender,"§aBạn nhận được "+amount+" key "+value+"."); }
            case "shard" -> { db.addShards(uuid(sender),amount,"REDEEM:"+args[0]); notifyShardWallet(sender,false); send(sender,"§aRedeem thành công."); }
            case "rank" -> {
                if(!db.rankExists(value)||db.staffLevel(value)>0) { send(sender,"§cRank thưởng không hợp lệ; hãy báo admin."); return; }
                long expires=amount>0?System.currentTimeMillis()+amount*86_400_000L:0; db.setRank(uuid(sender),value,expires); refreshStaffPermissions(sender); updateScoreboard(sender); send(sender,"§aBạn nhận được rank §e"+value+" §atrong "+amount+" ngày.");
            }
            default -> send(sender,"§cLoại phần thưởng không hợp lệ.");
        }
    }

    private boolean giveMaterial(Object player,String material,int amount) {
        try {
            Object stack=Reflect.construct("org.bukkit.inventory.ItemStack",Reflect.enumValue("org.bukkit.Material",material.toUpperCase(Locale.ROOT)),amount);
            Object array=java.lang.reflect.Array.newInstance(Reflect.type("org.bukkit.inventory.ItemStack"),1); java.lang.reflect.Array.set(array,0,stack);
            Object leftovers=Reflect.call(Reflect.call(player,"getInventory"),"addItem",array);
            if(leftovers instanceof Map<?,?> map&&!map.isEmpty()) {
                Object world=Reflect.call(player,"getWorld"),location=Reflect.call(player,"getLocation");
                for(Object leftover:map.values()) Reflect.call(world,"dropItemNaturally",location,leftover);
            }
            return true;
        } catch(Exception e) { return false; }
    }

    private void crate(CommandSender sender,String[] args) throws Exception {
        if(!admin(sender)){send(sender,"§cUnknown command.");return;}
        if(args.length>=1&&args[0].equalsIgnoreCase("editor")){requirePlayer(sender);gui.openCrateEditor(sender,args.length>=2?args[1]:"common");return;}
        if(args.length>=2&&args[0].equalsIgnoreCase("preview")){requirePlayer(sender);gui.openCratePreview(sender,args[1]);return;}
        if(args.length<4||(!args[0].equalsIgnoreCase("give")&&!args[0].equalsIgnoreCase("key"))){send(sender,"§e/crate give <player> <crate> <amount> | /crate preview <crate> | /crate editor");return;}
        Object target=Reflect.callStatic("org.bukkit.Bukkit","getPlayerExact",args[1]);if(target==null){send(sender,"§cNgười chơi không online.");return;}
        int amount=(int)parseLong(args[3],0);if(amount<=0||amount>1000){send(sender,"§cSố lượng không hợp lệ.");return;}
        db.addKey(uuid(target),args[2],amount);send(sender,"§aĐã cấp "+amount+" key cho "+name(target)+".");send(target,"§aBạn nhận được "+amount+" key "+args[2]+".");
    }

    private void daily(CommandSender sender) throws Exception {
        requirePlayer(sender);
        long day=java.time.LocalDate.now(java.time.ZoneId.systemDefault()).toEpochDay();
        long reward=db.claimDailyReward(uuid(sender),day,cfgInt("rewards.daily-money",100),cfgInt("rewards.daily-streak-bonus",20));
        if(reward<0){send(sender,"§cBạn đã nhận daily hôm nay rồi. Streak hiện tại: §e"+db.dailyStreak(uuid(sender))+" ngày§c.");return;}
        send(sender,"§aBạn nhận được daily reward §6$"+MoneyFormat.compact(reward)+"§a. Streak: §e"+db.dailyStreak(uuid(sender))+" ngày§a.");
    }
    private void streak(CommandSender sender) throws Exception {requirePlayer(sender);send(sender,"§eDaily streak hiện tại: §6"+db.dailyStreak(uuid(sender))+" ngày §7| Nhận bằng /daily mỗi ngày.");}
    private void playtime(CommandSender sender) throws Exception {requirePlayer(sender);long seconds=totalPlaytime(uuid(sender));send(sender,"§ePlaytime: §f"+(seconds/3600)+" giờ "+((seconds%3600)/60)+" phút");}
    private long totalPlaytime(UUID id) throws Exception {long stored=db.playtime(id);long current=(System.currentTimeMillis()-joinedAt.getOrDefault(id,System.currentTimeMillis()))/1000L;return stored+Math.max(0,current);}
    private void playtimeReward(CommandSender sender) throws Exception {
        requirePlayer(sender);long interval=Math.max(1,cfgInt("rewards.playtime-minutes",60))*60L;long reward=Math.max(0,cfgInt("rewards.playtime-money",500));
        long claimed=db.claimPlaytimeReward(uuid(sender),totalPlaytime(uuid(sender)),interval,reward);
        if(claimed<=0)send(sender,"§cChưa có mốc playtime mới để nhận. Mốc thưởng: §e"+(interval/60)+" phút§c.");
        else send(sender,"§aBạn nhận được §6$"+MoneyFormat.compact(claimed)+" §atừ Playtime Rewards.");
    }
    private void admin(CommandSender sender,String[] args) throws Exception {
        if(!admin(sender)){send(sender,"§cUnknown command.");return;}
        if(args.length==0||args[0].equalsIgnoreCase("info")){send(sender,"§6Haven SMP Core 0.5.10 §7| SQLite: OK §7| LifeSteal: "+(life.enabled()?"ON":"OFF"));return;}
        if(args[0].equalsIgnoreCase("gui")){if(!isPlayer(sender)){send(sender,"§cConsole không có GUI.");return;}gui.openAdmin(sender);return;}
        if(args[0].equalsIgnoreCase("ownerpassword")){
            if(isPlayer(sender)){send(sender,"§cLệnh này chỉ dùng từ console.");return;}
            if(args.length>1){send(sender,"§cKhông nhập mật khẩu trực tiếp vào command để tránh lộ trong command log. Dùng: ltzcore ownerpassword");return;}
            String ownerName=ownerName();Object offline=Reflect.callStatic("org.bukkit.Bukkit","getOfflinePlayer",ownerName);UUID id=(UUID)Reflect.call(offline,"getUniqueId");
            String oneTimePassword=generateOwnerPassword();
            AuthManager.Result result=auth.consoleSetPassword(id,ownerName,oneTimePassword);
            if(result==AuthManager.Result.OK){db.setRank(id,"Owner",0);send(sender,"§aĐã thiết lập tài khoản Owner cho §f"+ownerName+"§a. Mật khẩu tạm thời (chỉ hiển thị lần này): §e"+oneTimePassword+"§a. Vào game /dn bằng mật khẩu này rồi dùng /changepassword để đổi.");}
            else send(sender,"§cKhông thể thiết lập tài khoản Owner.");
            return;
        }
        if(args[0].equalsIgnoreCase("logs")){
            send(sender,"§6§lHAVEN SMP — RECENT TRANSACTIONS");
            for(String[] row:db.recentTransactions(15)) send(sender,"§7"+new java.util.Date(Long.parseLong(row[3]))+" §f"+row[0]+" §e$"+MoneyFormat.compact(Long.parseLong(row[1]))+" §8"+row[2]);
            return;
        }
        if(args[0].equalsIgnoreCase("backup")){File backups=new File(getDataFolder(),"backups");backups.mkdirs();File target=new File(backups,"database-"+System.currentTimeMillis()+".db");try{db.backupTo(target);send(sender,"§aĐã tạo bản backup: "+target.getName());}catch(Exception e){send(sender,"§cBackup thất bại: "+e.getMessage());}return;}
        if(args[0].equalsIgnoreCase("npc")){npcCommand(sender,Arrays.copyOfRange(args,1,args.length));return;}
        if(args[0].equalsIgnoreCase("reload")){reloadConfig();updateAllScoreboards();send(sender,"§aĐã reload config, MOTD, TAB và Scoreboard.");return;}
        send(sender,"§e/ltzcore [info|gui|npc|reload|backup|logs|ownerpassword (console only)]");
    }

    private void awardLifeStealRewards() {
        try {
            long eventStart=Long.parseLong(db.getSetting("lifesteal.eventStartedAt","0"));
            if(eventStart<=0||Long.parseLong(db.getSetting("lifesteal.rewardedEventStartedAt","0"))==eventStart)return;
            List<String[]> top=life.eventTop(eventStart,100); Map<UUID,Long> payouts=new LinkedHashMap<>();
            long participation=Math.max(0,cfgInt("lifesteal.rewards.participation",250));
            for(String[] row:top) { try { payouts.put(UUID.fromString(row[0]),participation); } catch(Exception ignored) { } }
            long first=Math.max(0,cfgInt("lifesteal.rewards.first",10000));
            long second=Math.max(0,cfgInt("lifesteal.rewards.second",5000));
            long third=Math.max(0,cfgInt("lifesteal.rewards.third",2500));
            if(top.size()>0)payouts.put(UUID.fromString(top.get(0)[0]),first);
            if(top.size()>1)payouts.put(UUID.fromString(top.get(1)[0]),second);
            if(top.size()>2)payouts.put(UUID.fromString(top.get(2)[0]),third);
            if(db.payLifeStealEvent(eventStart,payouts)) {
                broadcast("§6§lHAVEN SMP §7— LifeSteal Event rewards:");
                if(top.size()>0)broadcast("§e#1 §f"+top.get(0)[2]+" §7nhận §6$"+MoneyFormat.compact(first));
                if(top.size()>1)broadcast("§e#2 §f"+top.get(1)[2]+" §7nhận §6$"+MoneyFormat.compact(second));
                if(top.size()>2)broadcast("§e#3 §f"+top.get(2)[2]+" §7nhận §6$"+MoneyFormat.compact(third));
                if(top.size()>3&&participation>0)broadcast("§aNgười tham gia khác nhận §6$"+MoneyFormat.compact(participation)+"§a.");
            }
        } catch(Exception e) { getLogger().warning("Could not award LifeSteal event rewards: "+e.getMessage()); }
    }

    // -------------------- Player /setting & Mob Spawn Control --------------------
    private void loadPlayerSettings(UUID id) {
        try {
            playerSettingsCache.put(id, new ConcurrentHashMap<>(db.playerSettings(id)));
        } catch (Exception ignored) {
            playerSettingsCache.putIfAbsent(id, new ConcurrentHashMap<>());
        }
    }

    private boolean defaultSettingValue(String key) {
        return !"night_vision".equalsIgnoreCase(key);
    }

    public boolean isPlayerSettingEnabled(UUID id, String key) {
        if (key == null) return true;
        boolean def = defaultSettingValue(key);
        if (id == null) return def;
        Map<String, Boolean> map = playerSettingsCache.get(id);
        if (map == null) {
            loadPlayerSettings(id);
            map = playerSettingsCache.get(id);
        }
        return map == null ? def : map.getOrDefault(key.toLowerCase(Locale.ROOT), def);
    }

    public boolean togglePlayerSetting(Object player, String key) {
        UUID id = uuid(player);
        String k = key.toLowerCase(Locale.ROOT);
        boolean next = !isPlayerSettingEnabled(id, k);
        playerSettingsCache.computeIfAbsent(id, u -> new ConcurrentHashMap<>()).put(k, next);
        try { db.setPlayerSetting(id, k, next); } catch (Exception e) { getLogger().warning("Could not save setting " + k + ": " + e.getMessage()); }
        if (k.equals("scoreboard")) {
            if (next) updateScoreboard(player);
            else hideScoreboard(player);
        } else if (k.equals("night_vision")) {
            applyNightVisionSetting(player);
        } else if (k.equals("mob_spawn")) {
            int radius = mobSpawnSettingRadius();
            if (!next) {
                int removed = clearHostileMobsNearPlayer(player, radius);
                send(player, "§cMob Spawn: §lOFF §7— Chặn quái tự nhiên trong phạm vi §f" + radius + " block"
                        + (removed > 0 ? " §7(đã dọn §e" + removed + " §7quái gần bạn)." : "§7."));
            } else {
                send(player, "§aMob Spawn: §lON §7— Quái tự nhiên sẽ spawn bình thường trở lại.");
            }
        }
        playUiSound(player, "ui.button.click");
        return next;
    }

    private void grantInfiniteNightVision(Object player) {
        try {
            Object nvType = Reflect.fieldValue("org.bukkit.potion.PotionEffectType", "NIGHT_VISION");
            Object effect;
            try {
                effect = Reflect.construct("org.bukkit.potion.PotionEffect", nvType, -1, 0, false, false, false);
            } catch (Exception legacy) {
                effect = Reflect.construct("org.bukkit.potion.PotionEffect", nvType, 20 * 3600 * 24, 0, false, false, false);
            }
            Reflect.call(player, "addPotionEffect", effect);
        } catch (Exception ignored) { }
    }

    private void syncSpawnNightVision(Object player) {
        if (player == null || !isPlayer(player)) return;
        try { syncSpawnNightVisionAt(player, Reflect.call(player, "getLocation")); } catch (Exception ignored) { }
    }

    private void syncSpawnNightVisionAt(Object player, Object loc) {
        if (player == null || !isPlayer(player) || loc == null) return;
        try {
            UUID id = uuid(player);
            if (isInSpawnRegion(loc)) {
                boolean newlyEntered = spawnNightVisionPlayers.add(id);
                Object nvType = Reflect.fieldValue("org.bukkit.potion.PotionEffectType", "NIGHT_VISION");
                boolean hasNv = Boolean.TRUE.equals(Reflect.call(player, "hasPotionEffect", nvType));
                if (newlyEntered || !hasNv) grantInfiniteNightVision(player);
            } else if (spawnNightVisionPlayers.remove(id)) {
                if (!isPlayerSettingEnabled(id, "night_vision")) {
                    Object nvType = Reflect.fieldValue("org.bukkit.potion.PotionEffectType", "NIGHT_VISION");
                    Reflect.call(player, "removePotionEffect", nvType);
                }
            }
        } catch (Exception ignored) { }
    }

    private void syncAllSpawnNightVision() {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (raw instanceof Iterable<?> players) {
                for (Object p : players) syncSpawnNightVision(p);
            }
        } catch (Exception ignored) { }
    }

    public void applyNightVisionSetting(Object player) {
        if (player == null || !isPlayer(player)) return;
        try {
            UUID id = uuid(player);
            boolean settingOn = isPlayerSettingEnabled(id, "night_vision");
            boolean inSpawn = isInSpawnRegion(Reflect.call(player, "getLocation"));
            if (inSpawn) spawnNightVisionPlayers.add(id);
            else spawnNightVisionPlayers.remove(id);
            if (settingOn || inSpawn) {
                grantInfiniteNightVision(player);
            } else {
                Object nvType = Reflect.fieldValue("org.bukkit.potion.PotionEffectType", "NIGHT_VISION");
                Reflect.call(player, "removePotionEffect", nvType);
            }
        } catch (Exception ignored) { }
    }

    public void resetPlayerSettings(Object player) {
        UUID id = uuid(player);
        playerSettingsCache.put(id, new ConcurrentHashMap<>());
        try { db.resetPlayerSettings(id); } catch (Exception ignored) { }
        applyNightVisionSetting(player);
        updateScoreboard(player);
        playUiSound(player, "ui.button.click");
        send(player, "§aĐã khôi phục toàn bộ cài đặt về mặc định.");
    }

    public void playUiSound(Object player, String soundKey) {
        if (player == null || !isPlayer(player)) return;
        try {
            if (!isPlayerSettingEnabled(uuid(player), "sounds")) return;
            Object loc = Reflect.call(player, "getLocation");
            Reflect.call(player, "playSound", loc, soundKey, 0.7f, 1.15f);
        } catch (Exception ignored) { }
    }

    private void hideScoreboard(Object player) {
        try {
            UUID id = uuid(player);
            scoreboards.remove(id);
            objectives.remove(id);
            scoreEntries.remove(id);
            Object manager = Reflect.callStatic("org.bukkit.Bukkit", "getScoreboardManager");
            Object main = Reflect.call(manager, "getMainScoreboard");
            syncNameTagTeams(main);
            Reflect.call(player, "setScoreboard", main);
        } catch (Exception ignored) { }
    }

    private int mobSpawnSettingRadius() {
        return Math.max(64, Math.min(128, cfgInt("settings.mob-spawn-radius", 128)));
    }

    private boolean isNaturalHostileSpawnReason(String reason) {
        if (reason == null) return false;
        return Set.of(
                "NATURAL", "DEFAULT", "CHUNK_GEN", "REINFORCEMENTS", "JOCKEY",
                "PATROL", "VILLAGE_INVASION", "DROWNED", "SLIME_SPLIT", "TRAP",
                "SILVERFISH_BLOCK", "NETHER_PORTAL", "LIGHTNING", "INFECTION",
                "METAMORPHOSIS", "RAID"
        ).contains(reason);
    }

    private boolean isHostileTypeName(String typeName) {
        if (typeName == null) return false;
        if (Set.of("ENDER_DRAGON", "WITHER", "WARDEN").contains(typeName)) return false;
        return Set.of(
                "ZOMBIE", "ZOMBIE_VILLAGER", "HUSK", "DROWNED", "SKELETON", "STRAY", "BOGGED", "PARCHED",
                "WITHER_SKELETON", "CREEPER", "SPIDER", "CAVE_SPIDER", "ENDERMAN", "WITCH",
                "SLIME", "MAGMA_CUBE", "PHANTOM", "BLAZE", "GHAST", "PIGLIN", "PIGLIN_BRUTE",
                "ZOMBIFIED_PIGLIN", "HOGLIN", "ZOGLIN", "PILLAGER", "VINDICATOR", "EVOKER",
                "RAVAGER", "VEX", "ILLUSIONER", "SILVERFISH", "ENDERMITE", "GUARDIAN",
                "ELDER_GUARDIAN", "SHULKER", "BREEZE", "CREAKING", "GIANT"
        ).contains(typeName);
    }

    private boolean shouldBlockHostileMobAt(Object loc) {
        try {
            if (loc == null) return false;
            Object world = Reflect.call(loc, "getWorld");
            if (world == null) return false;
            int radius = mobSpawnSettingRadius();
            double radiusSq = (double) radius * radius;
            double closestOffSq = Double.MAX_VALUE;
            double closestOnSq = Double.MAX_VALUE;
            Object players = Reflect.call(world, "getPlayers");
            if (players instanceof Iterable<?> iterable) {
                for (Object player : iterable) {
                    UUID pid = uuid(player);
                    if (!auth.isAuthenticated(pid)) continue;
                    Object pLoc = Reflect.call(player, "getLocation");
                    double distSq = ((Number) Reflect.call(pLoc, "distanceSquared", loc)).doubleValue();
                    if (distSq > radiusSq) continue;
                    if (!isPlayerSettingEnabled(pid, "mob_spawn")) {
                        if (distSq < closestOffSq) closestOffSq = distSq;
                    } else {
                        if (distSq < closestOnSq) closestOnSq = distSq;
                    }
                }
            }
            return closestOffSq <= radiusSq && closestOffSq <= closestOnSq;
        } catch (Exception e) { return false; }
    }

    private void onMobSpawnSetting(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            String reason = String.valueOf(Reflect.call(event, "getSpawnReason"));
            if (!isNaturalHostileSpawnReason(reason)) return;
            Object entity = Reflect.call(event, "getEntity");
            if (!isHostileMob(entity)) return;
            Object loc = Reflect.call(event, "getLocation");
            if (shouldBlockHostileMobAt(loc)) {
                Reflect.call(event, "setCancelled", true);
            }
        } catch (Exception ignored) { }
    }

    private boolean isHostileMob(Object entity) {
        if (entity == null) return false;
        try {
            String typeName = String.valueOf(Reflect.call(entity, "getType"));
            if (Set.of("ENDER_DRAGON", "WITHER", "WARDEN").contains(typeName)) return false;
            if (isHostileTypeName(typeName)) return true;
            try {
                if (Reflect.type("org.bukkit.entity.Enemy").isInstance(entity)) return true;
            } catch (Exception ignored) { }
            return Reflect.type("org.bukkit.entity.Monster").isInstance(entity);
        } catch (Exception e) { return false; }
    }

    private boolean isProtectedMobEntity(Object entity) {
        if (entity == null) return true;
        try {
            if (isPlayer(entity)) return true;
            String typeName = String.valueOf(Reflect.call(entity, "getType"));
            if ("ARMOR_STAND".equals(typeName)) return true;
            if (getNpcIdFromEntity(entity) > 0L) return true;
            try {
                Object customName = Reflect.call(entity, "getCustomName");
                if (customName != null && !String.valueOf(customName).isBlank()) return true;
            } catch (Exception ignored) { }
            try {
                if (Reflect.type("org.bukkit.entity.Tameable").isInstance(entity)
                        && Boolean.TRUE.equals(Reflect.call(entity, "isTamed"))) return true;
            } catch (Exception ignored) { }
            return false;
        } catch (Exception e) { return true; }
    }

    private boolean isWildMobEntity(Object entity) {
        if (isProtectedMobEntity(entity)) return false;
        try {
            if (Reflect.type("org.bukkit.entity.Mob").isInstance(entity)) return true;
        } catch (Exception ignored) { }
        return isHostileMob(entity);
    }

    private int purgeSpawnRegionMobs() {
        SpawnRegion region = spawnRegionCache;
        if (region == null) return 0;
        int removed = 0;
        try {
            Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", region.world());
            if (world == null) return 0;
            Object living = Reflect.call(world, "getLivingEntities");
            if (living instanceof Iterable<?> entities) {
                for (Object ent : entities) {
                    if (!isWildMobEntity(ent)) continue;
                    if (isInSpawnRegion(Reflect.call(ent, "getLocation"))) {
                        try { Reflect.call(ent, "remove"); removed++; } catch (Exception ignored) { }
                    }
                }
            }
        } catch (Exception ignored) { }
        return removed;
    }

    private int clearHostileMobsNearPlayer(Object player, int radius) {
        if (player == null || !isPlayer(player)) return 0;
        int removed = 0;
        try {
            Object pLoc = Reflect.call(player, "getLocation");
            Object world = Reflect.call(pLoc, "getWorld");
            if (world == null) return 0;
            double radiusSq = (double) radius * radius;
            Object living = Reflect.call(world, "getLivingEntities");
            if (living instanceof Iterable<?> entities) {
                for (Object ent : entities) {
                    if (!isHostileMob(ent) || isProtectedMobEntity(ent)) continue;
                    Object eLoc = Reflect.call(ent, "getLocation");
                    double distSq = ((Number) Reflect.call(pLoc, "distanceSquared", eLoc)).doubleValue();
                    if (distSq <= radiusSq && shouldBlockHostileMobAt(eLoc)) {
                        try { Reflect.call(ent, "remove"); removed++; } catch (Exception ignored) { }
                    }
                }
            }
        } catch (Exception ignored) { }
        return removed;
    }

    private void sweepBlockedMobs() {
        try {
            purgeSpawnRegionMobs();
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (!(online instanceof Iterable<?> players)) return;
            Set<String> worldsWithDisabled = new HashSet<>();
            for (Object player : players) {
                UUID pid = uuid(player);
                if (!auth.isAuthenticated(pid) || isPlayerSettingEnabled(pid, "mob_spawn")) continue;
                Object world = Reflect.call(Reflect.call(player, "getLocation"), "getWorld");
                if (world != null) worldsWithDisabled.add(String.valueOf(Reflect.call(world, "getName")));
            }
            for (String wName : worldsWithDisabled) {
                Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", wName);
                if (world == null) continue;
                Object living = Reflect.call(world, "getLivingEntities");
                if (living instanceof Iterable<?> entities) {
                    for (Object ent : entities) {
                        if (!isHostileMob(ent) || isProtectedMobEntity(ent)) continue;
                        if (shouldBlockHostileMobAt(Reflect.call(ent, "getLocation"))) {
                            try { Reflect.call(ent, "remove"); } catch (Exception ignored) { }
                        }
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    // -------------------- Staff Commands (/spec, /gms, /gm, /tp, /kick, /invsee, /sc) --------------------
    private void specCommand(CommandSender sender) {
        if (!staff(sender) || !isPlayer(sender)) { send(sender, "§cUnknown command."); return; }
        String current = String.valueOf(Reflect.call(sender, "getGameMode"));
        String next = "SPECTATOR".equals(current) ? "SURVIVAL" : "SPECTATOR";
        Reflect.call(sender, "setGameMode", Reflect.enumValue("org.bukkit.GameMode", next));
        send(sender, "SPECTATOR".equals(next) ? "§3[Staff] §aĐã bật chế độ §bSpectator§a." : "§3[Staff] §aĐã quay lại chế độ §fSurvival§a.");
    }

    private void gmsCommand(CommandSender sender) {
        if (!staff(sender) || !isPlayer(sender)) { send(sender, "§cUnknown command."); return; }
        Reflect.call(sender, "setGameMode", Reflect.enumValue("org.bukkit.GameMode", "SURVIVAL"));
        send(sender, "§3[Staff] §aĐã chuyển sang chế độ §fSurvival§a.");
    }

    private void gamemodeCommand(CommandSender sender, String[] args) {
        if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length == 0) {
            send(sender, admin(sender) ? "§e/gm <s|c|a|sp> [player]" : "§e/gm <sp|s> §7hoặc dùng nhanh §e/spec §7/ §e/gms");
            return;
        }
        String mode = switch (args[0].toLowerCase(Locale.ROOT)) {
            case "s", "0", "survival" -> "SURVIVAL";
            case "c", "1", "creative" -> "CREATIVE";
            case "a", "2", "adventure" -> "ADVENTURE";
            case "sp", "spec", "3", "spectator" -> "SPECTATOR";
            default -> null;
        };
        if (mode == null) { send(sender, "§cChế độ không hợp lệ (s, c, a, sp)."); return; }
        boolean isAdm = admin(sender);
        if (!isAdm && !mode.equals("SPECTATOR") && !mode.equals("SURVIVAL")) {
            send(sender, "§cRank Staff chỉ được dùng Spectator (/spec) và Survival (/gms).");
            return;
        }
        Object target;
        if (args.length >= 2) {
            if (!isAdm) { send(sender, "§cRank Staff chỉ đổi gamemode cho bản thân."); return; }
            target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[1]);
            if (target == null) { send(sender, "§cNgười chơi không online."); return; }
        } else {
            if (!isPlayer(sender)) { send(sender, "§e/gm <mode> <player>"); return; }
            target = sender;
        }
        Reflect.call(target, "setGameMode", Reflect.enumValue("org.bukkit.GameMode", mode));
        send(sender, "§aĐã đặt chế độ §e" + mode + " §acho §f" + name(target) + "§a.");
        if (target != sender) send(target, "§aChế độ chơi của bạn đã được đổi sang §e" + mode + "§a.");
    }

    private void tpCommand(CommandSender sender, String[] args) {
        if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length == 1) {
            if (!isPlayer(sender)) { send(sender, "§e/tp <player> <target>"); return; }
            Object target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
            if (target == null) { send(sender, "§cNgười chơi không online."); return; }
            Reflect.call(sender, "teleport", Reflect.call(target, "getLocation"));
            send(sender, "§3[Staff] §aĐã dịch chuyển tới §f" + name(target) + "§a.");
            return;
        }
        if (args.length >= 2 && admin(sender)) {
            Object from = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
            Object to = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[1]);
            if (from == null || to == null) { send(sender, "§cMột trong hai người chơi không online."); return; }
            Reflect.call(from, "teleport", Reflect.call(to, "getLocation"));
            send(sender, "§aĐã dịch chuyển §f" + name(from) + " §atới §f" + name(to) + "§a.");
            return;
        }
        send(sender, admin(sender) ? "§e/tp <player> [target]" : "§e/tp <player>");
    }

    private void kickCommand(CommandSender sender, String[] args) {
        if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/kick <player> [lý do]"); return; }
        Object target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
        if (target == null) { send(sender, "§cNgười chơi không online."); return; }
        try {
            if (isPlayer(sender) && db.staffLevel(db.rank(uuid(target))) >= db.staffLevel(db.rank(uuid(sender)))) {
                send(sender, "§cKhông thể kick người có rank ngang hoặc cao hơn.");
                return;
            }
        } catch (Exception ignored) { }
        String reason = args.length >= 2 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)) : "Vi phạm nội quy Haven SMP";
        Reflect.call(target, "kickPlayer", "§cBạn đã bị kick khỏi Haven SMP\n§7Lý do: §f" + reason);
        broadcast("§3[Staff] §f" + name(target) + " §7đã bị kick bởi §f" + (isPlayer(sender) ? name(sender) : "CONSOLE") + " §8(§f" + reason + "§8)");
    }

    private void invseeCommand(CommandSender sender, String[] args) {
        if (!staff(sender) || !isPlayer(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/invsee <player>"); return; }
        Object target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
        if (target == null) { send(sender, "§cNgười chơi không online."); return; }
        Reflect.call(sender, "openInventory", Reflect.call(target, "getInventory"));
        send(sender, "§3[Staff] §7Đang xem túi đồ của §f" + name(target) + "§7.");
    }

    private void staffChatCommand(CommandSender sender, String[] args) {
        if (!staff(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length == 0) { send(sender, "§e/sc <tin nhắn>"); return; }
        String text = String.join(" ", args);
        String who = isPlayer(sender) ? rankPrefix(safeRankName(uuid(sender))) + "§f" + name(sender) : "§6[Console]";
        String formatted = "§3§l[STAFF] " + who + " §8» §b" + text;
        Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
        if (raw instanceof Collection<?> players) {
            for (Object p : players) {
                if (staff(p)) send(p, formatted);
            }
        }
        getLogger().info("[STAFF] " + (isPlayer(sender) ? name(sender) : "CONSOLE") + ": " + text);
    }

    private String safeRankName(UUID id) {
        try { return db.rank(id); } catch (Exception e) { return "Member"; }
    }

    // -------------------- Player /stats [player] Tracking & GUI --------------------
    private void incrementStat(UUID id, long kills, long deaths, long mobs, long broken, long placed) {
        if (id == null) return;
        long[] buf = pendingStats.computeIfAbsent(id, k -> new long[5]);
        synchronized (buf) {
            buf[0] += kills;
            buf[1] += deaths;
            buf[2] += mobs;
            buf[3] += broken;
            buf[4] += placed;
        }
    }

    private void flushPendingStats(UUID id) {
        if (id == null || db == null) return;
        long[] buf = pendingStats.remove(id);
        if (buf == null) return;
        long k, d, m, b, p;
        synchronized (buf) { k = buf[0]; d = buf[1]; m = buf[2]; b = buf[3]; p = buf[4]; }
        try {
            db.addPlayerStats(id, k, d, m, b, p);
            long[] base = cachedBaseStats.get(id);
            if (base != null) {
                synchronized (base) {
                    base[0] += k; base[1] += d; base[2] += m; base[3] += b; base[4] += p;
                }
            }
        } catch (Exception ignored) { }
    }

    private long[] liveKillsDeaths(UUID id) {
        long[] base = cachedBaseStats.computeIfAbsent(id, u -> {
            try { return db.playerStats(u); } catch (Exception e) { return new long[5]; }
        });
        long k, d;
        synchronized (base) { k = base[0]; d = base[1]; }
        long[] pend = pendingStats.get(id);
        if (pend != null) {
            synchronized (pend) { k += pend[0]; d += pend[1]; }
        }
        return new long[]{k, d};
    }

    private void flushAllPendingStats() {
        for (UUID id : new ArrayList<>(pendingStats.keySet())) flushPendingStats(id);
    }

    private void onEntityDeathStat(Object event) {
        try {
            Object entity = Reflect.call(event, "getEntity");
            if (entity == null || isPlayer(entity)) return;
            Object killer = Reflect.call(entity, "getKiller");
            if (killer != null && isPlayer(killer) && auth.isAuthenticated(uuid(killer))) {
                incrementStat(uuid(killer), 0, 0, 1, 0, 0);
            }
        } catch (Exception ignored) { }
    }

    private void onBlockBreakStat(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player != null && auth.isAuthenticated(uuid(player))) {
                incrementStat(uuid(player), 0, 0, 0, 1, 0);
            }
        } catch (Exception ignored) { }
    }

    private void onBlockPlaceStat(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player != null && auth.isAuthenticated(uuid(player))) {
                incrementStat(uuid(player), 0, 0, 0, 0, 1);
            }
        } catch (Exception ignored) { }
    }

    private void statsCommand(CommandSender sender, String[] args) throws Exception {
        requirePlayer(sender);
        UUID targetId;
        String targetName;
        boolean targetOnline;
        if (args.length == 0) {
            targetId = uuid(sender);
            targetName = name(sender);
            targetOnline = true;
        } else {
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
            if (online != null) {
                targetId = uuid(online);
                targetName = name(online);
                targetOnline = true;
            } else {
                String[] found = db.findUserByName(args[0]);
                if (found == null) {
                    send(sender, "§cKhông tìm thấy người chơi §f" + args[0] + " §ctrong dữ liệu server.");
                    return;
                }
                targetId = UUID.fromString(found[0]);
                targetName = found[1];
                targetOnline = false;
            }
        }
        flushPendingStats(targetId);
        long pt = targetOnline ? totalPlaytimeSeconds(targetId) : db.playtime(targetId);
        long[] stats = db.playerStats(targetId);
        gui.openStats(sender, targetId, targetName, targetOnline, pt, stats);
    }

    // -------------------- Name Tag Rank Prefix Sync (Above-Head + TAB) --------------------
    private void syncAllNameTags() {
        try {
            Object manager = Reflect.callStatic("org.bukkit.Bukkit", "getScoreboardManager");
            if (manager == null) return;
            Object mainBoard = Reflect.call(manager, "getMainScoreboard");
            if (mainBoard != null) syncNameTagTeams(mainBoard);
            for (Object board : scoreboards.values()) {
                if (board != null) syncNameTagTeams(board);
            }
        } catch (Exception ignored) { }
    }

    /** Explicit TAB & NameTag rank slot: Owner (#1) -> Staff (#2) -> Admin (#3) -> +++ -> ++ -> + -> Member. */
    private int tabRankBucket(String rank, int dbPriority) {
        if (rank == null) return 900;
        return switch (rank.toLowerCase(Locale.ROOT)) {
            case "owner" -> 10;
            case "staff" -> 20;
            case "admin" -> 30;
            case "+++" -> 40;
            case "++" -> 50;
            case "+" -> 60;
            case "member" -> 900;
            default -> Math.max(35, Math.min(890, 500 - dbPriority));
        };
    }

    private void syncNameTagTeams(Object board) {
        if (board == null) return;
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (!(raw instanceof Collection<?> players)) return;
            for (Object p : players) {
                UUID pid = uuid(p);
                if (!auth.isAuthenticated(pid)) continue;
                String pName = name(p);
                String rank = db.rank(pid);
                int priority = db.rankPriority(rank);
                int bucket = tabRankBucket(rank, priority);
                String prefix = db.rankPrefix(rank) + " ";
                String teamId = "ltz_" + String.format(Locale.ROOT, "%03d", bucket)
                        + "_" + Integer.toHexString(rank.toLowerCase(Locale.ROOT).hashCode() & 0xFFFF);

                Object existing = Reflect.call(board, "getEntryTeam", pName);
                if (existing != null) {
                    String existingName = String.valueOf(Reflect.call(existing, "getName"));
                    if (existingName.startsWith("ltz_") && !existingName.equals(teamId)) {
                        try { Reflect.call(existing, "removeEntry", pName); } catch (Exception ignored) { }
                    }
                }
                Object team = Reflect.call(board, "getTeam", teamId);
                if (team == null) team = Reflect.call(board, "registerNewTeam", teamId);
                try {
                    Object comp = miniComponent(styledOverheadPrefixMini(rank));
                    Reflect.call(team, "prefix", comp);
                    try {
                        Object white = Reflect.fieldValue("net.kyori.adventure.text.format.NamedTextColor", "WHITE");
                        Reflect.call(team, "color", white);
                    } catch (Exception ignored) { }
                } catch (Exception legacy) {
                    try { Reflect.call(team, "setPrefix", prefix); } catch (Exception ignored) { }
                }
                if (!Boolean.TRUE.equals(Reflect.call(team, "hasEntry", pName))) {
                    try { Reflect.call(team, "addEntry", pName); } catch (Exception ignored) { }
                }
                // Paper 1.21.2+ native TAB ordering (higher value appears higher in TAB list).
                try { Reflect.call(p, "setPlayerListOrder", Math.max(0, 1000 - bucket)); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
    }

    // -------------------- Quick Staff Commands (/addstaff, /removestaff) --------------------
    private void addStaffCommand(CommandSender sender, String[] args) throws Exception {
        if (!admin(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/addstaff <player>"); return; }
        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
        UUID targetId;
        String targetName;
        if (online != null) {
            targetId = uuid(online);
            targetName = name(online);
        } else {
            String[] found = db.findUserByName(args[0]);
            if (found != null) {
                targetId = UUID.fromString(found[0]);
                targetName = found[1];
            } else {
                Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", args[0]);
                targetId = (UUID) Reflect.call(offline, "getUniqueId");
                targetName = args[0];
            }
        }
        int existingLevel = db.staffLevel(db.rank(targetId));
        if (existingLevel >= 2 && !owner(sender)) {
            send(sender, "§cKhông thể đổi rank của Admin/Owner.");
            return;
        }
        db.setRank(targetId, "Staff", 0);
        send(sender, "§aĐã cấp rank §3[Staff] §acho §f" + targetName + "§a.");
        if (online != null) {
            refreshStaffPermissions(online);
            updateScoreboard(online);
            syncAllNameTags();
            try { Reflect.call(online, "updateCommands"); } catch (Exception ignored) { }
            send(online, "§aBạn đã được cấp rank §3[Staff]§a! Dùng §e/spec§a, §e/gms§a, §e/tp§a, §e/vanish§a, §e/baitbase§a, §e/sc§a.");
        }
    }

    private void removeStaffCommand(CommandSender sender, String[] args) throws Exception {
        if (!admin(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length < 1) { send(sender, "§e/removestaff <player>"); return; }
        Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[0]);
        UUID targetId;
        String targetName;
        if (online != null) {
            targetId = uuid(online);
            targetName = name(online);
        } else {
            String[] found = db.findUserByName(args[0]);
            if (found != null) {
                targetId = UUID.fromString(found[0]);
                targetName = found[1];
            } else {
                Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", args[0]);
                targetId = (UUID) Reflect.call(offline, "getUniqueId");
                targetName = args[0];
            }
        }
        String current = db.rank(targetId);
        if (!"Staff".equalsIgnoreCase(current)) {
            send(sender, "§cNgười chơi §f" + targetName + " §chiện đang là rank §f" + current + "§c, không phải Staff.");
            return;
        }
        db.setRank(targetId, "Member", 0);
        send(sender, "§aĐã gỡ rank §3[Staff] §acủa §f" + targetName + " §avà chuyển về Member.");
        if (online != null) {
            refreshStaffPermissions(online);
            updateScoreboard(online);
            syncAllNameTags();
            try { Reflect.call(online, "updateCommands"); } catch (Exception ignored) { }
            send(online, "§eRank Staff của bạn đã được gỡ về §7[Member]§e.");
        }
    }

    // -------------------- Wizox-Style Mini Anti-Cheater Bait Base (/baitbase) --------------------
    private static final String[] BAIT_SPAWNER_MOBS = {
            "ZOMBIE", "SKELETON", "SPIDER", "CREEPER", "BLAZE",
            "COW", "PIG", "IRON_GOLEM", "ENDERMAN", "WITCH", "SLIME"
    };

    private void baitBaseCommand(CommandSender sender, String[] args) throws Exception {
        if (!staff(sender) || !isPlayer(sender)) { send(sender, "§cUnknown command."); return; }
        UUID staffId = uuid(sender);
        if (args.length > 0 && args[0].equalsIgnoreCase("undo")) {
            BaitBaseSnapshot snap = lastBaitBases.remove(staffId);
            if (snap == null) { send(sender, "§cBạn chưa tạo bait base nào gần đây để hoàn tác."); return; }
            Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", snap.world());
            if (world == null) { send(sender, "§cWorld không tồn tại."); return; }
            db.deleteSpawner(snap.world(), snap.spawnerX(), snap.spawnerY(), snap.spawnerZ());
            for (SavedBlock sb : snap.blocks()) {
                try {
                    Object blk = Reflect.call(world, "getBlockAt", sb.x(), sb.y(), sb.z());
                    Reflect.call(blk, "setType", Reflect.enumValue("org.bukkit.Material", sb.material()), false);
                } catch (Exception ignored) { }
            }
            activeBaitBases.removeIf(z -> z.creator().equals(staffId) && z.world().equals(snap.world())
                    && snap.spawnerX() >= z.minX() && snap.spawnerX() <= z.maxX()
                    && snap.spawnerY() >= z.minY() && snap.spawnerY() <= z.maxY()
                    && snap.spawnerZ() >= z.minZ() && snap.spawnerZ() <= z.maxZ());
            send(sender, "§aĐã hoàn tác và xóa sạch mini bait base vừa tạo.");
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("clear")) {
            activeBaitBases.removeIf(z -> z.creator().equals(staffId));
            send(sender, "§aĐã tắt cảnh báo các bait base do bạn đặt.");
            return;
        }

        Object loc = Reflect.call(sender, "getLocation");
        if (isInSpawnRegion(loc)) { send(sender, "§cKhông nên tạo bait base ngay bên trong vùng Spawn."); return; }
        Object world = Reflect.call(loc, "getWorld");
        String worldName = String.valueOf(Reflect.call(world, "getName"));
        int cx = ((Number) Reflect.call(loc, "getBlockX")).intValue();
        int cy = ((Number) Reflect.call(loc, "getBlockY")).intValue();
        int cz = ((Number) Reflect.call(loc, "getBlockZ")).intValue();

        // Place ONLY 4 bait blocks side-by-side with NO outer stone shell:
        // 1 Random Mob Spawner, 1 Cake, 1 Amethyst Cluster, 1 Ender Chest
        int spX = cx - 1, spY = cy, spZ = cz - 1;
        int[][] coords = {
                {spX, spY, spZ},
                {cx, spY, spZ},
                {cx + 1, spY, spZ},
                {cx + 2, spY, spZ}
        };
        List<SavedBlock> snapshot = new ArrayList<>(4);
        for (int[] c : coords) {
            Object blk = Reflect.call(world, "getBlockAt", c[0], c[1], c[2]);
            snapshot.add(new SavedBlock(c[0], c[1], c[2], String.valueOf(Reflect.call(blk, "getType"))));
        }

        String mob = BAIT_SPAWNER_MOBS[java.util.concurrent.ThreadLocalRandom.current().nextInt(BAIT_SPAWNER_MOBS.length)];
        Object spawnerBlock = Reflect.call(world, "getBlockAt", spX, spY, spZ);
        Reflect.call(spawnerBlock, "setType", Reflect.enumValue("org.bukkit.Material", "SPAWNER"), false);
        try {
            Object state = Reflect.call(spawnerBlock, "getState");
            Reflect.call(state, "setSpawnedType", Reflect.enumValue("org.bukkit.entity.EntityType", mob));
            Reflect.call(state, "update", true, false);
        } catch (Exception ignored) { }
        db.saveSpawner(worldName, spX, spY, spZ, mob, 1, staffId.toString());

        Object cakeBlock = Reflect.call(world, "getBlockAt", cx, spY, spZ);
        Reflect.call(cakeBlock, "setType", Reflect.enumValue("org.bukkit.Material", "CAKE"), false);

        Object amethystBlock = Reflect.call(world, "getBlockAt", cx + 1, spY, spZ);
        Reflect.call(amethystBlock, "setType", Reflect.enumValue("org.bukkit.Material", "AMETHYST_CLUSTER"), false);

        Object enderChestBlock = Reflect.call(world, "getBlockAt", cx + 2, spY, spZ);
        Reflect.call(enderChestBlock, "setType", Reflect.enumValue("org.bukkit.Material", "ENDER_CHEST"), false);

        lastBaitBases.put(staffId, new BaitBaseSnapshot(worldName, spX, spY, spZ, snapshot));
        activeBaitBases.add(new BaitBaseZone(staffId, worldName, cx - 2, cy - 1, cz - 2, cx + 3, cy + 2, cz));

        send(sender, "§3§l[BAIT BASE] §aĐã đặt 4 block bẫy tại §f" + worldName + " " + spX + " " + spY + " " + spZ + "§a!");
        send(sender, "§7Gồm: §d1x " + mob + " Spawner §7+ §f1x Bánh Kem §7+ §d1x Amethyst §7+ §51x Ender Chest§7. Staff sẽ nhận cảnh báo ngay khi có người chạm vào!");
        send(sender, "§7Dùng §e/baitbase undo §7để xóa và trả 4 ô block về như cũ.");
    }

    private void onBaitBaseTrigger(Object event) {
        try {
            if (activeBaitBases.isEmpty()) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || staff(player)) return;
            Object block = Reflect.call(event, "getBlock");
            if (block == null) return;
            checkBaitBaseAlert(player, Reflect.call(block, "getLocation"), "đập block");
        } catch (Exception ignored) { }
    }

    private void onBaitBaseInteract(Object event) {
        try {
            if (activeBaitBases.isEmpty()) return;
            if (!String.valueOf(Reflect.call(event, "getAction")).contains("RIGHT_CLICK_BLOCK")) return;
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || staff(player)) return;
            Object block = Reflect.call(event, "getClickedBlock");
            if (block == null) return;
            String type = String.valueOf(Reflect.call(block, "getType"));
            if (!Set.of("SPAWNER", "CAKE", "AMETHYST_CLUSTER", "ENDER_CHEST").contains(type)) return;
            checkBaitBaseAlert(player, Reflect.call(block, "getLocation"), "tương tác " + type);
        } catch (Exception ignored) { }
    }

    private void checkBaitBaseAlert(Object player, Object loc, String action) {
        String w = String.valueOf(Reflect.call(Reflect.call(loc, "getWorld"), "getName"));
        int x = ((Number) Reflect.call(loc, "getBlockX")).intValue();
        int y = ((Number) Reflect.call(loc, "getBlockY")).intValue();
        int z = ((Number) Reflect.call(loc, "getBlockZ")).intValue();
        boolean matched = false;
        for (BaitBaseZone zone : activeBaitBases) {
            if (zone.world().equalsIgnoreCase(w)
                    && x >= zone.minX() && x <= zone.maxX()
                    && y >= zone.minY() && y <= zone.maxY()
                    && z >= zone.minZ() && z <= zone.maxZ()) {
                matched = true;
                break;
            }
        }
        if (!matched) return;
        UUID pid = uuid(player);
        long now = System.currentTimeMillis();
        if (now - baitAlertCooldowns.getOrDefault(pid, 0L) < 5000L) return;
        baitAlertCooldowns.put(pid, now);
        String msg = "§c§l[BAIT BASE] §e" + name(player) + " §7vừa §f" + action + " §7trong base bẫy tại §f" + w + " " + x + " " + y + " " + z + " §8(/tp " + name(player) + ")";
        Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
        if (raw instanceof Collection<?> players) {
            for (Object p : players) {
                if (staff(p)) {
                    send(p, msg);
                    playUiSound(p, "entity.experience_orb.pickup");
                }
            }
        }
        getLogger().info("[BAIT BASE] " + name(player) + " " + action + " at " + w + " " + x + " " + y + " " + z);
    }

    // -------------------- Clean Beginner-Friendly /team & /tc System --------------------
    private void refreshPlayerTeamCache(UUID id) {
        try {
            String[] t = db.teamOfPlayer(id);
            playerTeamNames.put(id, t == null ? "" : t[1]);
        } catch (Exception ignored) { }
    }

    private void refreshTeamMembersCache(long teamId) {
        try {
            String[] t = db.teamById(teamId);
            String tName = t == null ? "" : t[1];
            for (String[] m : db.teamMembers(teamId)) {
                UUID mid = UUID.fromString(m[0]);
                playerTeamNames.put(mid, tName);
                Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", mid);
                if (online != null) updateScoreboard(online);
            }
        } catch (Exception ignored) { }
    }

    public boolean isTeamChatToggled(UUID id) { return teamChatToggled.contains(id); }

    public String pendingTeamInviteLabel(UUID id) {
        TeamInvite inv = teamInvites.get(id);
        if (inv == null) return null;
        if (inv.expiresAt() < System.currentTimeMillis()) {
            teamInvites.remove(id, inv);
            return null;
        }
        return inv.teamName() + " §7(từ §f" + inv.inviterName() + "§7)";
    }

    public void beginTeamCreateDraft(Object player) {
        UUID id = uuid(player);
        teamCreateDrafts.add(id);
        send(player, "§a§l[TEAM] §fNhập §etên Team §fbạn muốn tạo vào khung chat §7(2–16 ký tự, chữ/số/_).");
        send(player, "§7Gõ §cHỦY §7để thoát.");
    }

    private void completeTeamCreateDraft(Object player, String input) {
        UUID id = uuid(player);
        teamCreateDrafts.remove(id);
        if (!Boolean.TRUE.equals(Reflect.call(player, "isOnline"))) return;
        if (input.equalsIgnoreCase("huy") || input.equalsIgnoreCase("hủy") || input.equalsIgnoreCase("cancel")) {
            send(player, "§eĐã hủy tạo team.");
            return;
        }
        String teamName = input.split("\s+")[0];
        if (createTeamInternal(player, teamName)) {
            gui.openTeamMenu(player);
        }
    }

    private boolean createTeamInternal(Object player, String rawName) {
        try {
            UUID id = uuid(player);
            if (db.playerTeamId(id) > 0) { send(player, "§cBạn đã ở trong một team rồi."); return false; }
            String name = rawName == null ? "" : rawName.trim();
            if (!name.matches("[A-Za-z0-9_]{2,16}")) {
                send(player, "§cTên team phải dài 2–16 ký tự và chỉ gồm chữ, số, dấu gạch dưới (_).");
                return false;
            }
            String tag = name.length() <= 4 ? name.toUpperCase(Locale.ROOT) : name.substring(0, 4).toUpperCase(Locale.ROOT);
            long tid = db.createTeam(name, tag, id);
            if (tid == -2L) { send(player, "§cTên team §f" + name + " §cđã tồn tại. Hãy chọn tên khác!"); return false; }
            if (tid <= 0L) { send(player, "§cKhông thể tạo team. Hãy thử lại."); return false; }
            playerTeamNames.put(id, name);
            updateScoreboard(player);
            playUiSound(player, "entity.experience_orb.pickup");
            send(player, "§a§l[TEAM] §aĐã tạo team §b" + name + " §athành công! Gõ §e/team §ađể mở bảng quản lý & mời bạn bè.");
            return true;
        } catch (Exception e) {
            send(player, "§cLỗi tạo team: " + e.getMessage());
            return false;
        }
    }

    public void teamInviteTarget(Object inviter, Object target) {
        try {
            UUID id = uuid(inviter), tid = uuid(target);
            if (id.equals(tid)) { send(inviter, "§cKhông thể tự mời bản thân."); return; }
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(inviter, "§cBạn chưa có team."); return; }
            String role = db.teamMemberRole(id);
            if (!"OWNER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) { send(inviter, "§cChỉ Owner hoặc Admin team được mời."); return; }
            long teamId = Long.parseLong(team[0]);
            int maxMembers = Math.max(2, Math.min(50, cfgInt("teams.max-members", 10)));
            if (db.teamMemberCount(teamId) >= maxMembers) { send(inviter, "§cTeam đã đầy (§f" + maxMembers + " §cthành viên)."); return; }
            if (db.playerTeamId(tid) > 0) { send(inviter, "§c" + name(target) + " đã ở trong một team khác."); return; }
            TeamInvite invite = new TeamInvite(teamId, team[1], id, name(inviter), System.currentTimeMillis() + 60_000L);
            teamInvites.put(tid, invite);
            send(inviter, "§aĐã gửi lời mời vào team §b" + team[1] + " §acho §f" + name(target) + "§a.");
            send(target, "§b§l[TEAM] §f" + name(inviter) + " §7mời bạn vào team §b" + team[1] + "§7! Gõ §a/team accept §7hoặc mở §e/team §7để vào.");
            playUiSound(target, "entity.experience_orb.pickup");
        } catch (Exception e) { send(inviter, "§cKhông thể gửi lời mời."); }
    }

    public void teamAcceptInvite(Object player) {
        try {
            UUID id = uuid(player);
            if (db.playerTeamId(id) > 0) { send(player, "§cBạn đã có team rồi."); return; }
            TeamInvite inv = teamInvites.remove(id);
            if (inv == null || inv.expiresAt() < System.currentTimeMillis()) { send(player, "§cBạn không có lời mời vào team nào (hoặc đã hết hạn)."); return; }
            String[] team = db.teamById(inv.teamId());
            if (team == null) { send(player, "§cTeam này không còn tồn tại."); return; }
            int maxMembers = Math.max(2, Math.min(50, cfgInt("teams.max-members", 10)));
            if (db.teamMemberCount(inv.teamId()) >= maxMembers) { send(player, "§cTeam đã đạt số thành viên tối đa."); return; }
            if (!db.addTeamMember(inv.teamId(), id)) { send(player, "§cKhông thể tham gia team."); return; }
            playerTeamNames.put(id, team[1]);
            updateScoreboard(player);
            notifyTeam(inv.teamId(), "§b§l[TEAM] §a" + name(player) + " §7đã gia nhập team!");
            playUiSound(player, "entity.experience_orb.pickup");
        } catch (Exception e) { send(player, "§cKhông thể chấp nhận lời mời."); }
    }

    public void teamDenyInvite(Object player) {
        TeamInvite inv = teamInvites.remove(uuid(player));
        if (inv == null) { send(player, "§cBạn không có lời mời nào."); return; }
        send(player, "§eĐã từ chối lời mời vào team §b" + inv.teamName() + "§e.");
    }

    public void teamLeave(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(player, "§cBạn chưa ở trong team nào."); return; }
            if ("OWNER".equalsIgnoreCase(db.teamMemberRole(id))) {
                send(player, "§cBạn là Chủ team! Dùng §e/team disband §choặc Shift+Click nút TNT trong §e/team §cđể giải tán.");
                return;
            }
            long teamId = Long.parseLong(team[0]);
            db.removeTeamMember(teamId, id);
            teamChatToggled.remove(id);
            playerTeamNames.put(id, "");
            updateScoreboard(player);
            send(player, "§eBạn đã rời khỏi team §b" + team[1] + "§e.");
            notifyTeam(teamId, "§b§l[TEAM] §e" + name(player) + " §7đã rời khỏi team.");
        } catch (Exception e) { send(player, "§cKhông thể rời team."); }
    }

    public void teamDisband(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(player, "§cBạn chưa ở trong team nào."); return; }
            if (!"OWNER".equalsIgnoreCase(db.teamMemberRole(id))) { send(player, "§cChỉ Chủ team mới được giải tán team."); return; }
            long teamId = Long.parseLong(team[0]);
            List<String[]> members = db.teamMembers(teamId);
            notifyTeam(teamId, "§c§l[TEAM] §7Team §b" + team[1] + " §7đã bị giải tán bởi §f" + name(player) + "§7.");
            db.disbandTeam(teamId);
            for (String[] m : members) {
                UUID mid = UUID.fromString(m[0]);
                teamChatToggled.remove(mid);
                playerTeamNames.put(mid, "");
                Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", mid);
                if (online != null) updateScoreboard(online);
            }
        } catch (Exception e) { send(player, "§cKhông thể giải tán team."); }
    }

    public void teamKickByUuid(Object actor, UUID targetId, String targetName) {
        try {
            UUID id = uuid(actor);
            String[] team = db.teamOfPlayer(id);
            if (team == null) return;
            long teamId = Long.parseLong(team[0]);
            String myRole = db.teamMemberRole(id);
            String targetRole = db.teamMemberRole(targetId);
            if (targetRole == null || db.playerTeamId(targetId) != teamId) { send(actor, "§cNgười chơi không ở trong team của bạn."); return; }
            boolean canKick = "OWNER".equalsIgnoreCase(myRole) || ("ADMIN".equalsIgnoreCase(myRole) && "MEMBER".equalsIgnoreCase(targetRole));
            if (!canKick) { send(actor, "§cBạn không có quyền kick người này."); return; }
            db.removeTeamMember(teamId, targetId);
            teamChatToggled.remove(targetId);
            playerTeamNames.put(targetId, "");
            Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", targetId);
            if (online != null) {
                updateScoreboard(online);
                send(online, "§cBạn đã bị kick khỏi team §b" + team[1] + "§c.");
            }
            notifyTeam(teamId, "§b§l[TEAM] §c" + targetName + " §7đã bị kick khỏi team.");
        } catch (Exception e) { send(actor, "§cKhông thể kick thành viên."); }
    }

    public void teamToggleMemberRole(Object actor, UUID targetId, String targetName) {
        try {
            UUID id = uuid(actor);
            String[] team = db.teamOfPlayer(id);
            if (team == null || !"OWNER".equalsIgnoreCase(db.teamMemberRole(id))) {
                send(actor, "§cChỉ Chủ team mới được thăng/hạ chức thành viên.");
                return;
            }
            long teamId = Long.parseLong(team[0]);
            if (db.playerTeamId(targetId) != teamId) return;
            String cur = db.teamMemberRole(targetId);
            if ("OWNER".equalsIgnoreCase(cur)) return;
            String next = "ADMIN".equalsIgnoreCase(cur) ? "MEMBER" : "ADMIN";
            db.setTeamMemberRole(teamId, targetId, next);
            notifyTeam(teamId, "§b§l[TEAM] §f" + targetName + " §7giờ là " + ("ADMIN".equals(next) ? "§bAdmin" : "§7Member") + " §7của team.");
        } catch (Exception e) { send(actor, "§cKhông thể đổi vai trò."); }
    }

    public void teamSetHome(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(player, "§cBạn chưa có team."); return; }
            String role = db.teamMemberRole(id);
            if (!"OWNER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) { send(player, "§cChỉ Owner hoặc Admin team được đặt Team Home."); return; }
            Object loc = Reflect.call(player, "getLocation");
            Object world = Reflect.call(loc, "getWorld");
            long teamId = Long.parseLong(team[0]);
            db.setTeamHome(teamId, String.valueOf(Reflect.call(world, "getName")),
                    number(Reflect.call(loc, "getX")), number(Reflect.call(loc, "getY")), number(Reflect.call(loc, "getZ")),
                    ((Number) Reflect.call(loc, "getYaw")).floatValue(), ((Number) Reflect.call(loc, "getPitch")).floatValue());
            notifyTeam(teamId, "§b§l[TEAM] §a" + name(player) + " §7đã cập nhật §6Team Home§7!");
        } catch (Exception e) { send(player, "§cKhông thể đặt Team Home."); }
    }

    public void teamTeleportHome(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(player, "§cBạn chưa có team."); return; }
            if (team[4] == null || team[4].isBlank()) { send(player, "§cTeam chưa đặt Team Home. Owner/Admin dùng §e/team sethome§c."); return; }
            teleport(player, team[4], new double[]{
                    Double.parseDouble(team[5]), Double.parseDouble(team[6]), Double.parseDouble(team[7]),
                    Double.parseDouble(team[8]), Double.parseDouble(team[9])
            });
            send(player, "§aĐã dịch chuyển về §6Team Home§a!");
            playUiSound(player, "entity.enderman.teleport");
        } catch (Exception e) { send(player, "§cKhông thể dịch chuyển về Team Home."); }
    }

    public void teamTogglePvp(Object player) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) { send(player, "§cBạn chưa có team."); return; }
            String role = db.teamMemberRole(id);
            if (!"OWNER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) { send(player, "§cChỉ Owner hoặc Admin team được chỉnh Team PvP."); return; }
            long teamId = Long.parseLong(team[0]);
            boolean next = !"1".equals(team[10]);
            db.setTeamPvp(teamId, next);
            notifyTeam(teamId, "§b§l[TEAM] §7Team PvP (đánh nhau trong team) đã chuyển sang: " + (next ? "§c§lBẬT" : "§a§lTẮT"));
        } catch (Exception e) { send(player, "§cKhông thể đổi cài đặt PvP."); }
    }

    public void teamToggleChat(Object player) {
        try {
            UUID id = uuid(player);
            if (db.playerTeamId(id) <= 0) { teamChatToggled.remove(id); send(player, "§cBạn chưa ở trong team nào."); return; }
            if (teamChatToggled.add(id)) send(player, "§b§l[TEAM] §aĐã BẬT chế độ Team Chat. Mọi tin nhắn bạn gõ sẽ chỉ gửi cho team.");
            else send(player, "§b§l[TEAM] §eĐã TẮT chế độ Team Chat (quay lại chat toàn server).");
        } catch (Exception ignored) { }
    }

    private void sendTeamChatMessage(Object player, String message) {
        try {
            UUID id = uuid(player);
            String[] team = db.teamOfPlayer(id);
            if (team == null) {
                teamChatToggled.remove(id);
                send(player, "§cBạn chưa có team.");
                return;
            }
            long teamId = Long.parseLong(team[0]);
            String formatted = "§b§l[" + team[2] + "] §f" + name(player) + " §8» §f" + message;
            notifyTeam(teamId, formatted);
        } catch (Exception ignored) { }
    }

    private void notifyTeam(long teamId, String message) {
        try {
            for (String[] m : db.teamMembers(teamId)) {
                Object online = Reflect.callStatic("org.bukkit.Bukkit", "getPlayer", UUID.fromString(m[0]));
                if (online != null) send(online, message);
            }
        } catch (Exception ignored) { }
    }

    private void onTeamFriendlyFire(Object event) {
        try {
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            Object victim = Reflect.call(event, "getEntity");
            Object damager = Reflect.call(event, "getDamager");
            if (!isPlayer(damager)) {
                try { Object shooter = Reflect.call(damager, "getShooter"); if (isPlayer(shooter)) damager = shooter; } catch (Exception ignored) { }
            }
            if (!isPlayer(victim) || !isPlayer(damager)) return;
            UUID vid = uuid(victim), did = uuid(damager);
            if (vid.equals(did)) return;
            long vTeam = db.playerTeamId(vid);
            if (vTeam <= 0 || vTeam != db.playerTeamId(did)) return;
            if (!db.isTeamPvpEnabled(vTeam)) {
                Reflect.call(event, "setCancelled", true);
            }
        } catch (Exception ignored) { }
    }

    private void teamChatCommand(CommandSender sender, String[] args) {
        requirePlayer(sender);
        if (args.length == 0) { teamToggleChat(sender); return; }
        sendTeamChatMessage(sender, String.join(" ", args));
    }

    private void teamCommand(CommandSender sender, String[] args) throws Exception {
        requirePlayer(sender);
        if (args.length == 0) { gui.openTeamMenu(sender); return; }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "gui", "menu" -> gui.openTeamMenu(sender);
            case "create" -> {
                if (args.length < 2) beginTeamCreateDraft(sender);
                else if (createTeamInternal(sender, args[1])) gui.openTeamMenu(sender);
            }
            case "invite" -> {
                if (args.length < 2) { gui.openTeamInviteGui(sender); return; }
                Object target = Reflect.callStatic("org.bukkit.Bukkit", "getPlayerExact", args[1]);
                if (target == null) { send(sender, "§cNgười chơi không online."); return; }
                teamInviteTarget(sender, target);
            }
            case "accept", "join" -> teamAcceptInvite(sender);
            case "deny", "reject" -> teamDenyInvite(sender);
            case "leave" -> teamLeave(sender);
            case "disband", "delete" -> teamDisband(sender);
            case "sethome" -> teamSetHome(sender);
            case "home" -> teamTeleportHome(sender);
            case "pvp" -> teamTogglePvp(sender);
            case "list" -> gui.openTeamList(sender);
            case "members" -> gui.openTeamMembers(sender);
            case "chat", "c" -> {
                if (args.length < 2) teamToggleChat(sender);
                else sendTeamChatMessage(sender, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            case "kick" -> {
                if (args.length < 2) { send(sender, "§e/team kick <player>"); return; }
                String[] found = db.findUserByName(args[1]);
                if (found == null) { send(sender, "§cKhông tìm thấy người chơi này."); return; }
                teamKickByUuid(sender, UUID.fromString(found[0]), found[1]);
            }
            case "promote", "demote" -> {
                if (args.length < 2) { send(sender, "§e/team " + sub + " <player>"); return; }
                String[] found = db.findUserByName(args[1]);
                if (found == null) { send(sender, "§cKhông tìm thấy người chơi này."); return; }
                teamToggleMemberRole(sender, UUID.fromString(found[0]), found[1]);
            }
            case "info" -> {
                String[] team = args.length >= 2 ? db.teamByName(args[1]) : db.teamOfPlayer(uuid(sender));
                if (team == null) { send(sender, "§cKhông tìm thấy team."); return; }
                long teamId = Long.parseLong(team[0]);
                List<String[]> members = db.teamMembers(teamId);
                List<String> names = new ArrayList<>();
                for (String[] m : members) names.add(("OWNER".equals(m[2]) ? "§6★" : "ADMIN".equals(m[2]) ? "§b★" : "§7") + m[1]);
                send(sender, "§b§lTEAM " + team[1] + " §7[" + team[2] + "] §8| §7PvP: " + ("1".equals(team[10]) ? "§cBẬT" : "§aTẮT"));
                send(sender, "§7Thành viên (" + members.size() + "): " + String.join("§7, ", names));
            }
            default -> {
                send(sender, "§b§lHAVEN TEAM §7— Gõ §e/team §7để mở GUI nhanh!");
                send(sender, "§e/team create <tên> §7| §e/team invite <player> §7| §e/team accept §7| §e/team leave");
                send(sender, "§e/team home §7| §e/team sethome §7| §e/team pvp §7| §e/tc <tin nhắn> §7| §e/team list");
            }
        }
    }

    // -------------------- /discord & Join/Quit Announcements --------------------
    private void discordCommand(CommandSender sender) {
        String url = cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4");
        send(sender, "§8§m----------------------------------------");
        send(sender, "  §9§lDISCORD HAVEN SMP");
        send(sender, "  §7Tham gia cộng đồng Discord tại:");
        try {
            Object mm = Reflect.callStatic("net.kyori.adventure.text.minimessage.MiniMessage", "miniMessage");
            Object comp = Reflect.call(mm, "deserialize",
                    "  <aqua><underlined><click:open_url:'" + url + "'><hover:show_text:'<green>Click để mở Discord!</green>'>" + url + "</hover></click></underlined></aqua>");
            Reflect.call(sender, "sendMessage", comp);
        } catch (Exception e) {
            send(sender, "  §b§n" + url);
        }
        send(sender, "§8§m----------------------------------------");
        playUiSound(sender, "entity.experience_orb.pickup");
    }

    public void sendRankDiscordInfo(Object player, String rankName, String vndPrice) {
        String url = cfgString("discord.invite-url", "https://discord.gg/C4Myre2ZP4");
        send(player, "§8§m────────────────────────────────────");
        send(player, "  §6§lMUA RANK " + rankName + " VĨNH VIỄN §8(" + vndPrice + ")");
        send(player, "  §7Vào Discord Haven SMP để mua gói Lifetime:");
        try {
            Object mm = Reflect.callStatic("net.kyori.adventure.text.minimessage.MiniMessage", "miniMessage");
            Object comp = Reflect.call(mm, "deserialize",
                    "  <aqua><underlined><click:open_url:'" + url + "'><hover:show_text:'<green>Click mở Discord để mua Rank!</green>'>" + url + "</hover></click></underlined></aqua>");
            Reflect.call(player, "sendMessage", comp);
        } catch (Exception e) {
            send(player, "  §b§n" + url);
        }
        send(player, "  §7Gõ §b/discord §7bất kỳ lúc nào để mở lại link.");
        send(player, "§8§m────────────────────────────────────");
        playUiSound(player, "entity.experience_orb.pickup");
    }

    public void refreshPlayerRankDisplay(Object player) {
        if (player == null || !isPlayer(player)) return;
        refreshStaffPermissions(player);
        updateScoreboard(player);
        syncAllNameTags();
        try { Reflect.call(player, "updateCommands"); } catch (Exception ignored) { }
    }

    private void broadcastJoinQuit(String message) {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getOnlinePlayers");
            if (!(raw instanceof Collection<?> players)) return;
            for (Object p : players) {
                UUID pid = uuid(p);
                if (!auth.isAuthenticated(pid)) continue;
                if (isPlayerSettingEnabled(pid, "join_quit")) {
                    send(p, message);
                }
            }
        } catch (Exception ignored) { }
    }

    // -------------------- Sneak + Interact Player -> Open Stats GUI --------------------
    private void onPlayerOrNpcInteract(Object event) {
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !auth.isAuthenticated(uuid(player))) return;
            Object target = Reflect.call(event, "getRightClicked");
            if (target == null) return;
            long npcId = getNpcIdFromEntity(target);
            if (npcId > 0L) {
                Reflect.call(event, "setCancelled", true);
                handleNpcClick(player, npcId, Boolean.TRUE.equals(Reflect.call(player, "isSneaking")));
                return;
            }
            if (Boolean.TRUE.equals(Reflect.call(event, "isCancelled"))) return;
            try {
                Object hand = Reflect.call(event, "getHand");
                if (hand != null && !"HAND".equals(String.valueOf(hand))) return;
            } catch (Exception ignored) { }
            if (isPlayer(target) && Boolean.TRUE.equals(Reflect.call(player, "isSneaking"))) {
                UUID tid = uuid(target);
                if (!auth.isAuthenticated(tid) || vanishedPlayers.contains(tid)) return;
                Reflect.call(event, "setCancelled", true);
                statsCommand((CommandSender) player, new String[]{name(target)});
            }
        } catch (Exception e) {
            getLogger().warning("Entity/NPC interact failed: " + e.getMessage());
        }
    }

    // -------------------- Built-in Persistent Skinned NPCs (/ltzcore npc) --------------------
    private void onNpcInteract(Object event) {
        try {
            Object player = Reflect.call(event, "getPlayer");
            if (player == null || !auth.isAuthenticated(uuid(player))) return;
            Object target = Reflect.call(event, "getRightClicked");
            long npcId = getNpcIdFromEntity(target);
            if (npcId > 0L) {
                Reflect.call(event, "setCancelled", true);
                handleNpcClick(player, npcId, Boolean.TRUE.equals(Reflect.call(player, "isSneaking")));
            }
        } catch (Exception e) {
            getLogger().warning("NPC right-click failed: " + e.getMessage());
        }
    }

    private void onNpcLeftClick(Object event) {
        try {
            Object target = Reflect.call(event, "getEntity");
            long npcId = getNpcIdFromEntity(target);
            if (npcId <= 0L) return;
            Reflect.call(event, "setCancelled", true);
            Object damager = Reflect.call(event, "getDamager");
            if (isPlayer(damager) && auth.isAuthenticated(uuid(damager))) {
                handleNpcClick(damager, npcId, Boolean.TRUE.equals(Reflect.call(damager, "isSneaking")));
            }
        } catch (Exception e) {
            getLogger().warning("NPC left-click failed: " + e.getMessage());
        }
    }

    private long getNpcIdFromEntity(Object entity) {
        if (entity == null) return -1L;
        try {
            // Layer 1: Scoreboard tag (fastest)
            Object tags = Reflect.call(entity, "getScoreboardTags");
            if (tags instanceof Iterable<?> iterable) {
                for (Object tag : iterable) {
                    String s = String.valueOf(tag);
                    if (s.startsWith("haven_npc:")) {
                        long parsed = parseLong(s.substring("haven_npc:".length()), -1L);
                        if (parsed > 0L) return parsed;
                    }
                }
            }
            // Layer 2: Cached entity UUID map
            UUID entId = (UUID) Reflect.call(entity, "getUniqueId");
            if (entId != null) {
                for (Map.Entry<Long, UUID> entry : spawnedNpcEntities.entrySet()) {
                    if (entId.equals(entry.getValue())) return entry.getKey();
                }
            }
            // Layer 3: ArmorStand position fallback against DB (auto-repairs missing tags)
            if ("ARMOR_STAND".equals(String.valueOf(Reflect.call(entity, "getType")))) {
                Object loc = Reflect.call(entity, "getLocation");
                String wName = String.valueOf(Reflect.call(Reflect.call(loc, "getWorld"), "getName"));
                double ex = number(Reflect.call(loc, "getX"));
                double ey = number(Reflect.call(loc, "getY"));
                double ez = number(Reflect.call(loc, "getZ"));
                for (String[] row : db.allNpcs()) {
                    if (!wName.equalsIgnoreCase(row[2])) continue;
                    double dx = Double.parseDouble(row[3]) - ex;
                    double dy = Double.parseDouble(row[4]) - ey;
                    double dz = Double.parseDouble(row[5]) - ez;
                    if (dx * dx + dy * dy + dz * dz <= 2.25) {
                        long id = Long.parseLong(row[0]);
                        try { Reflect.call(entity, "addScoreboardTag", "haven_npc:" + id); } catch (Exception ignored) { }
                        if (entId != null) spawnedNpcEntities.put(id, entId);
                        return id;
                    }
                }
            }
        } catch (Exception ignored) { }
        return -1L;
    }

    private void handleNpcClick(Object player, long npcId, boolean sneaking) {
        try {
            UUID pid = uuid(player);
            long now = System.currentTimeMillis();
            if (now - npcClickCooldowns.getOrDefault(pid, 0L) < 300L) return;
            npcClickCooldowns.put(pid, now);
            String matchedAction = null;
            for (String[] row : db.allNpcs()) {
                if (Long.parseLong(row[0]) == npcId) {
                    matchedAction = row[1].toLowerCase(Locale.ROOT);
                    break;
                }
            }
            if (matchedAction == null) return;
            playUiSound(player, "ui.button.click");
            switch (matchedAction) {
                case "discord" -> discordCommand((CommandSender) player);
                case "welcome", "welcome_lobby" -> showWelcomeNpcMessage(player);
                case "smp", "haven_smp", "survival" -> enterSmpFromNpc(player);
                case "rank", "ranks" -> gui.openRanks(player);
                case "rtp" -> {
                    if (sneaking) randomTeleport((CommandSender) player, new String[]{"overworld"});
                    else gui.openRtpGui(player);
                }
                case "profile", "stats" -> gui.openProfile(player);
                default -> gui.openMain(player);
            }
        } catch (Exception e) {
            getLogger().warning("NPC click failed: " + e.getMessage());
        }
    }

    private void onChunkLoadNpcs(Object event) {
        try {
            Object chunk = Reflect.call(event, "getChunk");
            if (chunk == null) return;
            String wName = String.valueOf(Reflect.call(Reflect.call(chunk, "getWorld"), "getName"));
            int cx = ((Number) Reflect.call(chunk, "getX")).intValue();
            int cz = ((Number) Reflect.call(chunk, "getZ")).intValue();
            for (String[] row : db.allNpcs()) {
                if (!wName.equalsIgnoreCase(row[2])) continue;
                int ncx = Math.floorDiv((int) Math.floor(Double.parseDouble(row[3])), 16);
                int ncz = Math.floorDiv((int) Math.floor(Double.parseDouble(row[5])), 16);
                if (ncx == cx && ncz == cz) {
                    ensureNpcEntitySpawned(row);
                }
            }
        } catch (Exception ignored) { }
    }

    private void respawnAllNpcs() {
        try {
            for (String[] row : db.allNpcs()) {
                ensureNpcEntitySpawned(row);
            }
        } catch (Exception e) {
            getLogger().warning("Could not spawn persistent NPCs: " + e.getMessage());
        }
    }

    private boolean ensureNpcEntitySpawned(String[] row) {
        try {
            long id = Long.parseLong(row[0]);
            String action = row[1].toLowerCase(Locale.ROOT);
            String worldName = row[2];
            double x = Double.parseDouble(row[3]);
            double y = Double.parseDouble(row[4]);
            double z = Double.parseDouble(row[5]);
            float yaw = Float.parseFloat(row[6]);
            float pitch = Float.parseFloat(row[7]);
            String skinName = row[8];

            Object world = Reflect.callStatic("org.bukkit.Bukkit", "getWorld", worldName);
            if (world == null) return false;
            int cx = Math.floorDiv((int) Math.floor(x), 16);
            int cz = Math.floorDiv((int) Math.floor(z), 16);
            if (!Boolean.TRUE.equals(Reflect.call(world, "isChunkLoaded", cx, cz))) return false;

            String marker = "haven_npc:" + id;
            Object existingEntities = Reflect.call(world, "getEntities");
            boolean found = false;
            if (existingEntities instanceof Iterable<?> entities) {
                for (Object ent : entities) {
                    Object tags = Reflect.call(ent, "getScoreboardTags");
                    if (tags instanceof Collection<?> col && col.contains(marker)) {
                        if (!found && Boolean.TRUE.equals(Reflect.call(ent, "isValid"))) {
                            found = true;
                            spawnedNpcEntities.put(id, (UUID) Reflect.call(ent, "getUniqueId"));
                            equipNpcArmorStand(ent, action, skinName);
                        } else {
                            try { Reflect.call(ent, "remove"); } catch (Exception ignored) { }
                        }
                    }
                }
            }
            if (found) return true;

            Object loc = Reflect.construct("org.bukkit.Location", world, x, y, z, yaw, pitch);
            Object type = Reflect.enumValue("org.bukkit.entity.EntityType", "ARMOR_STAND");
            Object stand;
            spawningHavenNpc = true;
            try {
                stand = Reflect.call(world, "spawnEntity", loc, type);
            } finally {
                spawningHavenNpc = false;
            }
            if (stand == null || !Boolean.TRUE.equals(Reflect.call(stand, "isValid"))) {
                getLogger().warning("NPC #" + id + " spawn was blocked by another plugin or region rule.");
                return false;
            }
            Reflect.call(stand, "addScoreboardTag", marker);
            try { Reflect.call(stand, "setPersistent", true); } catch (Exception ignored) { }
            equipNpcArmorStand(stand, action, skinName);
            spawnedNpcEntities.put(id, (UUID) Reflect.call(stand, "getUniqueId"));
            return true;
        } catch (Exception e) {
            getLogger().warning("Failed to spawn NPC #" + row[0] + ": " + e.getMessage());
            return false;
        }
    }

    private void equipNpcArmorStand(Object stand, String action, String customSkin) {
        try {
            Reflect.call(stand, "setBasePlate", false);
            Reflect.call(stand, "setArms", true);
            Reflect.call(stand, "setGravity", false);
            Reflect.call(stand, "setInvulnerable", false);
            try { Reflect.call(stand, "setMarker", false); } catch (Exception ignored) { }
            Reflect.call(stand, "setCanPickupItems", false);
            Reflect.call(stand, "setRemoveWhenFarAway", false);
            Reflect.call(stand, "setCustomNameVisible", true);

            String title;
            String defaultSkin;
            String chestMat;
            String legMat;
            String bootMat;
            String handMat;
            Integer leatherColorRgb = null;

            switch (action) {
                case "discord" -> {
                    title = "§9§lDISCORD §8• §fClick để vào";
                    defaultSkin = "Discord";
                    chestMat = "LEATHER_CHESTPLATE";
                    legMat = "LEATHER_LEGGINGS";
                    bootMat = "LEATHER_BOOTS";
                    handMat = "AMETHYST_SHARD";
                    leatherColorRgb = 0x5865F2;
                }
                case "rank", "ranks" -> {
                    title = "§6§lMUA RANK §8• §e+ / ++ / +++";
                    defaultSkin = "King";
                    chestMat = "GOLDEN_CHESTPLATE";
                    legMat = "GOLDEN_LEGGINGS";
                    bootMat = "GOLDEN_BOOTS";
                    handMat = "NETHER_STAR";
                }
                case "rtp" -> {
                    title = "§a§lRANDOM TELEPORT §8• §f/rtp";
                    defaultSkin = "MHF_Enderman";
                    chestMat = "DIAMOND_CHESTPLATE";
                    legMat = "DIAMOND_LEGGINGS";
                    bootMat = "DIAMOND_BOOTS";
                    handMat = "ENDER_PEARL";
                }
                case "smp", "haven_smp", "survival" -> {
                    title = "§a§lHAVEN SMP §8• §fCLICK ĐỂ VÀO";
                    defaultSkin = "MHF_Villager";
                    chestMat = "DIAMOND_CHESTPLATE";
                    legMat = "IRON_LEGGINGS";
                    bootMat = "IRON_BOOTS";
                    handMat = "DIAMOND_SWORD";
                }
                case "welcome", "welcome_lobby" -> {
                    title = "§6§lWELCOME TO HAVEN";
                    defaultSkin = "Ltzpaul_";
                    chestMat = "GOLDEN_CHESTPLATE";
                    legMat = "GOLDEN_LEGGINGS";
                    bootMat = "GOLDEN_BOOTS";
                    handMat = "NETHER_STAR";
                }
                default -> {
                    title = "§b§lHỒ SƠ CỦA BẠN §8• §fProfile";
                    defaultSkin = "Notch";
                    chestMat = "IRON_CHESTPLATE";
                    legMat = "IRON_LEGGINGS";
                    bootMat = "IRON_BOOTS";
                    handMat = "BOOK";
                }
            }

            Reflect.call(stand, "setCustomName", title);
            String skinToUse = (customSkin != null && !customSkin.isBlank()) ? customSkin : defaultSkin;
            Object head = buildSkinnedHead(skinToUse, stand);
            Object eq = Reflect.call(stand, "getEquipment");
            if (eq != null) {
                if (head != null) Reflect.call(eq, "setHelmet", head);
                Reflect.call(eq, "setChestplate", buildNpcArmorPiece(chestMat, leatherColorRgb));
                Reflect.call(eq, "setLeggings", buildNpcArmorPiece(legMat, leatherColorRgb));
                Reflect.call(eq, "setBoots", buildNpcArmorPiece(bootMat, leatherColorRgb));
                Reflect.call(eq, "setItemInMainHand", Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", handMat)));
            }
        } catch (Exception ignored) { }
    }

    private Object buildNpcArmorPiece(String matName, Integer rgb) {
        Object stack = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", matName));
        if (rgb != null) {
            try {
                Object meta = Reflect.call(stack, "getItemMeta");
                Object color = Reflect.callStatic("org.bukkit.Color", "fromRGB", rgb.intValue());
                Reflect.call(meta, "setColor", color);
                Reflect.call(stack, "setItemMeta", meta);
            } catch (Exception ignored) { }
        }
        return stack;
    }

    private Object buildSkinnedHead(String skinOwnerName, Object stand) {
        try {
            Object head = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", "PLAYER_HEAD"));
            Object meta = Reflect.call(head, "getItemMeta");
            try {
                Object profile = Reflect.callStatic("org.bukkit.Bukkit", "createProfile", skinOwnerName);
                Reflect.call(meta, "setPlayerProfile", profile);
                try {
                    Object future = Reflect.call(profile, "update");
                    if (future instanceof java.util.concurrent.CompletableFuture<?> cf) {
                        cf.thenAccept(updated -> {
                            if (updated == null || stand == null) return;
                            Reflect.scheduleLater(this, () -> {
                                try {
                                    if (!Boolean.TRUE.equals(Reflect.call(stand, "isValid"))) return;
                                    Object h2 = Reflect.construct("org.bukkit.inventory.ItemStack", Reflect.enumValue("org.bukkit.Material", "PLAYER_HEAD"));
                                    Object m2 = Reflect.call(h2, "getItemMeta");
                                    Reflect.call(m2, "setPlayerProfile", updated);
                                    Reflect.call(h2, "setItemMeta", m2);
                                    Object eq2 = Reflect.call(stand, "getEquipment");
                                    if (eq2 != null) Reflect.call(eq2, "setHelmet", h2);
                                } catch (Exception ignored) { }
                            }, 1L);
                        });
                    }
                } catch (Exception ignored) { }
            } catch (Exception legacy) {
                Object offline = Reflect.callStatic("org.bukkit.Bukkit", "getOfflinePlayer", skinOwnerName);
                Reflect.call(meta, "setOwningPlayer", offline);
            }
            Reflect.call(head, "setItemMeta", meta);
            return head;
        } catch (Exception e) {
            return null;
        }
    }

    private void removeNpcEntityById(long id) {
        try {
            String marker = "haven_npc:" + id;
            Object worlds = Reflect.callStatic("org.bukkit.Bukkit", "getWorlds");
            if (worlds instanceof Iterable<?> wList) {
                for (Object w : wList) {
                    Object entities = Reflect.call(w, "getEntities");
                    if (entities instanceof Iterable<?> eList) {
                        for (Object ent : eList) {
                            Object tags = Reflect.call(ent, "getScoreboardTags");
                            if (tags instanceof Collection<?> col && col.contains(marker)) {
                                try { Reflect.call(ent, "remove"); } catch (Exception ignored) { }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) { }
        spawnedNpcEntities.remove(id);
    }

    private void npcCommand(CommandSender sender, String[] args) throws Exception {
        if (!admin(sender)) { send(sender, "§cUnknown command."); return; }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            send(sender, "§6§lHAVEN NPC §7— Các lệnh quản lý NPC có Skin:");
            send(sender, "§e/ltzcore npc spawn <smp|welcome|discord|rank|rtp|profile> [tên_skin]");
            send(sender, "§e/ltzcore npc remove [id|smp|welcome|discord|rank|rtp|profile]");
            send(sender, "§e/ltzcore npc list §7| §e/ltzcore npc respawn");
            return;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("spawn") || sub.equals("create")) {
            requirePlayer(sender);
            if (args.length < 2) {
                send(sender, "§e/ltzcore npc spawn <smp|welcome|discord|rank|rtp|profile> [tên_skin]");
                return;
            }
            String action = args[1].toLowerCase(Locale.ROOT);
            if (!Set.of("smp", "welcome", "discord", "rank", "rtp", "profile").contains(action)) {
                send(sender, "§cLoại NPC không hợp lệ. Chọn: §esmp§c, §ewelcome§c, §ediscord§c, §erank§c, §ertp§c, §eprofile");
                return;
            }
            String skinName = args.length >= 3 ? args[2] : "";
            Object loc = Reflect.call(sender, "getLocation");
            Object world = Reflect.call(loc, "getWorld");
            String wName = String.valueOf(Reflect.call(world, "getName"));
            double x = number(Reflect.call(loc, "getX"));
            double y = number(Reflect.call(loc, "getY"));
            double z = number(Reflect.call(loc, "getZ"));
            float yaw = ((Number) Reflect.call(loc, "getYaw")).floatValue();
            float pitch = ((Number) Reflect.call(loc, "getPitch")).floatValue();

            long id = db.createNpc(action, wName, x, y, z, yaw, pitch, skinName);
            if (id <= 0L) { send(sender, "§cKhông thể lưu NPC vào database."); return; }
            boolean spawned = ensureNpcEntitySpawned(new String[]{
                    String.valueOf(id), action, wName, String.valueOf(x), String.valueOf(y),
                    String.valueOf(z), String.valueOf(yaw), String.valueOf(pitch), skinName
            });
            if (spawned) {
                send(sender, "§aĐã tạo NPC §f#" + id + " §7(chức năng: §e" + action.toUpperCase(Locale.ROOT) + "§7) tại vị trí của bạn!");
            } else {
                send(sender, "§cĐã lưu NPC #" + id + " nhưng không thể spawn entity tại đây (hãy kiểm tra console).");
            }
            return;
        }
        if (sub.equals("remove") || sub.equals("delete")) {
            if (args.length >= 2) {
                long targetId = parseLong(args[1], -1L);
                if (targetId > 0L) {
                    if (db.deleteNpc(targetId)) {
                        removeNpcEntityById(targetId);
                        send(sender, "§aĐã xóa NPC §f#" + targetId + "§a.");
                    } else {
                        send(sender, "§cKhông tìm thấy NPC #" + targetId + ".");
                    }
                    return;
                }
                String targetAction = args[1].toLowerCase(Locale.ROOT);
                List<String[]> all = db.allNpcs();
                int removed = 0;
                for (String[] row : all) {
                    if (row[1].equalsIgnoreCase(targetAction)) {
                        long nid = Long.parseLong(row[0]);
                        db.deleteNpc(nid);
                        removeNpcEntityById(nid);
                        removed++;
                    }
                }
                send(sender, removed > 0 ? "§aĐã xóa §f" + removed + " §aNPC loại §e" + targetAction + "§a." : "§cKhông tìm thấy NPC loại này.");
                return;
            }
            requirePlayer(sender);
            Object pLoc = Reflect.call(sender, "getLocation");
            String pWorld = String.valueOf(Reflect.call(Reflect.call(pLoc, "getWorld"), "getName"));
            double px = number(Reflect.call(pLoc, "getX"));
            double py = number(Reflect.call(pLoc, "getY"));
            double pz = number(Reflect.call(pLoc, "getZ"));
            long nearestId = -1L;
            String nearestAction = "";
            double bestDistSq = 36.0;
            for (String[] row : db.allNpcs()) {
                if (!pWorld.equalsIgnoreCase(row[2])) continue;
                double dx = Double.parseDouble(row[3]) - px;
                double dy = Double.parseDouble(row[4]) - py;
                double dz = Double.parseDouble(row[5]) - pz;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    nearestId = Long.parseLong(row[0]);
                    nearestAction = row[1];
                }
            }
            if (nearestId <= 0L) {
                send(sender, "§cKhông có NPC nào trong phạm vi 6 block. Đứng gần NPC hoặc dùng §e/ltzcore npc remove <id>");
                return;
            }
            db.deleteNpc(nearestId);
            removeNpcEntityById(nearestId);
            send(sender, "§aĐã xóa NPC gần nhất §f#" + nearestId + " §7(" + nearestAction + ")§a.");
            return;
        }
        if (sub.equals("list")) {
            List<String[]> list = db.allNpcs();
            if (list.isEmpty()) { send(sender, "§7Chưa có NPC nào được tạo."); return; }
            send(sender, "§6§lHAVEN SMP — DANH SÁCH NPC (" + list.size() + ")");
            for (String[] r : list) {
                send(sender, "§e#" + r[0] + " §f" + r[1].toUpperCase(Locale.ROOT) + " §7@ §f" + r[2] + " " + (int) Double.parseDouble(r[3]) + ", " + (int) Double.parseDouble(r[4]) + ", " + (int) Double.parseDouble(r[5]));
            }
            return;
        }
        if (sub.equals("respawn")) {
            respawnAllNpcs();
            send(sender, "§aĐã làm mới toàn bộ NPC.");
            return;
        }
        send(sender, "§e/ltzcore npc <spawn|remove|list|respawn>");
    }

    private void updateAllScoreboards() {
        try { if(life.tick()) { awardLifeStealRewards(); broadcast("§cLifeSteal Event đã tự động kết thúc. SMP trở về bình thường."); } } catch(Exception ignored) {}
        try {
            Collection<?> players=(Collection<?>)Reflect.callStatic("org.bukkit.Bukkit","getOnlinePlayers");
            int online = players.size();
            boolean sbEnabled = cfgBoolean("scoreboard.enabled", true);
            for(Object player:players){
                if(!auth.isAuthenticated(uuid(player))) continue;
                if(sbEnabled) updateScoreboard(player);
                else updateTabList(player, db.rank(uuid(player)), online);
            }
        } catch(Exception e){getLogger().fine("Scoreboard update skipped: "+e.getMessage());}
    }

    private String escapeMini(String input) {
        if (input == null) return "";
        return input.replace("<", "\\<").replace(">", "\\>");
    }

    private Object miniComponent(String mmText) {
        Object mm = Reflect.callStatic("net.kyori.adventure.text.minimessage.MiniMessage", "miniMessage");
        return Reflect.call(mm, "deserialize", mmText);
    }

    private String styledRankNameMini(String rank) {
        if (rank == null) return "<#94A3B8>Member";
        return switch (rank.toLowerCase(Locale.ROOT)) {
            case "owner" -> "<gradient:#FF8C00:#FFE066>Owner</gradient>";
            case "admin" -> "<gradient:#FF3B5C:#FF8FA3>Admin</gradient>";
            case "staff" -> "<gradient:#00C6FF:#72EFDD>Staff</gradient>";
            case "+++" -> "<gradient:#D946EF:#F472B6>+++</gradient>";
            case "++" -> "<gradient:#0EA5E9:#7DD3FC>++</gradient>";
            case "+" -> "<gradient:#22C55E:#86EFAC>+</gradient>";
            case "member" -> "<#CBD5E1>Member";
            default -> {
                try { yield convertLegacyToMiniMessage(db.rankPrefix(rank)); }
                catch (Exception e) { yield "<#CBD5E1>" + escapeMini(rank); }
            }
        };
    }

    /** Crisp, vibrant RGB gradient rank badge rendered above player heads (nametags). */
    private String styledOverheadPrefixMini(String rank) {
        if (rank == null) return "<#94A3B8>Member ";
        return switch (rank.toLowerCase(Locale.ROOT)) {
            case "owner" -> "<gradient:#FF8C00:#FFE066><bold>OWNER</bold></gradient> ";
            case "admin" -> "<gradient:#FF3B5C:#FF8FA3><bold>ADMIN</bold></gradient> ";
            case "staff" -> "<gradient:#00C6FF:#72EFDD><bold>STAFF</bold></gradient> ";
            case "+++" -> "<gradient:#D946EF:#F472B6><bold>+++</bold></gradient> ";
            case "++" -> "<gradient:#0EA5E9:#7DD3FC><bold>++</bold></gradient> ";
            case "+" -> "<gradient:#22C55E:#86EFAC><bold>+</bold></gradient> ";
            case "member" -> "<#94A3B8>Member ";
            default -> {
                try { yield convertLegacyToMiniMessage(db.rankPrefix(rank)) + " "; }
                catch (Exception e) { yield "<#94A3B8>" + escapeMini(rank) + " "; }
            }
        };
    }

    /** Sleek KingMC-inspired TAB list prefix with subtle vertical separator. */
    private String styledTabPrefixMini(String rank) {
        if (rank == null) return "<#94A3B8>Member <#475569>│ ";
        return switch (rank.toLowerCase(Locale.ROOT)) {
            case "owner" -> "<gradient:#FF8C00:#FFE066><bold>OWNER</bold></gradient> <#475569>│ ";
            case "admin" -> "<gradient:#FF3B5C:#FF8FA3><bold>ADMIN</bold></gradient> <#475569>│ ";
            case "staff" -> "<gradient:#00C6FF:#72EFDD><bold>STAFF</bold></gradient> <#475569>│ ";
            case "+++" -> "<gradient:#D946EF:#F472B6><bold>+++</bold></gradient> <#475569>│ ";
            case "++" -> "<gradient:#0EA5E9:#7DD3FC><bold>++</bold></gradient> <#475569>│ ";
            case "+" -> "<gradient:#22C55E:#86EFAC><bold>+</bold></gradient> <#475569>│ ";
            case "member" -> "<#94A3B8>Member <#475569>│ ";
            default -> {
                try { yield convertLegacyToMiniMessage(db.rankPrefix(rank)) + " <#475569>│ "; }
                catch (Exception e) { yield "<#94A3B8>" + escapeMini(rank) + " <#475569>│ "; }
            }
        };
    }

    private String formatHudCompact(long value) {
        return MoneyFormat.compact(value).toUpperCase(Locale.ROOT);
    }

    private static final java.time.ZoneOffset GMT_PLUS_7 = java.time.ZoneOffset.ofHours(7);
    private static final java.time.format.DateTimeFormatter GMT7_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final java.time.format.DateTimeFormatter GMT7_TIME_FMT = java.time.format.DateTimeFormatter.ofPattern("HH:mm");

    private String[] currentGmt7DateAndTime() {
        java.time.OffsetDateTime nowVn = java.time.Instant.now().atOffset(GMT_PLUS_7);
        String dayTag = switch (nowVn.getDayOfWeek()) {
            case MONDAY -> "T2";
            case TUESDAY -> "T3";
            case WEDNESDAY -> "T4";
            case THURSDAY -> "T5";
            case FRIDAY -> "T6";
            case SATURDAY -> "T7";
            case SUNDAY -> "CN";
        };
        return new String[]{ dayTag + " " + nowVn.format(GMT7_DATE_FMT), nowVn.format(GMT7_TIME_FMT) };
    }

    private double currentTps() {
        try {
            Object raw = Reflect.callStatic("org.bukkit.Bukkit", "getTPS");
            if (raw instanceof double[] arr && arr.length > 0) return Math.min(20.0, Math.max(0.0, arr[0]));
        } catch (Exception ignored) { }
        return 20.0;
    }

    private void updateTabList(Object player, String rank, int online) {
        try {
            String ip = escapeMini(cfgString("motd.ip", "havens.mcsmp.club"));
            String pName = escapeMini(name(player));
            int ping = 0;
            try { ping = ((Number) Reflect.call(player, "getPing")).intValue(); } catch (Exception ignored) { }
            double tps = currentTps();
            String pingHex = ping < 80 ? "#4ADE80" : (ping < 160 ? "#FACC15" : "#FB7185");
            String tpsHex = tps >= 19.0 ? "#4ADE80" : (tps >= 17.0 ? "#FACC15" : "#FB7185");
            String tpsStr = String.format(Locale.ROOT, "%.1f", tps);

            try {
                Object listNameComp = miniComponent(styledTabPrefixMini(rank) + "<#F8FAFC>" + pName);
                Reflect.call(player, "playerListName", listNameComp);

                String hairline = "<gradient:#1E293B:#38BDF8:#FFE066:#38BDF8:#1E293B><strikethrough>                            </strikethrough></gradient>";
                String headerMm = "\n"
                        + "<#38BDF8>✦  <gradient:#FF9500:#FFF3B0:#FFB703><bold>HAVEN SMP</bold></gradient>  <#38BDF8>✦\n"
                        + "<#94A3B8>Survival 1.21  <#475569>•  <#CBD5E1>Season 1\n"
                        + hairline + "\n";
                String footerMm = "\n"
                        + hairline + "\n"
                        + "<#4ADE80>● <#94A3B8>Online: <#F8FAFC>" + online
                        + "   <#475569>│   "
                        + "<#38BDF8>⚡ <#94A3B8>Ping: <" + pingHex + ">" + ping + "ms"
                        + "   <#475569>│   "
                        + "<#FBBF24>✦ <#94A3B8>TPS: <" + tpsHex + ">" + tpsStr + "\n\n"
                        + "<gradient:#38BDF8:#F8FAFC:#FFE066>" + ip + "</gradient>\n";
                Reflect.call(player, "sendPlayerListHeaderAndFooter", miniComponent(headerMm), miniComponent(footerMm));
                return;
            } catch (Exception ignored) { }

            // Safe legacy fallback
            String prefix = rankPrefix(rank);
            Reflect.call(player, "setPlayerListName", prefix + "§f" + name(player));
            String pingColor = ping < 80 ? "§a" : (ping < 160 ? "§e" : "§c");
            String header = "\n§b✦ §6§lHAVEN SMP §b✦\n§7Survival 1.21 §8• §fSeason 1\n";
            String footer = "\n§a● §7Online: §f" + online + " §8│ §b⚡ §7Ping: " + pingColor + ping + "ms §8│ §e✦ §7TPS: §a" + tpsStr + "\n\n§b" + cfgString("motd.ip", "havens.mcsmp.club") + "\n";
            Reflect.call(player, "setPlayerListHeaderFooter", header, footer);
        } catch (Exception ignored) { }
    }

    private void updateScoreboard(Object player) {
        try {
            UUID id=uuid(player);
            String rank = db.rank(id);
            int online = ((Collection<?>)Reflect.callStatic("org.bukkit.Bukkit","getOnlinePlayers")).size();
            updateTabList(player, rank, online);
            if (!isPlayerSettingEnabled(id, "scoreboard")) {
                hideScoreboard(player);
                return;
            }
            Object board=scoreboards.get(id),objective=objectives.get(id);
            if(board==null||objective==null){
                Object manager=Reflect.callStatic("org.bukkit.Bukkit","getScoreboardManager");
                board=Reflect.call(manager,"getNewScoreboard");
                objective=Reflect.call(board,"registerNewObjective","ltzcore","dummy","§6§lHAVEN SMP");
                Reflect.call(objective,"setDisplaySlot",Reflect.enumValue("org.bukkit.scoreboard.DisplaySlot","SIDEBAR"));
                try {
                    Reflect.call(objective, "displayName", miniComponent(" <#38BDF8>✦ <gradient:#FF9500:#FFF3B0:#FFB703><bold>HAVEN SMP</bold></gradient> <#38BDF8>✦ "));
                } catch (Exception ignored) { }
                try {
                    Object blankFmt = Reflect.callStatic("io.papermc.paper.scoreboard.numbers.NumberFormat", "blank");
                    Reflect.call(objective, "numberFormat", blankFmt);
                } catch (Exception ignored) { }
                scoreboards.put(id,board);objectives.put(id,objective);syncNameTagTeams(board);Reflect.call(player,"setScoreboard",board);
            }
            String moneyText = formatHudCompact(economy.balance(id));
            long shardBal = db.shardBalance(id);
            String shardText = formatHudCompact(shardBal);
            long shardRate = cfgBoolean("shards.enabled", true) ? shardsPerMinuteForRank(rank) : 0L;
            String shardMm;
            String shardLegacy;
            if (shardRate > 0L) {
                long now = System.currentTimeMillis();
                Long since = shardOnlineSince.putIfAbsent(id, now);
                if (since == null) since = now;
                long next = vn.ltzcore.util.ShardCountdown.secondsUntilNext(since, now);
                String cd = vn.ltzcore.util.ShardCountdown.format(next);
                shardMm = " <#E879F9>✦ <#CBD5E1>Shards: <#E879F9>" + shardText + " <#64748B>(<#FDE047>+" + shardRate + " <#475569>• <#94A3B8>" + cd + "<#64748B>) ";
                shardLegacy = " §d✦ §7Shards: §d" + shardText + " §8(§e+" + shardRate + " §8• §7" + cd + "§8) ";
            } else {
                shardMm = " <#E879F9>✦ <#CBD5E1>Shards: <#E879F9>" + shardText + " ";
                shardLegacy = " §d✦ §7Shards: §d" + shardText + " ";
            }
            long[] kd = liveKillsDeaths(id);
            int ping = 0;
            try { ping = ((Number) Reflect.call(player, "getPing")).intValue(); } catch (Exception ignored) { }
            String pingHex = ping < 80 ? "#4ADE80" : (ping < 160 ? "#FACC15" : "#FB7185");
            String rawTeam = playerTeamNames.getOrDefault(id, "");
            if (rawTeam.isEmpty()) {
                try { String[] t = db.teamOfPlayer(id); rawTeam = t == null ? "" : t[1]; playerTeamNames.put(id, rawTeam); } catch (Exception ignored) { }
            }
            String teamMm = rawTeam.isBlank() ? "<#64748B>None" : "<#7DD3FC>" + escapeMini(rawTeam);
            String ip = cfgString("motd.ip", "havens.mcsmp.club");
            String[] gmt7 = currentGmt7DateAndTime();
            String dateStr = gmt7[0] + " • " + gmt7[1];

            List<String> mmLines = List.of(
                    "  <#64748B>" + gmt7[0] + " <#475569>• <#94A3B8>" + gmt7[1] + "  ",
                    " ",
                    " <#FBBF24>★ <#CBD5E1>Rank: " + styledRankNameMini(rank) + " ",
                    " <#38BDF8>⚑ <#CBD5E1>Team: " + teamMm + " ",
                    "  ",
                    " <#4ADE80>$ <#CBD5E1>Money: <#4ADE80>$" + moneyText + " ",
                    shardMm,
                    " <#FB7185>⚔ <#CBD5E1>K/D: <#F8FAFC>" + kd[0] + " <#64748B>/ <#FB7185>" + kd[1] + " ",
                    " <#60A5FA>◆ <#CBD5E1>Playtime: <#F8FAFC>" + formatPlaytime(totalPlaytimeSeconds(id)) + " ",
                    "   ",
                    " <#4ADE80>● <#CBD5E1>Online: <#F8FAFC>" + online + " <#475569>│ <" + pingHex + ">" + ping + "ms ",
                    "    ",
                    "  <gradient:#38BDF8:#F8FAFC:#FFE066>" + escapeMini(ip) + "</gradient>  "
            );

            List<String> prev = scoreEntries.get(id);
            if (mmLines.equals(prev)) return;

            boolean modernOk = true;
            try {
                int total = mmLines.size();
                for (int i = 0; i < total; i++) {
                    Object scoreObj = Reflect.call(objective, "getScore", "ltz_sb_" + i);
                    Reflect.call(scoreObj, "customName", miniComponent(mmLines.get(i)));
                    Reflect.call(scoreObj, "setScore", total - i);
                }
                if (prev != null && prev.size() > total) {
                    for (int i = total; i < prev.size(); i++) Reflect.call(board, "resetScores", "ltz_sb_" + i);
                }
                scoreEntries.put(id, mmLines);
            } catch (Exception modernEx) {
                modernOk = false;
            }

            if (!modernOk) {
                List<String> legacyLines = new ArrayList<>();
                legacyLines.add("  §8" + dateStr + "  ");
                legacyLines.add("§8 ");
                legacyLines.add(" §e★ §7Rank: " + db.rankPrefix(rank) + " ");
                legacyLines.add(" §b⚑ §7Team: " + scoreboardTeamName(player) + " ");
                legacyLines.add("§8  ");
                legacyLines.add(" §a$ §7Money: §a$" + moneyText + " ");
                legacyLines.add(shardLegacy);
                legacyLines.add(" §c⚔ §7K/D: §f" + kd[0] + " §8/ §c" + kd[1] + " ");
                legacyLines.add(" §9◆ §7Playtime: §f" + formatPlaytime(totalPlaytimeSeconds(id)) + " ");
                legacyLines.add("§8   ");
                legacyLines.add(" §a● §7Online: §f" + online + " §8│ §a" + ping + "ms ");
                legacyLines.add("§8    ");
                legacyLines.add("  §b" + ip + "  ");
                if (prev != null) {
                    for (int i = 0; i < prev.size(); i++) Reflect.call(board, "resetScores", "ltz_sb_" + i);
                    for (String old : prev) Reflect.call(board, "resetScores", old);
                }
                int score = legacyLines.size();
                for (String line : legacyLines) Reflect.call(Reflect.call(objective, "getScore", line), "setScore", score--);
                scoreEntries.put(id, legacyLines);
            }
        } catch(Exception e){getLogger().fine("Could not refresh scoreboard for a player: "+e.getMessage());}
    }
    private String formatDuration(long seconds){long m=seconds/60,s=seconds%60;return m+":"+String.format(Locale.ROOT,"%02d",s);}
    private String rankPrefix(String rank){try{return db.rankPrefix(rank)+" ";}catch(Exception e){return "§7[Member] ";}}

    private String cfgString(String path,String fallback){try{Object c=Reflect.call(this,"getConfig");Object v=Reflect.call(c,"getString",path,fallback);return v==null?fallback:String.valueOf(v);}catch(Exception e){return fallback;}}
    private boolean cfgBoolean(String path,boolean fallback){try{Object cfg=Reflect.call(this,"getConfig");return Boolean.TRUE.equals(Reflect.call(cfg,"getBoolean",path,fallback));}catch(Exception e){return fallback;}}
    private long cfgLong(String path,long fallback){try{Object cfg=Reflect.call(this,"getConfig");Object v=Reflect.call(cfg,"getLong",path,fallback);return ((Number)v).longValue();}catch(Exception e){return fallback;}}
    private int cfgInt(String path,int fallback){try{Object cfg=Reflect.call(this,"getConfig");Object v=Reflect.call(cfg,"getInt",path,fallback);return ((Number)v).intValue();}catch(Exception e){return fallback;}}
    private boolean lifeAdmin(Object sender){return admin(sender);}
    private boolean staff(Object sender){
        if(!isPlayer(sender))return true;
        try { if(!auth.isAuthenticated(uuid(sender)))return false; return db.staffLevel(db.rank(uuid(sender)))>=1; }
        catch(Exception e){return false;}
    }
    private boolean admin(Object sender){
        if(!isPlayer(sender))return true;
        try {
            if(!auth.isAuthenticated(uuid(sender)))return false;
            if(Boolean.TRUE.equals(Reflect.call(sender,"isOp")))return true;
            return db.staffLevel(db.rank(uuid(sender)))>=2;
        }
        catch(Exception e){return false;}
    }
    private boolean isSkinsRestorerEnabled() {
        try {
            Object pm = Reflect.callStatic("org.bukkit.Bukkit", "getPluginManager");
            Object srPlugin = pm == null ? null : Reflect.call(pm, "getPlugin", "SkinsRestorer");
            return srPlugin != null && Boolean.TRUE.equals(Reflect.call(srPlugin, "isEnabled"));
        } catch (Exception ignored) {
            return false;
        }
    }
    private void refreshStaffPermissions(Object player){
        if(!isPlayer(player))return;
        UUID id=uuid(player);
        removeStaffPermissions(player);
        try {
            Object attachment=Reflect.call(player,"addAttachment",this);
            boolean authed = auth!=null && auth.isAuthenticated(id);
            boolean isOwnerUser = authed && owner(player);
            // Strictly restrict Paragon AntiCheat alerts and commands to authenticated Owner only.
            Reflect.call(attachment,"setPermission","paragon.alerts",isOwnerUser);
            Reflect.call(attachment,"setPermission","paragon.staff",isOwnerUser);
            Reflect.call(attachment,"setPermission","paragon.admin",isOwnerUser);
            Reflect.call(attachment,"setPermission","paragon.sus",isOwnerUser);
            Reflect.call(attachment,"setPermission","paragon.modcheck",isOwnerUser);
            Reflect.call(attachment,"setPermission","paragon.ss",isOwnerUser);
            if(authed) {
                // Allow authenticated Members to use /skin and /skin reload (update) without admin/other-player skin perms.
                Reflect.call(attachment,"setPermission","skinsrestorer.player",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.set",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.clear",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.update",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.url",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.gui",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.undo",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.random",true);
                Reflect.call(attachment,"setPermission","skinsrestorer.command.search",true);
                if(staff(player)) {
                    Reflect.call(attachment,"setPermission","ltzcore.staff",true);
                    if(admin(player)) {
                        Reflect.call(attachment,"setPermission","ltzcore.admin",true);
                        Reflect.call(attachment,"setPermission","ltzcore.lifesteal.admin",true);
                    }
                }
            }
            Reflect.call(player,"recalculatePermissions");
            staffAttachments.put(id,attachment);
        } catch(Exception e){getLogger().fine("Could not attach player/staff permissions: "+e.getMessage());}
    }
    private void removeStaffPermissions(Object player){
        if(!isPlayer(player))return;
        UUID id=uuid(player);Object attachment=staffAttachments.remove(id);
        if(attachment!=null){try{Reflect.call(attachment,"remove");Reflect.call(player,"recalculatePermissions");}catch(Exception ignored){}}
    }
    private boolean owner(Object sender){
        if(!isPlayer(sender))return true;
        try { return auth.isAuthenticated(uuid(sender)) && db.staffLevel(db.rank(uuid(sender)))>=3; }
        catch(Exception e){return false;}
    }
    private String generateOwnerPassword(){
        final String alphabet="ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        java.security.SecureRandom random=new java.security.SecureRandom();
        StringBuilder out=new StringBuilder(24);
        for(int i=0;i<24;i++)out.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return out.toString();
    }
    private String ownerName(){try{Object c=Reflect.call(this,"getConfig");String n=String.valueOf(Reflect.call(c,"getString","security.owner-name","Ltzpaul_"));return n.isBlank()?"Ltzpaul_":n;}catch(Exception e){return "Ltzpaul_";}}
    private boolean isOwnerName(String playerName){return playerName!=null && playerName.equalsIgnoreCase(ownerName());}
    private int parseInt(String value,int fallback){try{return Integer.parseInt(value);}catch(Exception e){return fallback;}}
    private String colorize(String value){return value.replace('&','§');}
    public boolean isPlayerAuthenticated(UUID id) { return auth != null && auth.isAuthenticated(id); }

    private boolean isPlayer(Object sender){try{return Reflect.type("org.bukkit.entity.Player").isInstance(sender);}catch(Exception e){return false;}}
    private void requirePlayer(Object sender){if(!isPlayer(sender))throw new IllegalArgumentException("Chỉ người chơi mới dùng được lệnh này.");}
    private UUID uuid(Object player){return (UUID)Reflect.call(player,"getUniqueId");}
    private String name(Object player){return String.valueOf(Reflect.call(player,"getName"));}
    private void send(Object sender,String message){try{Reflect.call(sender,"sendMessage",message);}catch(Exception ignored){}}
    private void broadcast(String message){Reflect.callStatic("org.bukkit.Bukkit","broadcastMessage",message);}
    private long parseLong(String value,long fallback){try{return Long.parseLong(value);}catch(Exception e){return fallback;}}
    private long parseMoney(String value){return MoneyFormat.parse(value);}
    private double number(Object value){return value instanceof Number n?n.doubleValue():0.0;}
}
