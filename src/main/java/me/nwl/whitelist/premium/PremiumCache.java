package me.nwl.whitelist.premium;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public class PremiumCache {
    
    private final File cacheFile;
    private FileConfiguration cacheConfig;
    private final Logger logger;
    private final ConcurrentHashMap<String, CachedPlayer> memoryCache = new ConcurrentHashMap<>();
    private static final long CACHE_DURATION_MS = 24 * 60 * 60 * 1000;
    
    public PremiumCache(File dataFolder, Logger logger) {
        this.logger = logger;
        this.cacheFile = new File(dataFolder, "premium-cache.yml");
        loadCache();
    }
    
    private void loadCache() {
        if (!cacheFile.exists()) {
            cacheFile.getParentFile().mkdirs();
            try { cacheFile.createNewFile(); } catch (IOException e) { logger.warning("Failed to create premium cache file: " + e.getMessage()); }
        }
        cacheConfig = YamlConfiguration.loadConfiguration(cacheFile);
        for (String key : cacheConfig.getKeys(false)) {
            try {
                String uuidStr = cacheConfig.getString(key + ".uuid");
                long timestamp = cacheConfig.getLong(key + ".timestamp");
                boolean isPremium = cacheConfig.getBoolean(key + ".premium");
                UUID uuid = uuidStr != null && !uuidStr.isEmpty() ? UUID.fromString(uuidStr) : null;
                memoryCache.put(key.toLowerCase(), new CachedPlayer(uuid, isPremium, timestamp));
            } catch (Exception e) { logger.warning("Failed to load cache entry for " + key); }
        }
        logger.info("[PremiumCache] Loaded " + memoryCache.size() + " cached players");
    }
    
    public CachedPlayer getCached(String username) {
        CachedPlayer cached = memoryCache.get(username.toLowerCase());
        if (cached == null) return null;
        if (System.currentTimeMillis() - cached.getTimestamp() > CACHE_DURATION_MS) { memoryCache.remove(username.toLowerCase()); return null; }
        return cached;
    }
    
    public void cache(String username, UUID uuid, boolean isPremium) {
        String key = username.toLowerCase();
        long timestamp = System.currentTimeMillis();
        memoryCache.put(key, new CachedPlayer(uuid, isPremium, timestamp));
        cacheConfig.set(key + ".uuid", uuid != null ? uuid.toString() : "");
        cacheConfig.set(key + ".premium", isPremium);
        cacheConfig.set(key + ".timestamp", timestamp);
        saveAsync();
    }
    
    public boolean isKnownPremium(String username) { CachedPlayer cached = getCached(username); return cached != null && cached.isPremium(); }
    public UUID getPremiumUUID(String username) { CachedPlayer cached = getCached(username); return cached != null ? cached.getUuid() : null; }
    
    private void saveAsync() { try { cacheConfig.save(cacheFile); } catch (IOException e) { logger.warning("Failed to save premium cache: " + e.getMessage()); } }
    public void reload() { memoryCache.clear(); loadCache(); }

    public static class CachedPlayer {
        private final UUID uuid; private final boolean isPremium; private final long timestamp;
        public CachedPlayer(UUID uuid, boolean isPremium, long timestamp) { this.uuid = uuid; this.isPremium = isPremium; this.timestamp = timestamp; }
        public UUID getUuid() { return uuid; }
        public boolean isPremium() { return isPremium; }
        public long getTimestamp() { return timestamp; }
    }
}
