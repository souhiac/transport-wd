package souhi.proxytransport.security;

import io.netty.buffer.ByteBuf;
import souhi.proxytransport.protocol.HandshakePacket;
import souhi.proxytransport.protocol.HandshakeResponsePacket;

public final class EncryptionContext {
  public static final int CLIENT_TO_SERVER = 0;
  public static final int SERVER_TO_CLIENT = 1;

  private final TransportHandshake handshake;
  private HandshakePacket clientHandshake;
  private TransportCipher sendCipher;
  private TransportCipher receiveCipher;
  private long sendSequence;
  private long receiveSequence;

  public EncryptionContext(TransportHandshake handshake) {
    this.handshake = handshake;
  }

  public HandshakePacket createClientHandshake() {
    this.clientHandshake = this.handshake.createClientHandshake();
    return this.clientHandshake;
  }

  public void acceptServerResponse(HandshakeResponsePacket response) {
    if (this.clientHandshake == null) {
      throw new IllegalStateException("Transport handshake was not started");
    }

    SessionKeys keys = this.handshake.deriveSessionKeys(this.clientHandshake, response);
    this.sendCipher = new TransportCipher(keys.clientToServer(), CLIENT_TO_SERVER);
    this.receiveCipher = new TransportCipher(keys.serverToClient(), SERVER_TO_CLIENT);
    this.sendSequence = 0;
    this.receiveSequence = 0;
  }

  public byte[] encrypt(byte[] payload) {
    return this.encrypt(payload, 0, payload.length);
  }

  public byte[] encrypt(byte[] payload, int offset, int length) {
    this.requireEstablished();
    return this.sendCipher.encrypt(payload, offset, length, this.sendSequence++);
  }

  public byte[] decrypt(ByteBuf frame) {
    this.requireEstablished();
    byte[] payload = this.receiveCipher.decrypt(frame, this.receiveSequence);
    ++this.receiveSequence;
    return payload;
  }

  public boolean isEstablished() {
    return this.sendCipher != null;
  }

  private void requireEstablished() {
    if (!this.isEstablished()) {
      throw new IllegalStateException("Transport session is not established");
    }
  }
}
