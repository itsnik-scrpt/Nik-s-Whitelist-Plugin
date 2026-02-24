package me.nwl.whitelist.premium;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class PremiumManager {
    
    private final JavaPlugin plugin;
    private final MojangAPI mojangAPI;
    private final PremiumCache cache;
    
    private final Set<String> pendingVerification = ConcurrentHashMap.newKeySet();
    private final Set<UUID> autoLoggedIn = ConcurrentHashMap.newKeySet();
    private final Map<String, UUID> premiumPlayers = new ConcurrentHashMap<>();
    
    public PremiumManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.mojangAPI = new MojangAPI(plugin.getLogger());
        this.cache = new PremiumCache(plugin.getDataFolder(), plugin.getLogger());
    }
    
    public CompletableFuture<Boolean> isPremium(String username) {
        PremiumCache.CachedPlayer cached = cache.getCached(username);
        if (cached != null) {
            plugin.getLogger().info("[PremiumManager] Cache hit for " + username + ": " + (cached.isPremium() ? "PREMIUM" : "CRACKED"));
            return CompletableFuture.completedFuture(cached.isPremium());
        }
        return mojangAPI.checkPremium(username).thenApply(optionalPlayer -> {
            if (optionalPlayer.isPresent()) {
                MojangAPI.PremiumPlayer premiumPlayer = optionalPlayer.get();
                cache.cache(username, premiumPlayer.getUuid(), true);
                premiumPlayers.put(username.toLowerCase(), premiumPlayer.getUuid());
                return true;
            } else {
                cache.cache(username, null, false);
                return false;
            }
        });
    }
    
    public CompletableFuture<Optional<UUID>> getPremiumUUID(String username) {
        UUID cachedUuid = cache.getPremiumUUID(username);
        if (cachedUuid != null) {
            return CompletableFuture.completedFuture(Optional.of(cachedUuid));
        }
        return mojangAPI.checkPremium(username).thenApply(optionalPlayer -> {
            if (optionalPlayer.isPresent()) {
                MojangAPI.PremiumPlayer premiumPlayer = optionalPlayer.get();
                cache.cache(username, premiumPlayer.getUuid(), true);
                premiumPlayers.put(username.toLowerCase(), premiumPlayer.getUuid());
                return Optional.of(premiumPlayer.getUuid());
            } else {
                cache.cache(username, null, false);
                return Optional.empty();
            }
        });
    }
    
    public boolean isCachedPremium(String username) { return cache.isKnownPremium(username); }
    public UUID getCachedPremiumUUID(String username) { return cache.getPremiumUUID(username); }
    public void setPendingVerification(String username) { pendingVerification.add(username.toLowerCase()); }
    public void removePendingVerification(String username) { pendingVerification.remove(username.toLowerCase()); }
    public boolean isPendingVerification(String username) { return pendingVerification.contains(username.toLowerCase()); }
    public void setAutoLoggedIn(UUID uuid) { autoLoggedIn.add(uuid); }
    public boolean isAutoLoggedIn(UUID uuid) { return autoLoggedIn.contains(uuid); }
    public void removeAutoLoggedIn(UUID uuid) { autoLoggedIn.remove(uuid); }
    public void setPremiumPlayer(String username, UUID uuid) { premiumPlayers.put(username.toLowerCase(), uuid); }
    public UUID getStoredPremiumUUID(String username) { return premiumPlayers.get(username.toLowerCase()); }
    public void onPlayerQuit(Player player) { removeAutoLoggedIn(player.getUniqueId()); removePendingVerification(player.getName()); }
    public void reload() { cache.reload(); }
    public PremiumCache getCache() { return cache; }
}
