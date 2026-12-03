package souhi.proxytransport.codec;

import dev.waterdog.waterdogpe.player.ProxiedPlayer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageCodec;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.impl.TransportClientConnection;
import souhi.proxytransport.protocol.*;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class ProxyFrameCodec extends MessageToMessageCodec<ProxyPacket, BedrockBatchWrapper> {
    public static final String NAME = "frame-id-codec";

    private final String secretKey;
    private final String playerIp;
    private final int playerPort;
    private final LongSupplier upstreamPingSupplier;
    private final Consumer<String> remoteDisconnectHandler;
    private final Runnable onPingReceived;

    public ProxyFrameCodec(
            TransportConfig config,
            ProxiedPlayer player,
            TransportClientConnection connection
    ) {
        this(
                config.getSecretKey(),
                extractCleanIp(player.getAddress()),
                player.getAddress() != null ? player.getAddress().getPort() : 0,
                player::getPing,
                connection::onRemoteDisconnect,
                connection::refreshTcpPing
        );
    }

    public ProxyFrameCodec(
            String secretKey,
            String playerIp,
            int playerPort,
            LongSupplier upstreamPingSupplier,
            Consumer<String> remoteDisconnectHandler,
            Runnable onPingReceived
    ) {
        this.secretKey = secretKey != null ? secretKey : "";
        this.playerIp = playerIp != null ? playerIp : "127.0.0.1";
        this.playerPort = playerPort;
        this.upstreamPingSupplier = upstreamPingSupplier;
        this.remoteDisconnectHandler = remoteDisconnectHandler;
        this.onPingReceived = onPingReceived;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        // Send HandshakePacket (frame #1) + LoginPacket (frame #2) before ChannelActiveHandler completes connection promise
        ctx.write(new HandshakePacket(this.secretKey));
        ctx.writeAndFlush(new LoginPacket(this.playerIp, this.playerPort));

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
        if (msg instanceof ForwardPacket forward) {
            ByteBuf payload = forward.getPayload();
            if (payload != null && payload.isReadable()) {
                out.add(BedrockBatchWrapper.newInstance(payload.retain(), null));
            }
        } else if (msg instanceof PingPacket ping) {
            long rawPing = this.upstreamPingSupplier != null ? this.upstreamPingSupplier.getAsLong() : 0L;
            int upstreamLatency = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, rawPing));

            ctx.writeAndFlush(new PongPacket(ping.getTimestamp(), upstreamLatency));

            if (this.onPingReceived != null) {
                this.onPingReceived.run();
            }
        } else if (msg instanceof DisconnectPacket disconnect) {
            if (this.remoteDisconnectHandler != null) {
                this.remoteDisconnectHandler.accept(disconnect.getReason());
            } else {
                ctx.close();
            }
        }
    }

    public static String extractCleanIp(InetSocketAddress address) {
        if (address == null) {
            return "127.0.0.1";
        }
        String host = address.getAddress() != null
                ? address.getAddress().getHostAddress()
                : address.getHostString();
        int scopeIdx = host.indexOf('%');
        return scopeIdx >= 0 ? host.substring(0, scopeIdx) : host;
    }
}
