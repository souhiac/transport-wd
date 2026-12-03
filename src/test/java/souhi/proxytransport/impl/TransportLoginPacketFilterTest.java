package souhi.proxytransport.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.junit.jupiter.api.Test;

final class TransportLoginPacketFilterTest {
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
