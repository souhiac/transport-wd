package souhi.proxytransport.protocol;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import souhi.proxytransport.codec.ProxyFrameCodec;
import souhi.proxytransport.codec.ProxyPacketCodec;
import souhi.proxytransport.security.EncryptionContext;
import souhi.proxytransport.security.SessionKeyDeriver;
import souhi.proxytransport.security.TransportCipher;
import souhi.proxytransport.security.TransportHandshake;

class ProxyProtocolTest {

  @Test
  void preservesTransport103FrameBytes() {
    // Regression vector produced by the 1.0.3 encoder with a fixed test key.
    byte[] expected = HexFormat.of().parseHex("7e00010203040506070808721c7326a572196adbf08142fbe2c987e23464");
    var cipher = new TransportCipher(new byte[32], EncryptionContext.CLIENT_TO_SERVER);
    assertArrayEquals(expected, cipher.encrypt(new byte[] {3, -1, 1, 9}, 0x0102030405060708L));
  }

  @Test
  void encryptsOnlyTheReadableRangeAndRetainsNoForwardBuffers() {
    var handshake = new TransportHandshake("codec-test");
    var context = new EncryptionContext(handshake);
    HandshakePacket request = context.createClientHandshake();
    HandshakeResponsePacket response = handshake.createServerResponse(request);
    context.acceptServerResponse(response);
    var keys = handshake.deriveSessionKeys(request, response);
    var receiver = new TransportCipher(keys.clientToServer(), EncryptionContext.CLIENT_TO_SERVER);
    EmbeddedChannel channel = new EmbeddedChannel(new ProxyPacketCodec(context, 4097));
    try {
      long sequence = 0;
      for (int length : new int[] {4096, 2, 128, 4096}) {
        ByteBuf data = Unpooled.directBuffer(length + 4).writeInt(123).writeZero(length).skipBytes(4);
        data.setByte(data.writerIndex() - 1, 42);
        assertTrue(channel.writeOutbound(new ForwardPacket(data)));
        assertEquals(0, data.refCnt());
        ByteBuf frame = channel.readOutbound();
        try {
          byte[] expected = new byte[length + 1];
          expected[0] = ProxyProtocolInfo.FORWARD_PACKET;
          expected[length] = 42;
          assertArrayEquals(expected, receiver.decrypt(frame, sequence++));
        } finally {
          frame.release();
        }
      }
      ByteBuf oversized = Unpooled.buffer(4097).writeZero(4097);
      assertThrows(EncoderException.class, () -> channel.writeOutbound(new ForwardPacket(oversized)));
      assertEquals(0, oversized.refCnt());
      assertNull(channel.readOutbound());
    } finally {
      channel.finishAndReleaseAll();
    }
  }

  @Test
  void readsPacketIdOnceAndPreservesForwardSliceOwnership() {
    var context = new EncryptionContext(new TransportHandshake("codec-test"));
    EmbeddedChannel channel = new EmbeddedChannel(new ProxyPacketCodec(context));
    try {
      ByteBuf data = Unpooled.buffer().writeInt(7).writeByte(ProxyProtocolInfo.FORWARD_PACKET)
          .writeShort(42).skipBytes(4);
      assertTrue(channel.writeInbound(data));
      ForwardPacket packet = channel.readInbound();
      try {
        assertEquals(2, packet.getPayload().readableBytes());
        assertEquals(42, packet.getPayload().readShort());
      } finally {
        packet.release();
      }
      assertEquals(0, data.refCnt());
      assertThrows(DecoderException.class, () -> channel.writeInbound(Unpooled.buffer().writeByte(127)));
      ByteBuf trailing = Unpooled.buffer();
      new LatencyPacket(42).encode(trailing);
      trailing.writeByte(0);
      assertThrows(DecoderException.class, () -> channel.writeInbound(trailing));
      assertEquals(0, trailing.refCnt());
    } finally {
      channel.finishAndReleaseAll();
    }
  }

  @Test
  void packetPoolCreatesFreshInstancesForKnownIds() {
    PacketPool pool = PacketPool.getInstance();

    ProxyPacket first = pool.getPacketById(ProxyProtocolInfo.LOGIN_PACKET);
    ProxyPacket second = pool.getPacketById(ProxyProtocolInfo.LOGIN_PACKET);

    assertNotNull(first);
    assertNotNull(second);
    assertNotSame(first, second);
    assertInstanceOf(LoginPacket.class, first);
    assertNull(pool.getPacketById(0x7f));

    ByteBuf encoded = Unpooled.buffer();
    encoded.writeByte(0x55);
    new LoginPacket().encode(encoded);
    assertInstanceOf(LoginPacket.class, pool.getPacket(encoded, 1));
    encoded.release();
  }

  @Test
  void handshakePacketWireFormatUsesVersionNonceAndProof() {
    ByteBuf buf = Unpooled.buffer();
    try {
      HandshakePacket out = new TransportHandshake("super-secret-123").createClientHandshake();
      out.encode(buf);

      assertEquals(1 + 1 + 1 + 16 + 32, buf.readableBytes());
      assertEquals(ProxyProtocolInfo.HANDSHAKE_PACKET, buf.getByte(0));
      assertEquals(ProxyProtocolInfo.PROTOCOL_VERSION, buf.getUnsignedByte(1));
      assertEquals(ProxyProtocolInfo.CAPABILITY_ENCRYPTION, buf.getUnsignedByte(2));

      HandshakePacket decoded = new HandshakePacket();
      decoded.decode(buf);
      assertEquals(ProxyProtocolInfo.PROTOCOL_VERSION, decoded.getVersion());
      assertEquals(ProxyProtocolInfo.CAPABILITY_ENCRYPTION, decoded.getCapabilities());
      assertArrayEquals(out.getClientNonce(), decoded.getClientNonce());
      assertArrayEquals(out.getProof(), decoded.getProof());
      assertEquals(0, buf.readableBytes());
    } finally {
      buf.release();
    }
  }

