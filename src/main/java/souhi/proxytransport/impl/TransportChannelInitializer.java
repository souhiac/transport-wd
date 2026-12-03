package souhi.proxytransport.impl;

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
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.util.concurrent.Promise;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import souhi.proxytransport.codec.ProxyFrameCodec;
import souhi.proxytransport.codec.ProxyPacketCodec;
import souhi.proxytransport.compression.ProxyTransportCompressionCodec;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.integration.CustomClientEventHandler;

import static dev.waterdog.waterdogpe.network.connection.codec.initializer.ProxiedSessionInitializer.*;

public class TransportChannelInitializer extends ChannelInitializer<Channel> {
    private static final String FRAME_DECODER = "frame-decoder";
    private static final String FRAME_ENCODER = "frame-encoder";
    public static final int MAX_FRAME_LENGTH = 16 * 1024 * 1024; // 16 MiB safety cap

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

        channel.pipeline()
                .addLast(FRAME_DECODER, new LengthFieldBasedFrameDecoder(MAX_FRAME_LENGTH, 0, 4, 0, 4))
                .addLast(FRAME_ENCODER, new LengthFieldPrepender(4))
                .addLast(ProxyPacketCodec.NAME, new ProxyPacketCodec())
                .addLast(ProxyFrameCodec.NAME, new ProxyFrameCodec(this.config, this.player, connection))
                .addLast(CompressionCodec.NAME, new ProxyTransportCompressionCodec(
                        getCompressionStrategy(compression, rakVersion, true),
                        false,
                        this.config.isUseZstd(),
                        this.config.getZstdLevel()
                ))
                .addLast(BedrockBatchDecoder.NAME, BATCH_DECODER)
                .addLast(BedrockBatchEncoder.NAME, new BedrockBatchEncoder())
                .addLast(BedrockPacketCodec.NAME, getPacketCodec(rakVersion))
                .addLast(ClientPacketQueue.NAME, new ClientPacketQueue());

        channel.pipeline().addLast(ClientConnection.NAME, connection);

        if (connection.getPacketDirection() != PacketDirection.SERVER_BOUND) {
            throw new IllegalStateException("Client connection must have a server-bound packet direction");
        }

        channel.pipeline()
                .addLast(CustomClientEventHandler.NAME, new CustomClientEventHandler(this.player, connection))
                .addLast(new ChannelActiveHandler(connection, this.promise));
    }

    protected TransportClientConnection createConnection(Channel channel) {
        return new TransportClientConnection(this.player, this.serverInfo, channel, this.config);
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
