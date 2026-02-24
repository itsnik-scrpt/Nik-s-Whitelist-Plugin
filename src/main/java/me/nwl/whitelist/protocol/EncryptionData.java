package me.nwl.whitelist.protocol;

import java.util.UUID;

/**
 * Holds encryption data for a pending authentication
 */
public record EncryptionData(String username, byte[] token, UUID uuid) {
}
