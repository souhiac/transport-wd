package souhi.proxytransport.security;

public record SessionKeys(byte[] clientToServer, byte[] serverToClient) {}
