package souhi.proxytransport.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.CompositeByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.MessageToMessageCodec;
import org.cloudburstmc.protocol.common.util.VarInts;
import souhi.proxytransport.protocol.*;

import java.util.List;

public final class ProxyPacketCodec extends MessageToMessageCodec<ByteBuf, ProxyPacket> {
    public static final String NAME = "proxy-packet-codec";

    @Override
    protected void encode(ChannelHandlerContext ctx, ProxyPacket msg, List<Object> out) {
        if (msg instanceof ForwardPacket forward) {
            ByteBuf payload = forward.getPayload();
            if (payload != null && payload.isReadable()) {
                ByteBuf header = ctx.alloc().ioBuffer(1);
                VarInts.writeUnsignedInt(header, ProxyProtocolInfo.FORWARD_PACKET);

                CompositeByteBuf composite = ctx.alloc().compositeDirectBuffer(2);
                composite.addComponent(true, header);
                composite.addComponent(true, payload.retainedSlice());
                out.add(composite);
                return;
            }
        }

        ByteBuf buf = ctx.alloc().ioBuffer();
        try {
            msg.encode(buf);
            out.add(buf.retain());
        } finally {
            buf.release();
        }
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (!in.isReadable()) {
            return;
        }

        int pid = VarInts.readUnsignedInt(in);
        ProxyPacket packet = switch (pid) {
            case ProxyProtocolInfo.LOGIN_PACKET -> new LoginPacket();
            case ProxyProtocolInfo.DISCONNECT_PACKET -> new DisconnectPacket();
            case ProxyProtocolInfo.FORWARD_PACKET -> new ForwardPacket();
            case ProxyProtocolInfo.HANDSHAKE_PACKET -> new HandshakePacket();
            case ProxyProtocolInfo.PING_PACKET -> new PingPacket();
            case ProxyProtocolInfo.PONG_PACKET -> new PongPacket();
            case ProxyProtocolInfo.LATENCY_PACKET -> new LatencyPacket();
            default -> throw new CorruptedFrameException("Unknown ProxyPacket ID: " + pid);
        };

        packet.decodePayload(in);
        out.add(packet);
    }
}
