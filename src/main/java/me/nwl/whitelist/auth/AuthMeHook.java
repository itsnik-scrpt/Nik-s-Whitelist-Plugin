package me.nwl.whitelist.auth;

import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Hook into AuthMe for cracked player authentication
 * Uses reflection to avoid hard dependency
 */
public class AuthMeHook {
    
    private final JavaPlugin plugin;
    private final Logger logger;
    private boolean authMeAvailable = false;
    private boolean detectionAttempted = false;
    private Object authMeApi = null;
    private Method forceLoginMethod = null;
    private Method isAuthenticatedMethod = null;
    private Method isRegisteredMethod = null;
    private Method forceRegisterMethod = null;
    
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    
    public AuthMeHook(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        // Don't detect at startup - do lazy detection when needed
    }
    
    /**
     * Lazy detection - only checks for AuthMe when actually needed
     */
    private void ensureDetected() {
        if (!detectionAttempted) {
            detectAuthMe();
            detectionAttempted = true;
        }
    }
    
    private void detectAuthMe() {
        if (!Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
            // Don't log warning here - will be logged if actually needed
            return;
        }
        
        try {
            // Get AuthMe API via reflection
            Class<?> authMeClass = Class.forName("fr.xephi.authme.api.v3.AuthMeApi");
            Method getInstanceMethod = authMeClass.getMethod("getInstance");
            authMeApi = getInstanceMethod.invoke(null);
            
            // Get methods we need
            forceLoginMethod = authMeClass.getMethod("forceLogin", Player.class);
            isAuthenticatedMethod = authMeClass.getMethod("isAuthenticated", Player.class);
            isRegisteredMethod = authMeClass.getMethod("isRegistered", String.class);
            forceRegisterMethod = authMeClass.getMethod("forceRegister", Player.class, String.class, boolean.class);
            
            authMeAvailable = true;
            logger.info("[AuthMeHook] Successfully hooked into AuthMe!");
            
        } catch (Exception e) {
            logger.warning("[AuthMeHook] Failed to hook into AuthMe: " + e.getMessage());
            authMeAvailable = false;
        }
    }
    
    /**
     * Check if AuthMe is available
     */
    public boolean isAvailable() {
        ensureDetected();
        return authMeAvailable;
    }
    
    /**
     * Force login a player (used for premium auto-login)
     */
    public boolean forceLogin(Player player) {
        ensureDetected();
        if (!authMeAvailable || forceLoginMethod == null) {
            return false;
        }
        
        try {
            forceLoginMethod.invoke(authMeApi, player);
            logger.info("[AuthMeHook] Force-logged in premium player: " + player.getName());
            return true;
        } catch (Exception e) {
            logger.warning("[AuthMeHook] Failed to force login " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Check if a player is authenticated
     */
    public boolean isAuthenticated(Player player) {
        ensureDetected();
        if (!authMeAvailable || isAuthenticatedMethod == null) {
            return true; // Assume authenticated if AuthMe not available
        }
        
        try {
            return (boolean) isAuthenticatedMethod.invoke(authMeApi, player);
        } catch (Exception e) {
            logger.warning("[AuthMeHook] Failed to check auth status for " + player.getName());
            return false;
        }
    }
    
    /**
     * Check if a player is registered
     */
    public boolean isRegistered(String username) {
        ensureDetected();
        if (!authMeAvailable || isRegisteredMethod == null) {
            return false;
        }
        
        try {
            return (boolean) isRegisteredMethod.invoke(authMeApi, username);
        } catch (Exception e) {
            logger.warning("[AuthMeHook] Failed to check registration for " + username);
            return false;
        }
    }
    
    /**
     * Force register a player with a password
     * @return true if registration succeeded
     */
    public boolean forceRegister(Player player, String password) {
        ensureDetected();
        if (!authMeAvailable || forceRegisterMethod == null) {
            return false;
        }
        
        try {
            // forceRegister(Player player, String password, boolean autoLogin)
            forceRegisterMethod.invoke(authMeApi, player, password, true);
            logger.info("[AuthMeHook] Force-registered premium player: " + player.getName());
            return true;
        } catch (Exception e) {
            logger.warning("[AuthMeHook] Failed to force register " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }
    
    /**
     * Generate a random secure password for auto-registration
     */
    public String generateRandomPassword() {
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append(CHARS.charAt(RANDOM.nextInt(CHARS.length())));
        }
        return sb.toString();
    }
    
    /**
     * Auto-register (if needed) and force login a premium player
     * @return true if player is now logged in
     */
    public boolean autoRegisterAndLogin(Player player) {
        ensureDetected();
        if (!authMeAvailable) {
            logger.warning("[AuthMeHook] Cannot auto-login " + player.getName() + " - AuthMe not available");
            return false;
        }
        
        String username = player.getName();
        
        // Check if already registered
        if (!isRegistered(username)) {
            // Use forceRegister with random password and autoLogin=true
            String randomPassword = generateRandomPassword();
            if (!forceRegister(player, randomPassword)) {
                logger.warning("[AuthMeHook] Failed to force register " + username);
                return false;
            }
            logger.info("[AuthMeHook] Force-registered and logged in " + username);
            return true; // forceRegister with autoLogin=true already logs them in
        }
        
        // Already registered, just force login
        return forceLogin(player);
    }
    
    /**
     * Reload hook (re-detect AuthMe)
     */
    public void reload() {
        authMeAvailable = false;
        detectionAttempted = false;
        authMeApi = null;
        forceLoginMethod = null;
        isAuthenticatedMethod = null;
        isRegisteredMethod = null;
        forceRegisterMethod = null;
    }
}