  @Test
  void chacha20Poly1305UsesDirectionalKeysAndRejectsTampering() {
    byte[] clientNonce = new byte[16];
    byte[] serverNonce = new byte[16];
    Arrays.fill(clientNonce, (byte) 0x11);
    Arrays.fill(serverNonce, (byte) 0x22);

    var keys = new SessionKeyDeriver().derive("shared-secret", clientNonce, serverNonce);
    TransportCipher clientToServer =
        new TransportCipher(keys.clientToServer(), EncryptionContext.CLIENT_TO_SERVER);
    TransportCipher serverToClient =
        new TransportCipher(keys.serverToClient(), EncryptionContext.SERVER_TO_CLIENT);
    byte[] plaintext = new byte[] {0x01, 0x02, 0x03, 0x04};
    byte[] frame = clientToServer.encrypt(plaintext, 0);

    assertArrayEquals(plaintext, clientToServer.decrypt(Unpooled.wrappedBuffer(frame), 0));
    assertThrows(
        IllegalArgumentException.class,
        () -> serverToClient.decrypt(Unpooled.wrappedBuffer(frame), 0));
  }

  @Test
  void pipelineCompletesHandshakeBeforeEncryptedLoginAndPing() {
    String secret = "test-secret-key";
    EncryptionContext session = new EncryptionContext(new TransportHandshake(secret));
    AtomicReference<String> remoteDisconnect = new AtomicReference<>();
    AtomicBoolean pingRefreshed = new AtomicBoolean(false);

    EmbeddedChannel channel =
        new EmbeddedChannel(
            new LengthFieldBasedFrameDecoder(1024 * 1024, 0, 4, 0, 4),
            new LengthFieldPrepender(4),
            new ProxyPacketCodec(session),
            new ProxyFrameCodec(
                session,
                ProxyFrameCodec.extractCleanIp(new InetSocketAddress("198.51.100.7", 19132)),
                19132,
                () -> 62L,
                remoteDisconnect::set,
                () -> pingRefreshed.set(true)));

    try {
      ByteBuf stream = Unpooled.buffer();
      ByteBuf handshakeFrame = readNextTcpFrame(channel, stream);
      HandshakePacket handshake = new HandshakePacket();
      handshake.decode(handshakeFrame);
      handshakeFrame.release();

      HandshakeResponsePacket response =
          new TransportHandshake(secret).createServerResponse(handshake);
      writeInboundPacket(channel, response);

      var keys =
          new SessionKeyDeriver()
              .derive(secret, handshake.getClientNonce(), response.getServerNonce());
      TransportCipher serverToClient =
          new TransportCipher(keys.serverToClient(), EncryptionContext.SERVER_TO_CLIENT);
      TransportCipher clientToServer =
          new TransportCipher(keys.clientToServer(), EncryptionContext.CLIENT_TO_SERVER);

      ByteBuf encryptedLogin = readNextTcpFrame(channel, stream);
      ByteBuf loginPayload = Unpooled.wrappedBuffer(clientToServer.decrypt(encryptedLogin, 0));
      LoginPacket login = new LoginPacket();
      login.decode(loginPayload);
      assertEquals("198.51.100.7", login.getIp());
      assertEquals(19132, login.getPort());
      encryptedLogin.release();

      ByteBuf ping = Unpooled.buffer();
      new LatencyPacket(123_456_789L).encode(ping);
      byte[] encryptedPing = serverToClient.encrypt(readBytes(ping), 0);
      ping.release();
      assertFalse(channel.writeInbound(frame(encryptedPing)));
      assertTrue(pingRefreshed.get());

      ByteBuf encryptedPong = readNextTcpFrame(channel, stream);
      ByteBuf pongPayload = Unpooled.wrappedBuffer(clientToServer.decrypt(encryptedPong, 1));
      LatencyPacket pong = new LatencyPacket();
      pong.decode(pongPayload);
      assertEquals(123_456_789L, pong.getTimestamp());
      assertEquals(62, pong.getUpstream());
      encryptedPong.release();
      stream.release();
    } finally {
      channel.finishAndReleaseAll();
    }
  }

  private static void writeInboundPacket(EmbeddedChannel channel, ProxyPacket packet) {
    ByteBuf payload = Unpooled.buffer();
    packet.encode(payload);
    channel.writeInbound(frame(readBytes(payload)));
    payload.release();
  }

  private static ByteBuf frame(byte[] payload) {
    ByteBuf result = Unpooled.buffer(4 + payload.length);
    result.writeInt(payload.length);
    result.writeBytes(payload);
    return result;
  }

  private static byte[] readBytes(ByteBuf buf) {
    byte[] bytes = new byte[buf.readableBytes()];
    buf.readBytes(bytes);
    return bytes;
  }

  private static ByteBuf readNextTcpFrame(EmbeddedChannel channel, ByteBuf streamAccumulator) {
    ByteBuf chunk;
    while ((chunk = channel.readOutbound()) != null) {
      try {
        streamAccumulator.writeBytes(chunk);
      } finally {
        chunk.release();
      }
    }

    assertTrue(streamAccumulator.readableBytes() >= 4, "Expected a TCP frame");
    int frameLength = streamAccumulator.readInt();
    assertTrue(streamAccumulator.readableBytes() >= frameLength, "Expected a complete TCP frame");
    ByteBuf frame = streamAccumulator.readBytes(frameLength);
    streamAccumulator.discardReadBytes();
    return frame;
  }
}
