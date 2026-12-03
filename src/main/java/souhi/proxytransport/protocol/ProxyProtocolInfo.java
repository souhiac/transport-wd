package souhi.proxytransport.protocol;

public final class ProxyProtocolInfo {
    public static final int LOGIN_PACKET = 0x01;
    public static final int DISCONNECT_PACKET = 0x02;
    public static final int FORWARD_PACKET = 0x03;
    public static final int HANDSHAKE_PACKET = 0x04;
    public static final int PING_PACKET = 0x05;
    public static final int PONG_PACKET = 0x06;
    public static final int LATENCY_PACKET = 0x07;

    private ProxyProtocolInfo() {
        // Constants class
    }
}
