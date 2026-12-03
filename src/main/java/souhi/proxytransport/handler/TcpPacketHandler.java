package souhi.proxytransport.handler;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import souhi.proxytransport.impl.TransportLoginPacketFilter;
import souhi.proxytransport.protocol.DisconnectPacket;
import souhi.proxytransport.protocol.ForwardPacket;
import souhi.proxytransport.protocol.HandshakeResponsePacket;
import souhi.proxytransport.protocol.LatencyPacket;
import souhi.proxytransport.protocol.LoginPacket;
import souhi.proxytransport.security.EncryptionContext;

public final class TcpPacketHandler extends PacketHandler {
  private final EncryptionContext encryptionContext;
  private final String playerIp;
  private final int playerPort;
  private final int protocol;
  private final String xuid;
  private final String username;
  private final byte[] compressedClientData;
  private final LongSupplier upstreamPingSupplier;
  private final Consumer<String> remoteDisconnectHandler;
  private final Runnable onPingReceived;
  private final Runnable onLoginSent;

  public TcpPacketHandler(
      EncryptionContext encryptionContext,
      String playerIp,
      int playerPort,
      int protocol,
      String xuid,
      String username,
      byte[] compressedClientData,
      LongSupplier upstreamPingSupplier,
      Consumer<String> remoteDisconnectHandler,
      Runnable onPingReceived

  ) {
    this(
        encryptionContext,
        playerIp,
        playerPort,
        protocol,
        xuid,
        username,
        compressedClientData,
        upstreamPingSupplier,
        remoteDisconnectHandler,
        onPingReceived,
        () -> {});
  }

  public TcpPacketHandler(
      EncryptionContext encryptionContext,
      String playerIp,
      int playerPort,
      int protocol,
      String xuid,
      String username,
      byte[] compressedClientData,
      LongSupplier upstreamPingSupplier,
      Consumer<String> remoteDisconnectHandler,
      Runnable onPingReceived,
      Runnable onLoginSent

  ) {
    this.encryptionContext = encryptionContext;
    this.playerIp = playerIp;
    this.playerPort = playerPort;
    this.protocol = protocol;
    this.xuid = xuid;
    this.username = username;
    this.compressedClientData = Arrays.copyOf(compressedClientData, compressedClientData.length);
    this.upstreamPingSupplier = upstreamPingSupplier;
    this.remoteDisconnectHandler = remoteDisconnectHandler;
    this.onPingReceived = onPingReceived;
    this.onLoginSent = onLoginSent;
  }

  @Override
  public boolean handleHandshakeResponse(
      HandshakeResponsePacket packet, ChannelHandlerContext context

  ) {
    this.encryptionContext.acceptServerResponse(packet);
    TransportLoginPacketFilter.markTransportLoginSent(context.channel());
    this.onLoginSent.run();
    context.writeAndFlush(
        new LoginPacket(
            this.playerIp,
            this.playerPort,
            this.protocol,
            this.xuid,
            this.username,
            this.compressedClientData));
    return true;
  }

  @Override
  public boolean handleForward(
      ForwardPacket packet, ChannelHandlerContext context, List<Object> output

  ) {
    ByteBuf payload = packet.getPayload();

    if (payload != null && payload.isReadable()) {
      output.add(BedrockBatchWrapper.newInstance(payload.retain(), null));
    }

    return true;
  }

  @Override
  public boolean handleLatency(LatencyPacket packet, ChannelHandlerContext context) {
    if (packet.isResponse()) {
      return false;
    }

    long rawPing = this.upstreamPingSupplier != null ? this.upstreamPingSupplier.getAsLong() : 0L;
    int upstreamLatency = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, rawPing));
    context.writeAndFlush(new LatencyPacket(packet.getTimestamp(), upstreamLatency));

    if (this.onPingReceived != null) {
      this.onPingReceived.run();
    }

    return true;
  }

  @Override
  public boolean handleDisconnect(DisconnectPacket packet, ChannelHandlerContext context) {
    if (this.remoteDisconnectHandler != null) {
      this.remoteDisconnectHandler.accept(packet.getReason());
    } else {
      context.close();
    }

    return true;
  }
}
