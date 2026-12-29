package souhi.proxytransport.impl;

import dev.waterdog.waterdogpe.network.connection.client.BedrockClientConnection;
import dev.waterdog.waterdogpe.network.protocol.ProtocolVersion;
import dev.waterdog.waterdogpe.network.protocol.handler.downstream.InitialHandler;
import dev.waterdog.waterdogpe.network.protocol.handler.downstream.SwitchDownstreamHandler;
import dev.waterdog.waterdogpe.network.serverinfo.ServerInfo;
import dev.waterdog.waterdogpe.player.ProxiedPlayer;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.epoll.EpollTcpInfo;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.SecretKey;
import lombok.extern.log4j.Log4j2;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionStrategy;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import souhi.proxytransport.codec.ProxyFrameCodec;
import souhi.proxytransport.compression.ProxyTransportCompressionCodec;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.protocol.DisconnectPacket;

@Log4j2(topic = "ClientConnection")
public class TransportClientConnection extends BedrockClientConnection {

  private final Channel channel;
  private final TransportConfig config;
  private final BlockClickFilter blockClicks = new BlockClickFilter(System::nanoTime);

  private final AtomicBoolean activeChannelLock = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final AtomicInteger packetSendingLimit = new AtomicInteger(0);
  private final AtomicBoolean packetSendingLock = new AtomicBoolean(false);

  private volatile long latencyMicros = 0L;
  private final List<ScheduledFuture<?>> scheduledTasks = new ArrayList<>();

  public TransportClientConnection(
      ProxiedPlayer player, ServerInfo serverInfo, Channel channel, TransportConfig config

  ) {
    super(player, serverInfo, channel);
    this.channel = channel;
    this.config = config;

    this.channel.closeFuture().addListener(future -> this.cleanActiveChannels());

    if (config.getMaxUpstreamPackets() > 0) {
      this.scheduledTasks.add(
          channel
              .eventLoop()
              .scheduleAtFixedRate(() -> this.packetSendingLimit.set(0), 1, 1, TimeUnit.SECONDS));
    }
  }

  @Override
  public void channelInactive(ChannelHandlerContext ctx) throws Exception {
    this.cleanActiveChannels();
    super.channelInactive(ctx);
  }

  public void cleanActiveChannels() {
    if (!this.activeChannelLock.compareAndSet(false, true)) {
      return;
    }

    for (Iterator<ScheduledFuture<?>> iterator = this.scheduledTasks.iterator();
        iterator.hasNext(); ) {
      iterator.next().cancel(false);
      iterator.remove();
    }
  }

  /**
   * Transport completes the downstream login without Waterdog's NetworkSettings packet. Install the
   * same normal downstream state machine so StartGame initializes rewrite state while
   * ProxyBatchBridge stays active.
   */
  public void onTransportLoginSent() {
    BedrockPacketHandler nextHandler =
        this.getPlayer().getDownstreamConnection() == null
            ? new InitialHandler(this.getPlayer(), this)
            : new SwitchDownstreamHandler(this.getPlayer(), this);
    this.setPacketHandler(nextHandler);
  }

  private boolean checkRateLimit(int packetCount) {
    int maxPackets = this.config.getMaxUpstreamPackets();

    if (maxPackets <= 0) {
      return true;
    }

    int current = this.packetSendingLimit.addAndGet(packetCount);

    if (current >= maxPackets) {
      if (this.packetSendingLock.compareAndSet(false, true)) {
        this.getPlayer()
            .getLogger()
            .warning(
                "{} sent too many packets ({}/s), disconnecting.",
                this.getPlayer().getName(),
                current);
        String reason = this.getPlayer().getPlayerLanguage().builtin("waterdog.transport.limit");
        this.getPlayer().getConnection().disconnect(reason);
      }

      return false;
    }

    return !this.packetSendingLock.get();
  }

  @Override
  public void sendPacket(BedrockPacket packet) {
    if (!this.blockClicks.isDuplicate(packet) && this.checkRateLimit(1)) {
      super.sendPacket(packet);
    }
  }

  @Override
  public void sendPacketImmediately(BedrockPacket packet) {
    if (!this.blockClicks.isDuplicate(packet) && this.checkRateLimit(1)) {
      super.sendPacketImmediately(packet);
    }
  }

  @Override
  public void sendPacket(BedrockBatchWrapper wrapper) {
    if (!this.blockClicks.filter(wrapper) && this.checkRateLimit(wrapper.getPackets().size())) {
      super.sendPacket(wrapper);
      return;
    }

    wrapper.release();
  }

  @Override
  public void setCompressionStrategy(CompressionStrategy strategy) {
    super.setCompressionStrategy(strategy);

    boolean needsPrefix =
        this.getPlayer().getProtocol().isAfterOrEqual(ProtocolVersion.MINECRAFT_PE_1_20_60);
    ProxyTransportCompressionCodec customCodec =
        new ProxyTransportCompressionCodec(
            strategy, needsPrefix, this.config.isUseZstd(), this.config.getZstdLevel());

    ChannelHandler existing = this.channel.pipeline().get(CompressionCodec.NAME);

    if (existing == null) {
      this.channel.pipeline().addAfter(ProxyFrameCodec.NAME, CompressionCodec.NAME, customCodec);
    } else {
      this.channel.pipeline().replace(CompressionCodec.NAME, CompressionCodec.NAME, customCodec);
    }
  }

  @Override
  public void enableEncryption(SecretKey secretKey) {
    // Server-to-server TCP transport does not use Bedrock stream encryption
  }

  public boolean supportsEncryption() {
    return false;
  }

  @Override
  public void disconnect() {
    this.disconnectWithReason("Client disconnected");
  }

  public void disconnectWithReason(String reason) {
    if (!this.closed.compareAndSet(false, true)) {
      return;
    }

    this.cleanActiveChannels();

    if (this.channel.isActive()) {
      ChannelHandlerContext frameCtx = this.channel.pipeline().context(ProxyFrameCodec.NAME);

      if (frameCtx != null) {
        frameCtx
            .writeAndFlush(new DisconnectPacket(reason))
            .addListener(ChannelFutureListener.CLOSE);
        return;
      }
    }

    this.channel.close();
  }

  public void onRemoteDisconnect(String reason) {
    this.closed.set(true);
    this.cleanActiveChannels();

    if (reason != null && !reason.isEmpty()) {
      this.getPlayer()
          .getLogger()
          .warning(
              "[{}|{}] -> Downstream [{}] closed Transport session: {}",
              this.getSocketAddress(),
              this.getPlayer().getName(),
              this.getServerInfo().getServerName(),
              reason);
    }

    this.channel.close();
  }

  public void refreshTcpPing() {
    if (this.channel instanceof EpollSocketChannel epollChannel && epollChannel.isActive()) {
      EpollTcpInfo tcpInfo = epollChannel.tcpInfo();

      if (tcpInfo != null) {
        this.latencyMicros = Math.max(0L, tcpInfo.rtt());
      }
    }
  }

  @Override
  public long getPing() {
    this.refreshTcpPing();
    return this.latencyMicros / 1000L;
  }

  public long getMicroSecondsPing() {
    this.refreshTcpPing();
    return this.latencyMicros;
  }
}
