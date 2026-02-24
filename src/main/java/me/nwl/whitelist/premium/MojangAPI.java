package me.nwl.whitelist.premium;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

public class MojangAPI {
    
    private static final String MOJANG_API = "https://api.mojang.com/users/profiles/minecraft/";
    private static final int TIMEOUT_MS = 5000;
    private final Logger logger;
    
    public MojangAPI(Logger logger) { this.logger = logger; }
    
    public CompletableFuture<Optional<PremiumPlayer>> checkPremium(String username) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                URL url = new URL(MOJANG_API + username);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "NikWhitelist/4.0");
                
                int responseCode = connection.getResponseCode();
                
                if (responseCode == 200) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()));
                    StringBuilder response = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) response.append(line);
                    reader.close();
                    JsonObject json = JsonParser.parseString(response.toString()).getAsJsonObject();
                    String name = json.get("name").getAsString();
                    String rawUuid = json.get("id").getAsString();
                    UUID uuid = parseUUID(rawUuid);
                    logger.info("[MojangAPI] " + username + " is PREMIUM (UUID: " + uuid + ")");
                    return Optional.of(new PremiumPlayer(name, uuid));
                } else if (responseCode == 204 || responseCode == 404) {
                    logger.info("[MojangAPI] " + username + " is NOT premium (cracked)");
                    return Optional.empty();
                } else {
                    logger.warning("[MojangAPI] API returned code " + responseCode + " for " + username);
                    return Optional.empty();
                }
            } catch (Exception e) {
                logger.warning("[MojangAPI] Error checking premium status for " + username + ": " + e.getMessage());
                return Optional.empty();
            }
        });
    }
    
    private UUID parseUUID(String rawUuid) {
        String formatted = rawUuid.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})","$1-$2-$3-$4-$5");
        return UUID.fromString(formatted);
    }
    
    public static class PremiumPlayer {
        private final String name; private final UUID uuid;
        public PremiumPlayer(String name, UUID uuid) { this.name = name; this.uuid = uuid; }
        public String getName() { return name; }
        public UUID getUuid() { return uuid; }
    }
}
