package souhi.proxytransport.codec;

import dev.waterdog.waterdogpe.player.ProxiedPlayer;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageCodec;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.handler.PacketHandler;
import souhi.proxytransport.handler.TcpPacketHandler;
import souhi.proxytransport.impl.TransportClientConnection;
import souhi.proxytransport.protocol.*;
import souhi.proxytransport.security.EncryptionContext;

public final class ProxyFrameCodec extends MessageToMessageCodec<ProxyPacket, BedrockBatchWrapper> {
  public static final String NAME = "frame-id-codec";

  private final EncryptionContext encryptionContext;
  private final PacketHandler packetHandler;

  public ProxyFrameCodec(
      TransportConfig config, ProxiedPlayer player, TransportClientConnection connection

  ) {
    this(
        new EncryptionContext(
            new souhi.proxytransport.security.TransportHandshake(config.getSecretKey())),
        extractCleanIp(player.getAddress()),
        player.getAddress() != null ? player.getAddress().getPort() : 0,
        player::getPing,
        connection::onRemoteDisconnect,
        connection::refreshTcpPing,
        connection::onTransportLoginSent);
  }

  public ProxyFrameCodec(
      EncryptionContext encryptionContext,
      String playerIp,
      int playerPort,
      LongSupplier upstreamPingSupplier,
      Consumer<String> remoteDisconnectHandler,
      Runnable onPingReceived

  ) {
    this(
        encryptionContext,
        playerIp,
        playerPort,
        upstreamPingSupplier,
        remoteDisconnectHandler,
        onPingReceived,
        () -> {});
  }

  public ProxyFrameCodec(
      EncryptionContext encryptionContext,
      String playerIp,
      int playerPort,
      LongSupplier upstreamPingSupplier,
      Consumer<String> remoteDisconnectHandler,
      Runnable onPingReceived,
      Runnable onLoginSent

  ) {
    this(
        encryptionContext,
        playerIp,
        playerPort,
        0,
        "",
        "",
        new byte[0],
        upstreamPingSupplier,
        remoteDisconnectHandler,
        onPingReceived,
        onLoginSent);
  }

  public ProxyFrameCodec(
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

  public ProxyFrameCodec(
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
    this.packetHandler =
        new TcpPacketHandler(
            encryptionContext,
            playerIp != null ? playerIp : "127.0.0.1",
            playerPort,
            protocol,
            xuid,
            username,
            Arrays.copyOf(compressedClientData, compressedClientData.length),
            upstreamPingSupplier,
            remoteDisconnectHandler,
            onPingReceived,
            onLoginSent);
  }

  @Override
  public void channelActive(ChannelHandlerContext ctx) throws Exception {
    ctx.writeAndFlush(this.encryptionContext.createClientHandshake());

    super.channelActive(ctx);
  }

  @Override
  protected void encode(ChannelHandlerContext ctx, BedrockBatchWrapper msg, List<Object> out) {
    if (msg.getCompressed() == null) {
      throw new IllegalStateException("BedrockBatchWrapper compressed buffer is null");
    }

    out.add(new ForwardPacket(msg.getCompressed().retain()));
  }

  @Override
  protected void decode(ChannelHandlerContext ctx, ProxyPacket msg, List<Object> out) {
    msg.handle(this.packetHandler, ctx, out);
  }

  public static String extractCleanIp(InetSocketAddress address) {
    if (address == null) {
      return "127.0.0.1";
    }

    String host =
        address.getAddress() != null
            ? address.getAddress().getHostAddress()
            : address.getHostString();
    int scopeIdx = host.indexOf('%');
    return scopeIdx >= 0 ? host.substring(0, scopeIdx) : host;
  }
}
