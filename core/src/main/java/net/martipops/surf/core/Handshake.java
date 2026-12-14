package net.martipops.surf.core;

/**
 * Whether the two ends of a connection speak the same mc-surf protocol (SurfMod.PROTOCOL), and what the player is
 * told when they don't. Payloads change shape between protocols (21: a profile carries its drawn section), so a peer
 * on another one would misread them: it is turned away before play, on both loaders. NeoForge negotiates its
 * registrar's version; Fabric sends a hello while configuring (SurfFabric, SurfFabricClient).
 */
public final class Handshake {
    private Handshake() {}

    /**
     * Why a connection is refused (null if it isn't), from the server's protocol and the client's; null for an end
     * that never said, an mc-surf from before the hello or none at all. The player reads it, whichever end refuses.
     */
    public static String refusal(String server, String client) {
        if (server != null && server.equals(client)) return null;
        if (client == null) return "This server needs mc-surf (network protocol " + server + ")";
        if (server == null) return "This server's mc-surf is older than yours (network protocol " + client + "). Use the same mc-surf on both";
        return "mc-surf versions differ: network protocol " + server + " on the server, " + client + " here. Use the same mc-surf on both";
    }
}
