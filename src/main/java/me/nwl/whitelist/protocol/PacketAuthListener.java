package me.nwl.whitelist.protocol;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;

import org.geysermc.floodgate.api.FloodgateApi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.reflection.Reflection;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerDisconnect;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;

import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.netty.channel.Channel;
import me.nwl.whitelist.NWLWhitelist;
import net.kyori.adventure.text.Component;

/**
 * Handles Minecraft protocol-level authentication using PacketEvents.
 * This intercepts login packets to verify premium players actually own their accounts.
 */
public class PacketAuthListener extends PacketListenerAbstract {
    
    private static final String SESSION_SERVER = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
    
    private final NWLWhitelist plugin;
    private final KeyPair keyPair;
    private final SecureRandom random = new SecureRandom();
    
    // Cache for pending authentications: address -> EncryptionData
    private final Cache<String, EncryptionData> encryptionDataCache = Caffeine.newBuilder()
            .expireAfterWrite(2, TimeUnit.MINUTES)
            .build();
    
    // Track verified premium players
    private final Map<String, UUID> verifiedPremium = new ConcurrentHashMap<>();
    
    // Track cracked players
    private final Map<String, Boolean> crackedPlayers = new ConcurrentHashMap<>();
    
    // Reflection cache for encryption
    private static Method encryptMethod;
    private static Method cipherMethod;
    private static final Class<?> ENCRYPTION_CLASS;
    
    static {
        Class<?> encClass = null;
        try {
            encClass = Class.forName("net.minecraft.util.MinecraftEncryption");
        } catch (ClassNotFoundException ignored) {
            // Will use alternative methods
        }
        ENCRYPTION_CLASS = encClass;
    }
    
