package souhi.proxytransport.compression;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.luben.zstd.Zstd;
import dev.waterdog.waterdogpe.network.connection.codec.initializer.ProxiedSessionInitializer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import java.util.Arrays;
import java.util.HexFormat;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.SimpleCompressionStrategy;
import org.junit.jupiter.api.Test;

final class ProxyTransportCompressionCodecTest {
  private static final int MAX_DECOMPRESSED_BYTES = 2 * 1024 * 1024;
  private static final int TRANSPORT_ZSTD = 0xfe;
  private static final int BEDROCK_NONE = 0xff;

  @Test
  void decodesCompositeZstdFrameAndDiscardsPrivateCompressedBytes() {
    byte[] plain = {0, 1, (byte) 0xff, 3};
    ByteBuf prefix = Unpooled.buffer(1).writeByte(TRANSPORT_ZSTD);
    ByteBuf body = Unpooled.wrappedBuffer(Zstd.compress(plain));
    ByteBuf wire = Unpooled.wrappedBuffer(prefix, body);

    assertDecoded(wire, plain, true);

    assertEquals(0, prefix.refCnt());
    assertEquals(0, body.refCnt());
  }

  @Test
  void decodesDragonflyZstdFrameWithoutDeclaredSize() {
    // Transport-DF's encodeBatch output for a Souhi action result (packet ID 0x1ff).
    HexFormat hex = HexFormat.of();
    byte[] wire = hex.parseHex("fe28b52ffd040039000006ff030101000021b67a18");
    byte[] plain = hex.parseHex("06ff0301010000");

    assertDecoded(Unpooled.wrappedBuffer(wire), plain, true);
  }

  @Test
  void transcodesACompleteTransportBatchForTheBedrockClient() {
    byte[] plain = HexFormat.of().parseHex("06ff0301010000");
    EmbeddedChannel transport = channel(true);
    EmbeddedChannel client =
        new EmbeddedChannel(
            new CompressionCodec(ProxiedSessionInitializer.ZLIB_RAW_STRATEGY, true));
    try {
      assertTrue(
          transport.writeOutbound(
              BedrockBatchWrapper.newInstance(null, Unpooled.wrappedBuffer(plain))));
      BedrockBatchWrapper outgoing = transport.readOutbound();
      try {
        ByteBuf wire = outgoing.getCompressed();
        assertEquals(TRANSPORT_ZSTD, wire.getUnsignedByte(wire.readerIndex()));
        assertTrue(
            transport.writeInbound(BedrockBatchWrapper.newInstance(wire.retainedSlice(), null)));
      } finally {
        outgoing.release();
      }

      BedrockBatchWrapper forwarded = transport.readInbound();
      assertTrue(client.writeOutbound(forwarded));
      BedrockBatchWrapper recompressed = client.readOutbound();
      try {
        ByteBuf wire = recompressed.getCompressed();
        assertEquals(0, wire.getUnsignedByte(wire.readerIndex()));
        assertTrue(client.writeInbound(BedrockBatchWrapper.newInstance(wire.retainedSlice(), null)));
      } finally {
        recompressed.release();
      }
      BedrockBatchWrapper received = client.readInbound();
      try {
        assertArrayEquals(plain, ByteBufUtil.getBytes(received.getUncompressed()));
      } finally {
        received.release();
      }
    } finally {
      client.finishAndReleaseAll();
      transport.finishAndReleaseAll();
    }
  }

  @Test
  void leavesDragonflyRawDeflateToTheNativeStrategy() {
    HexFormat hex = HexFormat.of();
    assertDecoded(
        Unpooled.wrappedBuffer(hex.parseHex("00000700f8ff06ff03010100000300")),
        hex.parseHex("06ff0301010000"),
        false);
  }

  @Test
  void rejectsZstdIfDisabled() {
    assertRejected(prefixed(TRANSPORT_ZSTD, Zstd.compress(new byte[] {1, 2, 3})), false);
  }

  @Test
  void rejectsTruncatedZstdPayload() {
    byte[] compressed = Zstd.compress(new byte[] {1, 2, 3});
    assertRejected(prefixed(TRANSPORT_ZSTD, Arrays.copyOf(compressed, compressed.length - 1)), true);
  }

  @Test
  void acceptsZstdAtTheDecompressedLimit() {
    byte[] plain = largePayload(MAX_DECOMPRESSED_BYTES);
    assertDecoded(prefixed(TRANSPORT_ZSTD, Zstd.compress(plain)), plain, true);
  }

  @Test
  void rejectsZstdAboveTheDecompressedLimit() {
    byte[] plain = largePayload(MAX_DECOMPRESSED_BYTES + 1);
    assertRejected(prefixed(TRANSPORT_ZSTD, Zstd.compress(plain)), true);
  }

  @Test
  void leavesNativeUncompressedFramesUnchanged() {
    byte[] plain = {(byte) 0xfe, 2, 3};
    assertDecoded(prefixed(BEDROCK_NONE, plain), plain, false);
  }

  private static void assertDecoded(ByteBuf wire, byte[] plain, boolean transportZstd) {
    EmbeddedChannel channel = channel(true);
    byte[] expectedWire = ByteBufUtil.getBytes(wire);
    try {
      assertTrue(channel.writeInbound(BedrockBatchWrapper.newInstance(wire, null)));
      BedrockBatchWrapper decoded = channel.readInbound();
      assertNotNull(decoded);
      try {
        ByteBuf uncompressed = decoded.getUncompressed();
        assertNotNull(uncompressed);
        assertArrayEquals(plain, ByteBufUtil.getBytes(uncompressed));
        if (transportZstd) {
          assertNull(decoded.getCompressed());
        } else {
          assertNotNull(decoded.getCompressed());
          assertArrayEquals(expectedWire, ByteBufUtil.getBytes(decoded.getCompressed()));
        }
      } finally {
        decoded.release();
      }
    } finally {
      channel.finishAndReleaseAll();
      assertEquals(0, wire.refCnt());
    }
  }

  private static void assertRejected(ByteBuf wire, boolean useZstd) {
    EmbeddedChannel channel = channel(useZstd);
    try {
      assertThrows(
          DecoderException.class,
          () -> channel.writeInbound(BedrockBatchWrapper.newInstance(wire, null)));
      assertTrue(channel.inboundMessages().isEmpty());
    } finally {
      channel.finishAndReleaseAll();
      assertEquals(0, wire.refCnt());
    }
  }

  private static EmbeddedChannel channel(boolean useZstd) {
    var strategy =
        new SimpleCompressionStrategy(
            ProxiedSessionInitializer.ZLIB_RAW_STRATEGY.getDefaultCompression());
    return new EmbeddedChannel(new ProxyTransportCompressionCodec(strategy, true, true, useZstd, -1));
  }

  private static ByteBuf prefixed(int prefix, byte[] payload) {
    return Unpooled.buffer(1 + payload.length).writeByte(prefix).writeBytes(payload);
  }

  private static byte[] largePayload(int size) {
    byte[] payload = new byte[size];
    payload[0] = 1;
    payload[size - 1] = 2;
    return payload;
  }
}
