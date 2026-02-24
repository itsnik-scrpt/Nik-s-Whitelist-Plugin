package me.nwl.whitelist;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import com.github.retrooper.packetevents.PacketEvents;

import me.nwl.whitelist.auth.AuthMeHook;
import me.nwl.whitelist.listener.ConnectionListener;
import me.nwl.whitelist.premium.PremiumManager;
import me.nwl.whitelist.protocol.PacketAuthListener;

/**
 * NikWhitelist v4.0 - Premium Auto-Login Edition
 *
 * A hybrid authentication system:
 * - Premium players: Auto-authenticated with their real Mojang UUIDs (verified via PacketEvents)
 * - Cracked players: Authenticated through AuthMe (must be whitelisted)
 * - Bedrock players: Supported via Floodgate (must be whitelisted)
 *
 * Setup: online-mode=false + AuthMe + PacketEvents + this plugin
 * Optional: Floodgate for Bedrock support
 */
public class NWLWhitelist extends JavaPlugin implements CommandExecutor, TabCompleter {

    private File whitelistFile;
    private FileConfiguration whitelistConfig;
    
    private PremiumManager premiumManager;
    private AuthMeHook authMeHook;
    private PacketAuthListener packetAuth;
    
    private boolean hasFloodgate = false;
    private boolean hasPacketEvents = false;
    private boolean floodgateChecked = false;

    @Override
    public void onEnable() {
        // Save default config
        saveDefaultConfig();
        
        // Setup whitelist file
        setupWhitelistFile();
        
        // Initialize managers
        premiumManager = new PremiumManager(this);
        authMeHook = new AuthMeHook(this);
        
        // Check for optional plugins
        checkFloodgate();
        checkPacketEvents();
        
        // Schedule late check for Floodgate
        getServer().getScheduler().runTaskLater(this, () -> {
            if (checkFloodgate()) {
                getLogger().info("--------------------------------------------");
                getLogger().info("Late Plugin Detection: Floodgate NOW ENABLED");
                getLogger().info("--------------------------------------------");
            }
        }, 40L); // 2 seconds after server starts
        
        // Log warning if PacketEvents not found
        if (!hasPacketEvents) {
            getLogger().warning("[PacketEvents] Not found! Premium players will NOT be verified!");
            getLogger().warning("[PacketEvents] This is a SECURITY RISK - anyone can impersonate premium accounts!");
        }
        
        // Log status
        logStartupInfo();
        
        // Register listeners and commands
        getServer().getPluginManager().registerEvents(new ConnectionListener(this), this);
        getCommand("nwl").setExecutor(this);
        getCommand("nwl").setTabCompleter(this);
        
        getLogger().info("===========================================");
        getLogger().info("  NikWhitelist v4.0 - Premium Auto-Login");
        getLogger().info("===========================================");
    }
    
    private void setupWhitelistFile() {
        whitelistFile = new File(getDataFolder(), "whitelist.yml");
        if (!whitelistFile.exists()) {
            whitelistFile.getParentFile().mkdirs();
            try {
                whitelistFile.createNewFile();
            } catch (IOException e) {
                getLogger().severe("Failed to create whitelist file: " + e.getMessage());
            }
        }
        whitelistConfig = YamlConfiguration.loadConfiguration(whitelistFile);
    }
    
    private void logStartupInfo() {
        getLogger().info("--------------------------------------------");
        getLogger().info("Premium Detection: ENABLED (Mojang API)");
        getLogger().info("Premium Verification: " + (hasPacketEvents ? "ENABLED (PacketEvents)" : "DISABLED - SECURITY RISK!"));
        getLogger().info("Premium Auto-Login: ENABLED (AuthMe - lazy detection)");
        getLogger().info("Bedrock Support: " + (hasFloodgate ? "ENABLED (Floodgate)" : "DISABLED"));
        getLogger().info("--------------------------------------------");
    }