    public PacketAuthListener(NWLWhitelist plugin) {
        super(PacketListenerPriority.HIGHEST);
        this.plugin = plugin;
        this.keyPair = EncryptionUtil.generateKeyPair();
        plugin.getLogger().info("[PacketAuth] Initialized with PacketEvents");
    }
    
    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) return;
        
        if (event.getPacketType() == PacketType.Login.Client.LOGIN_START) {
            handleLoginStart(event);
        } else if (event.getPacketType() == PacketType.Login.Client.ENCRYPTION_RESPONSE) {
            handleEncryptionResponse(event);
        }
    }
    
    /**
     * Handle LOGIN_START packet
     */
    private void handleLoginStart(PacketReceiveEvent event) {
        try {
            WrapperLoginClientLoginStart packet = new WrapperLoginClientLoginStart(event);
            String username = packet.getUsername();
            String sessionKey = event.getUser().getAddress().toString();
            
            plugin.getLogger().info("[PacketAuth] Login Start: " + username);
            
            // Invalidate any previous encryption data
            encryptionDataCache.invalidate(sessionKey);
            
            // Check for Bedrock players (Geyser/Floodgate) - let them through without packet auth
            // Bedrock players can't respond to encryption requests
            if (isBedrockPlayer(username)) {
                plugin.getLogger().info("[PacketAuth] " + username + " is a BEDROCK player - skipping packet auth");
                crackedPlayers.put(username.toLowerCase(), true);
                return; // Let Geyser/Floodgate handle this
            }
            
            // Check if player is whitelisted (added via nwl add - skip premium verification)
            // Whitelisted players are treated as cracked regardless of premium status
            if (plugin.isWhitelisted(username)) {
                plugin.getLogger().info("[PacketAuth] " + username + " is WHITELISTED - skipping premium verification (treated as cracked)");
                crackedPlayers.put(username.toLowerCase(), true);
                return; // Let the packet through for normal processing
            }
            
            // Check premium status synchronously (we're already in packet handler)
            boolean isPremium = checkPremiumSync(username);
            
            if (!isPremium) {
                plugin.getLogger().info("[PacketAuth] " + username + " is cracked - allowing normal login");
                crackedPlayers.put(username.toLowerCase(), true);
                return; // Let the packet through for normal processing
            }
            
            // Premium player - need to verify
            plugin.getLogger().info("[PacketAuth] " + username + " is premium - requesting encryption");
            
            // Cancel the original packet - we'll handle login ourselves
            event.setCancelled(true);
            
            // Get premium UUID for later
            UUID premiumUuid = getPremiumUuidSync(username);
            if (premiumUuid == null) {
                plugin.getLogger().warning("[PacketAuth] Could not get premium UUID for " + username);
                kickPlayer(event.getUser(), "Authentication error - please try again");
                return;
            }
            
            // Generate verify token
            byte[] token = EncryptionUtil.generateVerifyToken(random);
            
            // Store encryption data
            encryptionDataCache.put(sessionKey, new EncryptionData(username, token, premiumUuid));
            
            // Send encryption request
            WrapperLoginServerEncryptionRequest encryptionRequest = 
                new WrapperLoginServerEncryptionRequest("", keyPair.getPublic(), token);
            
            PacketEvents.getAPI().getProtocolManager().sendPacket(event.getChannel(), encryptionRequest);
            plugin.getLogger().info("[PacketAuth] Sent encryption request to " + username);
            
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error in handleLoginStart: " + e.getMessage());
            e.printStackTrace();
            // Don't cancel the event on error - let it through
        }
    }
    
    /**
     * Handle ENCRYPTION_RESPONSE packet
     */
    private void handleEncryptionResponse(PacketReceiveEvent event) {
        User user = event.getUser();
        String sessionKey = user.getAddress().toString();
        
        EncryptionData data = encryptionDataCache.getIfPresent(sessionKey);
        if (data == null) {
            plugin.getLogger().warning("[PacketAuth] Received encryption response but no pending auth");
            kickPlayer(user, "Invalid authentication state");
            return;
        }
        
        // Cancel the packet - we handle it ourselves
        event.setCancelled(true);
        
        WrapperLoginClientEncryptionResponse packet = new WrapperLoginClientEncryptionResponse(event);
        String username = data.username();
        
        plugin.getLogger().info("[PacketAuth] Encryption response from " + username);
        
        try {
            // Get encrypted data
            Optional<byte[]> encryptedTokenOpt = packet.getEncryptedVerifyToken();
            if (encryptedTokenOpt.isEmpty()) {
                plugin.getLogger().warning("[PacketAuth] No encrypted token in response");
                kickPlayer(user, "Invalid encryption response");
                return;
            }
            
            byte[] encryptedSharedSecret = packet.getEncryptedSharedSecret();
            byte[] encryptedToken = encryptedTokenOpt.get();
            
            // Verify nonce
            if (!EncryptionUtil.verifyNonce(data.token(), keyPair.getPrivate(), encryptedToken)) {
                plugin.getLogger().warning("[PacketAuth] Invalid nonce from " + username);
                kickPlayer(user, "Authentication failed - invalid token");
                return;
            }
            
            // Decrypt shared secret
            SecretKey loginKey = EncryptionUtil.decryptSharedKey(keyPair.getPrivate(), encryptedSharedSecret);
            
            // Calculate server hash
            String serverId = EncryptionUtil.getServerIdHashString("", loginKey, keyPair.getPublic());
            
            // Verify with Mojang
            if (!verifyWithMojang(username, serverId, user.getAddress().getAddress())) {
                plugin.getLogger().warning("[PacketAuth] ✗ FAILED: " + username + " - Mojang verification failed");
                kickPlayer(user, "§cAuthentication failed!\n§eYou are using a premium username but failed to authenticate.\n§ePlease use your own account or a different username.");
                return;
            }
            
            plugin.getLogger().info("[PacketAuth] ✓ VERIFIED: " + username + " (UUID: " + data.uuid() + ")");
            
            // Store as verified
            verifiedPremium.put(username.toLowerCase(), data.uuid());
            
            // Enable encryption on the connection
            if (!enableEncryption(loginKey, event.getChannel())) {
                plugin.getLogger().warning("[PacketAuth] Failed to enable encryption for " + username);
                kickPlayer(user, "Encryption setup failed");
                return;
            }
            
            // Send fake login start packet to continue normal login
            sendFakeLoginStart(username, data.uuid(), event.getChannel());
            
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error handling encryption response: " + e.getMessage());
            e.printStackTrace();
            kickPlayer(user, "Authentication error");
        } finally {
            encryptionDataCache.invalidate(sessionKey);
        }
    }
    
    /**
     * Check if username is premium (synchronous)
     */
    private boolean checkPremiumSync(String username) {
        try {
            return plugin.getPremiumManager().isPremium(username).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error checking premium: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Get premium UUID (synchronous)
     */
    private UUID getPremiumUuidSync(String username) {
        try {
            return plugin.getPremiumManager().getPremiumUUID(username).get(5, TimeUnit.SECONDS).orElse(null);
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error getting premium UUID: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * Verify session with Mojang
     */
    private boolean verifyWithMojang(String username, String serverHash, InetAddress address) throws IOException {
        String url;
        if (address instanceof Inet6Address) {
            url = String.format("%s?username=%s&serverId=%s", SESSION_SERVER, 
                URLEncoder.encode(username, StandardCharsets.UTF_8), 
                URLEncoder.encode(serverHash, StandardCharsets.UTF_8));
        } else {
            url = String.format("%s?username=%s&serverId=%s&ip=%s", SESSION_SERVER,
                URLEncoder.encode(username, StandardCharsets.UTF_8),
                URLEncoder.encode(serverHash, StandardCharsets.UTF_8),
                URLEncoder.encode(address.getHostAddress(), StandardCharsets.UTF_8));
        }
        
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        conn.connect();
        
        int responseCode = conn.getResponseCode();
        conn.disconnect();
        
        // 200 = success, 204 = no session found
        return responseCode == 200;
    }
    
    /**
     * Enable encryption on the connection using reflection
     */
    private boolean enableEncryption(SecretKey loginKey, Object channel) {
        try {
            // Initialize reflection if needed
            if (encryptMethod == null) {
                initEncryptionReflection();
            }
            
            if (encryptMethod == null) {
                plugin.getLogger().warning("[PacketAuth] Could not find encryption method");
                return false;
            }
            
            // Find the network manager
            Object networkManager = findNetworkManager(channel);
            if (networkManager == null) {
                plugin.getLogger().warning("[PacketAuth] Could not find network manager");
                return false;
            }
            
            // Enable encryption
            if (cipherMethod == null) {
                // Old method: setEncryptionKey(SecretKey)
                encryptMethod.invoke(networkManager, loginKey);
            } else {
                // New method: setEncryptionKey(Cipher, Cipher)
                Object decryptCipher = cipherMethod.invoke(null, Cipher.DECRYPT_MODE, loginKey);
                Object encryptCipher = cipherMethod.invoke(null, Cipher.ENCRYPT_MODE, loginKey);
                encryptMethod.invoke(networkManager, decryptCipher, encryptCipher);
            }
            
            plugin.getLogger().info("[PacketAuth] Encryption enabled");
            return true;
            
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Failed to enable encryption: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }
    
    private void initEncryptionReflection() {
        try {
            Class<?> networkManagerClass = SpigotReflectionUtil.getNetworkManagers().get(0).getClass();
            
            // Try old method first (pre MC 1.16.4)
            encryptMethod = Reflection.getMethod(networkManagerClass, "setupEncryption", SecretKey.class);
            
            if (encryptMethod == null) {
                encryptMethod = Reflection.getMethod(networkManagerClass, "setEncryptionKey", SecretKey.class);
            }
            
            if (encryptMethod == null && ENCRYPTION_CLASS != null) {
                // Try new method (1.16.4+)
                encryptMethod = Reflection.getMethod(networkManagerClass, "setEncryptionKey", Cipher.class, Cipher.class);
                cipherMethod = Reflection.getMethod(ENCRYPTION_CLASS, "a", int.class, Key.class);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Failed to init encryption reflection: " + e.getMessage());
        }
    }
    
    private Object findNetworkManager(Object channel) {
        try {
            var managers = SpigotReflectionUtil.getNetworkManagers();
            Channel targetChannel = (Channel) channel;
            
            for (Object manager : managers) {
                // Get the channel from the network manager
                Channel managerChannel = getChannelFromNetworkManager(manager);
                if (managerChannel != null && managerChannel.remoteAddress().equals(targetChannel.remoteAddress())) {
                    return manager;
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error finding network manager: " + e.getMessage());
        }
        return null;
    }
    
    private Channel getChannelFromNetworkManager(Object networkManager) {
        try {
            var field = networkManager.getClass().getDeclaredField("channel");
            field.setAccessible(true);
            return (Channel) field.get(networkManager);
        } catch (Exception e) {
            // Try alternative field names
            try {
                for (var field : networkManager.getClass().getDeclaredFields()) {
                    if (Channel.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        return (Channel) field.get(networkManager);
                    }
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * Send a fake login start packet to continue normal login flow
     */
    private void sendFakeLoginStart(String username, UUID uuid, Object channel) {
        try {
            var serverVersion = PacketEvents.getAPI().getServerManager().getVersion();
            WrapperLoginClientLoginStart startPacket = new WrapperLoginClientLoginStart(
                serverVersion.toClientVersion(), username, null, uuid);
            
            PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, startPacket);
            plugin.getLogger().info("[PacketAuth] Sent fake login start for " + username);
            
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Failed to send fake login start: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * Kick player with message
     */
    private void kickPlayer(User user, String message) {
        try {
            WrapperLoginServerDisconnect kickPacket = new WrapperLoginServerDisconnect(Component.text(message));
            PacketEvents.getAPI().getProtocolManager().sendPacket(user.getChannel(), kickPacket);
            user.closeConnection();
        } catch (Exception e) {
            plugin.getLogger().warning("[PacketAuth] Error kicking player: " + e.getMessage());
        }
    }
    
    // Public API methods
    
    public boolean isVerifiedPremium(String username) {
        return verifiedPremium.containsKey(username.toLowerCase());
    }
    
    public UUID getVerifiedUUID(String username) {
        return verifiedPremium.get(username.toLowerCase());
    }
    
    public boolean isCracked(String username) {
        return crackedPlayers.getOrDefault(username.toLowerCase(), false);
    }
    
    public void onPlayerQuit(String username) {
        String key = username.toLowerCase();
        verifiedPremium.remove(key);
        crackedPlayers.remove(key);
    }
    
    public void waitForVerification(String username, long timeoutMs) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (isVerifiedPremium(username) || isCracked(username)) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                break;
            }
        }
    }
    
    /**
     * Check if a player is a Bedrock player using Floodgate.
     * Detects by checking if username starts with the Floodgate prefix.
     */
    private boolean isBedrockPlayer(String username) {
        if (!plugin.hasFloodgate()) {
            return false;
        }
        
        try {
            FloodgateApi api = FloodgateApi.getInstance();
            if (api != null) {
                String prefix = api.getPlayerPrefix();
                // If prefix is set and username starts with it, it's a Bedrock player
                if (prefix != null && !prefix.isEmpty() && username.startsWith(prefix)) {
                    return true;
                }
            }
        } catch (Exception e) {
            plugin.getLogger().fine("[PacketAuth] Could not check Floodgate API: " + e.getMessage());
        }
        
        return false;
    }
}
 