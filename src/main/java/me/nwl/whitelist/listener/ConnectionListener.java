package me.nwl.whitelist.listener;

import com.destroystokyo.paper.profile.PlayerProfile;
import me.nwl.whitelist.NWLWhitelist;
import me.nwl.whitelist.premium.PremiumManager;
import me.nwl.whitelist.protocol.PacketAuthListener;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles player connection events for premium detection and auto-login
 */
public class ConnectionListener implements Listener {
    
    private final NWLWhitelist plugin;
    private final PremiumManager premiumManager;
    
    // Store premium check results between AsyncPreLogin and Login events
    private final ConcurrentHashMap<String, PremiumCheckResult> premiumResults = new ConcurrentHashMap<>();
    
    public ConnectionListener(NWLWhitelist plugin) {
        this.plugin = plugin;
        this.premiumManager = plugin.getPremiumManager();
    }
    
    @EventHandler(priority = EventPriority.HIGH)
    public void onAsyncPreLogin(AsyncPlayerPreLoginEvent event) {
        String username = event.getName();
        UUID offlineUuid = event.getUniqueId();
        
        plugin.getLogger().info("[Connection] AsyncPreLogin: " + username + " (UUID: " + offlineUuid + ")");
        
        if (plugin.hasFloodgate() && username.startsWith(".")) {
            plugin.getLogger().info("[Connection] " + username + " appears to be a Bedrock player");
            premiumResults.put(username.toLowerCase(), new PremiumCheckResult(false, null, true, false));
            return;
        }
        
        PacketAuthListener packetAuth = plugin.getPacketAuth();
        
        if (plugin.hasPacketEvents() && packetAuth != null) {
            packetAuth.waitForVerification(username, 5000);
            
            if (packetAuth.isVerifiedPremium(username)) {
                UUID verifiedUuid = packetAuth.getVerifiedUUID(username);
                plugin.getLogger().info("[Connection] " + username + " VERIFIED PREMIUM via PacketEvents (UUID: " + verifiedUuid + ")");
                
                PlayerProfile profile = event.getPlayerProfile();
                profile.setId(verifiedUuid);
                event.setPlayerProfile(profile);
                
                premiumResults.put(username.toLowerCase(), new PremiumCheckResult(true, verifiedUuid, false, true));
                return;
            }
            
            if (packetAuth.isCracked(username)) {
                plugin.getLogger().info("[Connection] " + username + " confirmed CRACKED via PacketEvents");
                premiumResults.put(username.toLowerCase(), new PremiumCheckResult(false, null, false, false));
                return;
            }
        }
        
        try {
            Optional<UUID> premiumUuid = premiumManager.getPremiumUUID(username).join();
            
            if (premiumUuid.isPresent()) {
                if (!plugin.hasPacketEvents()) {
                    plugin.getLogger().warning("[Connection] " + username + " has premium username but CANNOT BE VERIFIED!");
                    plugin.getLogger().warning("[Connection] PacketEvents not available - treating as CRACKED for security");
                    
                    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                            ChatColor.RED + "This username belongs to a premium account.\n" +
                            ChatColor.YELLOW + "Server cannot verify your identity.\n" +
                            ChatColor.GRAY + "If this is your account, contact an admin.");
                    return;
                }
                
                plugin.getLogger().warning("[Connection] " + username + " - premium but not verified by PacketEvents?");
                premiumResults.put(username.toLowerCase(), new PremiumCheckResult(false, null, false, false));
            } else {
                plugin.getLogger().info("[Connection] " + username + " is CRACKED (UUID: " + offlineUuid + ")");
                premiumResults.put(username.toLowerCase(), new PremiumCheckResult(false, null, false, false));
            }
            
        } catch (Exception e) {
            plugin.getLogger().warning("[Connection] Error checking premium for " + username + ": " + e.getMessage());
            premiumResults.put(username.toLowerCase(), new PremiumCheckResult(false, null, false, false));
        }
    }
    
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent event) {
        Player player = event.getPlayer();
        String username = player.getName();
        UUID uuid = player.getUniqueId();
        
        PremiumCheckResult result = premiumResults.get(username.toLowerCase());
        boolean isPremium = result != null && result.isPremium();
        boolean isBedrock = result != null && result.isBedrock();
        boolean isVerified = result != null && result.isVerified();
        UUID premiumUuid = result != null ? result.getPremiumUuid() : null;
        
        plugin.getLogger().info("[Connection] Login: " + username + 
                " (UUID: " + uuid + ", Premium: " + isPremium + ", Verified: " + isVerified + ", Bedrock: " + isBedrock + ")");
        
        boolean isWhitelisted = plugin.isWhitelisted(username);
        
        if (isBedrock) {
            if (!isWhitelisted) {
                plugin.getLogger().info("[Connection] Bedrock player " + username + " NOT whitelisted - DENIED");
                event.disallow(PlayerLoginEvent.Result.KICK_WHITELIST,
                        ChatColor.RED + "You are not whitelisted on this server!");
                cleanupResults(username);
                return;
            }
            plugin.getLogger().info("[Connection] Bedrock player " + username + " whitelisted - ALLOWED (manual AuthMe login required)");
            cleanupResults(username);
            return;
        }
        
        if (isPremium && isVerified) {
            plugin.getLogger().info("[Connection] Verified premium player " + username + " - ALLOWED (auto-login pending)");
            if (premiumUuid != null) {
                premiumManager.setPremiumPlayer(username, premiumUuid);
            }
            return;
        }
        
        if (!isWhitelisted) {
            plugin.getLogger().info("[Connection] Cracked player " + username + " NOT whitelisted - DENIED");
            event.disallow(PlayerLoginEvent.Result.KICK_WHITELIST,
                    ChatColor.RED + "You are not whitelisted on this server!\n" +
                    ChatColor.YELLOW + "Contact an admin to get whitelisted.");
            cleanupResults(username);
            return;
        }
        
        plugin.getLogger().info("[Connection] Cracked player " + username + " whitelisted - ALLOWED (AuthMe required)");
        cleanupResults(username);
    }
    
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String username = player.getName();
        
        PremiumCheckResult result = premiumResults.remove(username.toLowerCase());
        
        if (result != null && result.isPremium() && result.isVerified()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    boolean loggedIn = plugin.getAuthMeHook().autoRegisterAndLogin(player);
                    if (loggedIn) {
                        premiumManager.setAutoLoggedIn(player.getUniqueId());
                        player.sendMessage(ChatColor.GREEN + "» " + ChatColor.WHITE + 
                                "You have been automatically logged in as a verified premium player!");
                        plugin.getLogger().info("[Connection] Auto-logged in verified premium player: " + username);
                    } else {
                        plugin.getLogger().warning("[Connection] Failed to auto-login " + username + 
                                " - AuthMe may not be available");
                    }
                }
            }, 20L);
        }
    }
    
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        String username = player.getName();
        
        premiumManager.onPlayerQuit(player);
        cleanupResults(username);
        
        if (plugin.hasPacketEvents() && plugin.getPacketAuth() != null) {
            plugin.getPacketAuth().onPlayerQuit(username);
        }
    }
    
    private void cleanupResults(String username) {
        premiumResults.remove(username.toLowerCase());
    }
    
    private static class PremiumCheckResult {
        private final boolean premium;
        private final UUID premiumUuid;
        private final boolean bedrock;
        private final boolean verified;
        
        public PremiumCheckResult(boolean premium, UUID premiumUuid, boolean bedrock, boolean verified) {
            this.premium = premium;
            this.premiumUuid = premiumUuid;
            this.bedrock = bedrock;
            this.verified = verified;
        }
        
        public boolean isPremium() { return premium; }
        public UUID getPremiumUuid() { return premiumUuid; }
        public boolean isBedrock() { return bedrock; }
        public boolean isVerified() { return verified; }
    }
}
