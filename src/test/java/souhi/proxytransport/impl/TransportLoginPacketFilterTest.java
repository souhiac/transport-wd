package souhi.proxytransport.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.junit.jupiter.api.Test;

final class TransportLoginPacketFilterTest {
  @Test
  void rebuildsMixedBatchBytesInGameplayOrderBeforeCompression() {
    EmbeddedChannel channel = new EmbeddedChannel();
    TransportChannelInitializer.installBatchHandlers(channel.pipeline());
    TransportLoginPacketFilter.markTransportLoginSent(channel);
    ByteBuf first = Unpooled.wrappedBuffer(new byte[] {9, 42});
    ByteBuf skipped = Unpooled.wrappedBuffer(new byte[] {7});
    ByteBuf last = Unpooled.wrappedBuffer(new byte[] {9, 24});
    try {
      BedrockBatchWrapper batch = BedrockBatchWrapper.create(
          0, new TextPacket(), new RequestNetworkSettingsPacket(), new TextPacket());
      batch.getPackets().get(0).setPacketBuffer(first);
      batch.getPackets().get(1).setPacketBuffer(skipped);
      batch.getPackets().get(2).setPacketBuffer(last);
      assertTrue(channel.writeOutbound(batch));
      BedrockBatchWrapper encoded = channel.readOutbound();
      try {
        assertArrayEquals(new byte[] {2, 9, 42, 2, 9, 24}, ByteBufUtil.getBytes(encoded.getUncompressed()));
        assertEquals(0, skipped.refCnt());
      } finally {
        encoded.release();
      }
    } finally {
      channel.finishAndReleaseAll();
    }
    assertEquals(0, first.refCnt());
    assertEquals(0, last.refCnt());
  }

  @Test
  void preservesEncodedGameplayAndReleasesEntireBootstrapBatches() {
    EmbeddedChannel channel = new EmbeddedChannel();
    TransportChannelInitializer.installBatchHandlers(channel.pipeline());
    TransportLoginPacketFilter.markTransportLoginSent(channel);
    ByteBuf compressed = Unpooled.wrappedBuffer(new byte[] {-1, 1, 9});
    try {
      BedrockBatchWrapper bootstrap = BedrockBatchWrapper.create(0, new ClientCacheStatusPacket());
      bootstrap.getPackets().get(0).setPacketBuffer(Unpooled.wrappedBuffer(new byte[] {7}));
      assertFalse(channel.writeOutbound(bootstrap));
      assertEquals(0, bootstrap.refCnt());
      BedrockBatchWrapper gameplay = BedrockBatchWrapper.create(0, new TextPacket());
      gameplay.setCompressed(compressed);
      assertTrue(channel.writeOutbound(gameplay));
      BedrockBatchWrapper encoded = channel.readOutbound();
      try {
        assertSame(compressed, encoded.getCompressed());
        assertFalse(encoded.isModified());
      } finally {
        encoded.release();
      }
    } finally {
      channel.finishAndReleaseAll();
    }
    assertEquals(0, compressed.refCnt());
  }

  @Test
  void dropsBedrockBootstrapBatchBeforeTransportForwarding() {
    EmbeddedChannel channel = new EmbeddedChannel(new TransportLoginPacketFilter());

    assertFalse(
        channel.writeOutbound(
            BedrockBatchWrapper.create(
                0,
                new org.cloudburstmc.protocol.bedrock.packet.LoginPacket(),
                new RequestNetworkSettingsPacket(),
                new ClientCacheStatusPacket(),
                new TextPacket())));

    channel.finishAndReleaseAll();
  }

  @Test
  void keepsGameplayPacketsInMixedBatch() {
    EmbeddedChannel channel = new EmbeddedChannel(new TransportLoginPacketFilter());

    TransportLoginPacketFilter.markTransportLoginSent(channel);

    assertTrue(
        channel.writeOutbound(
            BedrockBatchWrapper.create(0, new RequestNetworkSettingsPacket(), new TextPacket())));

    BedrockBatchWrapper filtered = channel.readOutbound();
    assertEquals(1, filtered.getPackets().size());
    assertInstanceOf(TextPacket.class, filtered.getPackets().get(0).getPacket());
    filtered.release();
    channel.finishAndReleaseAll();
  }
}
