package souhi.proxytransport.impl;

import static dev.waterdog.waterdogpe.network.connection.codec.initializer.ProxiedSessionInitializer.*;

import com.google.gson.JsonObject;
import dev.waterdog.waterdogpe.network.NetworkMetrics;
import dev.waterdog.waterdogpe.network.connection.client.ClientConnection;
import dev.waterdog.waterdogpe.network.connection.codec.batch.BedrockBatchDecoder;
import dev.waterdog.waterdogpe.network.connection.codec.batch.BedrockBatchEncoder;
import dev.waterdog.waterdogpe.network.connection.codec.client.ClientPacketQueue;
import dev.waterdog.waterdogpe.network.connection.codec.compression.CompressionType;
import dev.waterdog.waterdogpe.network.connection.codec.packet.BedrockPacketCodec;
import dev.waterdog.waterdogpe.network.serverinfo.ServerInfo;
import dev.waterdog.waterdogpe.player.ProxiedPlayer;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.util.concurrent.Promise;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import souhi.proxytransport.codec.ProxyFrameCodec;
import souhi.proxytransport.codec.ProxyPacketCodec;
import souhi.proxytransport.compression.ProxyTransportCompressionCodec;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.integration.CustomClientEventHandler;
import souhi.proxytransport.security.EncryptionContext;
import souhi.proxytransport.security.TransportHandshake;

public class TransportChannelInitializer extends ChannelInitializer<Channel> {
  private static final String FRAME_DECODER = "frame-decoder";
  private static final String FRAME_ENCODER = "frame-encoder";
  public static final int MAX_FRAME_LENGTH = 2 * 1024 * 1024;

  private final ProxiedPlayer player;
  private final ServerInfo serverInfo;
  private final Promise<ClientConnection> promise;
  private final TransportConfig config;

  public TransportChannelInitializer(
      ProxiedPlayer player,
      ServerInfo serverInfo,
      Promise<ClientConnection> promise,
      TransportConfig config

  ) {
    this.player = player;
    this.serverInfo = serverInfo;
    this.promise = promise;
    this.config = config;
  }

  @Override
  protected void initChannel(Channel channel) {
    int rakVersion = this.player.getProtocol().getRaknetVersion();
    CompressionType compression = this.player.getProxy().getConfiguration().getCompression();

    channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.SERVER_BOUND);

    NetworkMetrics metrics = this.player.getProxy().getNetworkMetrics();

    if (metrics != null) {
      channel.attr(NetworkMetrics.ATTRIBUTE).set(metrics);
    }

    TransportClientConnection connection = this.createConnection(channel);
    EncryptionContext session =
        new EncryptionContext(new TransportHandshake(this.config.getSecretKey()));
    String forwardedIp = this.resolveForwardedIp();

    channel
        .pipeline()
        .addLast(
            FRAME_DECODER,
            new LengthFieldBasedFrameDecoder(this.config.getMaxFrameBytes() + 4, 0, 4, 0, 4))
        .addLast(FRAME_ENCODER, new LengthFieldPrepender(4))
        .addLast(
            ProxyPacketCodec.NAME, new ProxyPacketCodec(session, this.config.getMaxFrameBytes()))
        .addLast(
            ProxyFrameCodec.NAME,
            new ProxyFrameCodec(
                session,
                forwardedIp,
                this.player.getAddress() != null ? this.player.getAddress().getPort() : 0,
                this.player.getProtocol().getProtocol(),
                this.player.getXuid(),
                this.player.getName(),
                this.compressClientData(this.player.getLoginData().getClientData()),
                this.player::getPing,
                connection::onRemoteDisconnect,
                connection::refreshTcpPing,
                connection::onTransportLoginSent))
        .addLast(
            CompressionCodec.NAME,
            new ProxyTransportCompressionCodec(
                getCompressionStrategy(compression, rakVersion, true),
                true, // PMMP always prefixes server batches, including NONE before compression
                      // negotiation.
                true, // The existing compressed buffer already contains the PMMP compression
                      // prefix.
                this.config.isUseZstd(),
                this.config.getZstdLevel()));
    installBatchHandlers(channel.pipeline());
    channel.pipeline()
        .addLast(BedrockPacketCodec.NAME, getPacketCodec(rakVersion))
        .addLast(ClientPacketQueue.NAME, new ClientPacketQueue());

    channel.pipeline().addLast(ClientConnection.NAME, connection);

    if (connection.getPacketDirection() != PacketDirection.SERVER_BOUND) {
      throw new IllegalStateException(
          "Client connection must have a server-bound packet direction");
    }

    channel
        .pipeline()
        .addLast(
            CustomClientEventHandler.NAME, new CustomClientEventHandler(this.player, connection))
        .addLast(new ChannelActiveHandler(connection, this.promise));
  }

  static void installBatchHandlers(ChannelPipeline pipeline) {
    // Outbound handlers run in reverse. Filter before Waterdog concatenates the packet buffers.
    pipeline
        .addLast(BedrockBatchDecoder.NAME, BATCH_DECODER)
        .addLast(BedrockBatchEncoder.NAME, new BedrockBatchEncoder())
        .addLast("transport-login-filter", new TransportLoginPacketFilter());
  }

  protected TransportClientConnection createConnection(Channel channel) {
    return new TransportClientConnection(this.player, this.serverInfo, channel, this.config);
  }

  private String resolveForwardedIp() {
    if (!this.config.getForwardedIp().isEmpty()) {
      return this.config.getForwardedIp();
    }

    return ProxyFrameCodec.extractCleanIp(this.player.getAddress());
  }

  private byte[] compressClientData(JsonObject clientData) {
    if (clientData == null) {
      clientData = new JsonObject();
    }

    byte[] input = clientData.toString().getBytes(StandardCharsets.UTF_8);
    Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, false);
    ByteArrayOutputStream output = new ByteArrayOutputStream(input.length);
    byte[] buffer = new byte[1024];
    try {
      deflater.setInput(input);
      deflater.finish();
      while (!deflater.finished()) {
        int count = deflater.deflate(buffer);

        if (count == 0 && !deflater.finished()) {
          throw new IllegalStateException("Unable to compress transport client data");
        }

        output.write(buffer, 0, count);
      }

      return output.toByteArray();
    } finally {
      deflater.end();
    }
  }

  @RequiredArgsConstructor
  private static final class ChannelActiveHandler extends ChannelInboundHandlerAdapter {
    private final ClientConnection connection;
    private final Promise<ClientConnection> promise;

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
      this.promise.trySuccess(this.connection);
      ctx.channel().pipeline().remove(this);
    }
  }
}
