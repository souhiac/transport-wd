package souhi.proxytransport.impl;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import java.util.ArrayList;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.LoginPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackChunkRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;

/**
 * Transport performs the login/session bootstrap itself. The Bedrock login handshake must not be
 * sent again to PocketMine, otherwise PocketMine starts its normal JWT flow a second time.
 */
public final class TransportLoginPacketFilter extends ChannelDuplexHandler {
  private static final AttributeKey<Boolean> TRANSPORT_LOGIN_SENT =
      AttributeKey.valueOf("souhi.transport.login-sent");

  public static void markTransportLoginSent(Channel channel) {
    channel.attr(TRANSPORT_LOGIN_SENT).set(true);
  }

  @Override
  public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
    if (isSkippedPacket(message)) {
      ReferenceCountUtil.release(message);
      return;
    }

    context.fireChannelRead(message);
  }

  @Override
  public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
      throws Exception {
    if (!isTransportLoginSent(context) && isBedrockMessage(message)) {
      ReferenceCountUtil.release(message);
      promise.setSuccess();
      return;
    }

    if (isSkippedPacket(message)) {
      ReferenceCountUtil.release(message);
      promise.setSuccess();
      return;
    }

    if (message instanceof BedrockBatchWrapper batch && filterBatch(batch)) {
      promise.setSuccess();
      return;
    }

    context.write(message, promise);
  }

  private static boolean isTransportLoginSent(ChannelHandlerContext context) {
    return Boolean.TRUE.equals(context.channel().attr(TRANSPORT_LOGIN_SENT).get());
  }

  private static boolean isSkippedPacket(Object message) {
    if (message instanceof BedrockPacketWrapper wrapper) {
      return isSkippedPacket(wrapper.getPacket());
    }

    return message instanceof BedrockPacket packet && isSkippedPacket(packet);
  }

  private static boolean isBedrockMessage(Object message) {
    return message instanceof BedrockBatchWrapper
        || message instanceof BedrockPacketWrapper
        || message instanceof BedrockPacket;
  }

  private static boolean isSkippedPacket(BedrockPacket packet) {
    return packet instanceof LoginPacket
        || packet instanceof RequestNetworkSettingsPacket
        || packet instanceof ClientCacheStatusPacket
        || packet instanceof ResourcePackChunkRequestPacket
        || packet instanceof ResourcePackClientResponsePacket;
  }

  private static boolean filterBatch(BedrockBatchWrapper batch) {
    List<BedrockPacketWrapper> packets = batch.getPackets();

    if (packets == null || packets.isEmpty()) {
      return false;
    }

    List<BedrockPacketWrapper> kept = new ArrayList<>(packets.size());
    boolean changed = false;

    for (BedrockPacketWrapper packet : packets) {
      if (isSkippedPacket(packet)) {
        ReferenceCountUtil.release(packet);
        changed = true;
      } else {
        kept.add(packet);
      }
    }

    if (!changed) {
      return false;
    }

    batch.setPackets(kept);
    batch.modify();

    if (kept.isEmpty()) {
      ReferenceCountUtil.release(batch);
      return true;
    }

    return false;
  }
}