    @Override
    public void onDisable() {
        // Unregister our packet listener (don't terminate - PacketEvents plugin handles that)
        if (hasPacketEvents && packetAuth != null) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(packetAuth);
            } catch (Exception ignored) {}
        }
        getLogger().info("NikWhitelist disabled.");
    }
    
    @Override
    public void onLoad() {
        // PacketEvents is loaded by its own plugin, we don't need to initialize it
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("nwl")) {
            return false;
        }
        
        if (!sender.hasPermission("nwlwhitelist.admin")) {
            sender.sendMessage(ChatColor.RED + "No permission.");
            return true;
        }

        if (args.length < 1) {
            sendHelp(sender);
            return true;
        }

        String action = args[0].toLowerCase();

        switch (action) {
            case "add":
                handleAdd(sender, args);
                break;
                
            case "remove":
                handleRemove(sender, args);
                break;
                
            case "list":
                handleList(sender);
                break;
                
            case "check":
                handleCheck(sender, args);
                break;
                
            case "reload":
                handleReload(sender);
                break;
                
            case "status":
                handleStatus(sender);
                break;
                
            default:
                sender.sendMessage(ChatColor.RED + "Unknown command. Use /nwl for help.");
        }

        return true;
    }
    
    private void sendHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "=== NikWhitelist v4.0 Commands ===");
        sender.sendMessage(ChatColor.YELLOW + "/nwl add <player>" + ChatColor.WHITE + " - Add player to whitelist");
        sender.sendMessage(ChatColor.YELLOW + "/nwl remove <player>" + ChatColor.WHITE + " - Remove from whitelist");
        sender.sendMessage(ChatColor.YELLOW + "/nwl list" + ChatColor.WHITE + " - List whitelisted players");
        sender.sendMessage(ChatColor.YELLOW + "/nwl check <player>" + ChatColor.WHITE + " - Check premium status");
        sender.sendMessage(ChatColor.YELLOW + "/nwl reload" + ChatColor.WHITE + " - Reload configuration");
        sender.sendMessage(ChatColor.YELLOW + "/nwl status" + ChatColor.WHITE + " - Show plugin status");
    }
    
    private void handleAdd(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Usage: /nwl add <player>");
            return;
        }
        
        String playerToAdd = args[1];
        List<String> list = whitelistConfig.getStringList("players");
        
        if (list.stream().anyMatch(p -> p.equalsIgnoreCase(playerToAdd))) {
            sender.sendMessage(ChatColor.YELLOW + playerToAdd + " is already whitelisted.");
            return;
        }
        
        list.add(playerToAdd.toLowerCase());
        whitelistConfig.set("players", list);
        
        // Mark player as force-cracked (added via nwl add, skip premium verification)
        List<String> forceCrackedList = whitelistConfig.getStringList("force-cracked");
        if (!forceCrackedList.stream().anyMatch(p -> p.equalsIgnoreCase(playerToAdd))) {
            forceCrackedList.add(playerToAdd.toLowerCase());
            whitelistConfig.set("force-cracked", forceCrackedList);
        }
        
        saveWhitelist();
        
        sender.sendMessage(ChatColor.GREEN + "Added " + playerToAdd + " to whitelist.");
        sender.sendMessage(ChatColor.YELLOW + "» " + playerToAdd + " will be treated as CRACKED (skip premium verification)");
        sender.sendMessage(ChatColor.GRAY + "  They will authenticate via AuthMe regardless of premium status.");
    }
    
    private void handleRemove(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Usage: /nwl remove <player>");
            return;
        }
        
        String playerToRemove = args[1].toLowerCase();
        List<String> list = whitelistConfig.getStringList("players");
        
        if (list.removeIf(p -> p.equalsIgnoreCase(playerToRemove))) {
            whitelistConfig.set("players", list);
            
            // Also remove from force-cracked list
            List<String> forceCrackedList = whitelistConfig.getStringList("force-cracked");
            forceCrackedList.removeIf(p -> p.equalsIgnoreCase(playerToRemove));
            whitelistConfig.set("force-cracked", forceCrackedList);
            
            saveWhitelist();
            sender.sendMessage(ChatColor.GREEN + "Removed " + args[1] + " from whitelist.");
        } else {
            sender.sendMessage(ChatColor.YELLOW + args[1] + " was not in the whitelist.");
        }
    }
    
    private void handleList(CommandSender sender) {
        List<String> list = whitelistConfig.getStringList("players");
        
        if (list.isEmpty()) {
            sender.sendMessage(ChatColor.YELLOW + "Whitelist is empty.");
        } else {
            sender.sendMessage(ChatColor.GREEN + "Whitelisted players (" + list.size() + "):");
            sender.sendMessage(ChatColor.WHITE + String.join(", ", list));
        }
    }
    
    private void handleCheck(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.RED + "Usage: /nwl check <player>");
            return;
        }
        
        String playerToCheck = args[1];
        sender.sendMessage(ChatColor.GRAY + "Checking " + playerToCheck + "...");
        
        premiumManager.getPremiumUUID(playerToCheck).thenAccept(optUuid -> {
            Bukkit.getScheduler().runTask(this, () -> {
                if (optUuid.isPresent()) {
                    UUID uuid = optUuid.get();
                    sender.sendMessage(ChatColor.GREEN + "✓ " + playerToCheck + " is PREMIUM");
                    sender.sendMessage(ChatColor.WHITE + "  UUID: " + uuid);
                    sender.sendMessage(ChatColor.WHITE + "  Will auto-login with premium UUID");
                } else {
                    sender.sendMessage(ChatColor.YELLOW + "✗ " + playerToCheck + " is CRACKED");
                    sender.sendMessage(ChatColor.WHITE + "  Must be whitelisted to join");
                    sender.sendMessage(ChatColor.WHITE + "  Will authenticate via AuthMe");
                }
            });
        });
    }
    
    private void handleReload(CommandSender sender) {
        whitelistConfig = YamlConfiguration.loadConfiguration(whitelistFile);
        premiumManager.reload();
        authMeHook.reload();
        reloadConfig();
        sender.sendMessage(ChatColor.GREEN + "NikWhitelist reloaded!");
    }
    
    private void handleStatus(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "=== NikWhitelist Status ===");
        sender.sendMessage(ChatColor.WHITE + "Version: " + ChatColor.AQUA + "4.0");
        sender.sendMessage(ChatColor.WHITE + "AuthMe: " + 
                (authMeHook.isAvailable() ? ChatColor.GREEN + "Connected" : ChatColor.RED + "Not Found"));
        sender.sendMessage(ChatColor.WHITE + "Floodgate: " + 
                (hasFloodgate ? ChatColor.GREEN + "Connected" : ChatColor.GRAY + "Not Installed"));
        sender.sendMessage(ChatColor.WHITE + "Whitelisted: " + ChatColor.AQUA + 
                whitelistConfig.getStringList("players").size() + " players");
        
        // Count online players by type
        int premium = 0, cracked = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (premiumManager.isAutoLoggedIn(p.getUniqueId())) {
                premium++;
            } else {
                cracked++;
            }
        }
        sender.sendMessage(ChatColor.WHITE + "Online: " + ChatColor.GREEN + premium + " premium" + 
                ChatColor.WHITE + ", " + ChatColor.YELLOW + cracked + " cracked");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("nwlwhitelist.admin")) {
            return new ArrayList<>();
        }
        
        if (args.length == 1) {
            return Arrays.asList("add", "remove", "list", "check", "reload", "status").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .collect(Collectors.toList());
        }
        
        if (args.length == 2) {
            String action = args[0].toLowerCase();
            if (action.equals("remove")) {
                return whitelistConfig.getStringList("players").stream()
                        .filter(s -> s.toLowerCase().startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList());
            }
            if (action.equals("add") || action.equals("check")) {
                return Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(s -> s.toLowerCase().startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList());
            }
        }
        
        return new ArrayList<>();
    }

    private void saveWhitelist() {
        try {
            whitelistConfig.save(whitelistFile);
        } catch (IOException e) {
            getLogger().severe("Failed to save whitelist: " + e.getMessage());
        }
    }
    
    // Public accessors
    
    public boolean isWhitelisted(String playerName) {
        List<String> list = whitelistConfig.getStringList("players");
        return list.stream().anyMatch(p -> p.equalsIgnoreCase(playerName));
    }
    
    /**
     * Check if a player is force-cracked (added via nwl add command).
     * Force-cracked players skip premium verification and go through AuthMe.
     */
    public boolean isForceCracked(String playerName) {
        List<String> list = whitelistConfig.getStringList("force-cracked");
        return list.stream().anyMatch(p -> p.equalsIgnoreCase(playerName));
    }
    
    public PremiumManager getPremiumManager() {
        return premiumManager;
    }
    
    public AuthMeHook getAuthMeHook() {
        return authMeHook;
    }
    
    public boolean hasFloodgate() {
        // Lazy detection - check again if not found initially
        if (!hasFloodgate && !floodgateChecked) {
            checkFloodgate();
        }
        return hasFloodgate;
    }
    
    public boolean hasPacketEvents() {
        return hasPacketEvents;
    }
    
    public PacketAuthListener getPacketAuth() {
        return packetAuth;
    }
    
    /**
     * Check for Floodgate plugin (lazy detection)
     * @return true if status changed from disabled to enabled
     */
    private boolean checkFloodgate() {
        if (hasFloodgate) return false; // Already enabled
        
        boolean nowEnabled = Bukkit.getPluginManager().isPluginEnabled("floodgate");
        if (nowEnabled && !hasFloodgate) {
            hasFloodgate = true;
            floodgateChecked = true;
            getLogger().info("[Floodgate] Detected! Bedrock player support ENABLED");
            return true;
        }
        floodgateChecked = true;
        return false;
    }
    
    /**
     * Check for PacketEvents and initialize authenticator
     * @return true if status changed from disabled to enabled
     */
    private boolean checkPacketEvents() {
        if (hasPacketEvents) return false; // Already enabled
        
        // Check if PacketEvents plugin is present
        if (getServer().getPluginManager().getPlugin("packetevents") == null) {
            getLogger().warning("[PacketEvents] Plugin not found!");
            return false;
        }
        
        try {
            // Check if PacketEvents API is available
            if (PacketEvents.getAPI() == null) {
                getLogger().warning("[PacketEvents] API not available!");
                return false;
            }
            
            // Create and register our packet listener (PacketEvents is already initialized by its plugin)
            packetAuth = new PacketAuthListener(this);
            PacketEvents.getAPI().getEventManager().registerListener(packetAuth);
            
            hasPacketEvents = true;
            getLogger().info("[PacketEvents] Registered listener! Premium authentication ENABLED");
            return true;
        } catch (Exception e) {
            getLogger().warning("[PacketEvents] Failed to register listener: " + e.getMessage());
            e.printStackTrace();
        }
        return false;
    }
}
