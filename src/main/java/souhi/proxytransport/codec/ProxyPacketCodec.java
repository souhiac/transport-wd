package souhi.proxytransport.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.MessageToMessageCodec;
import java.util.List;
import org.cloudburstmc.protocol.common.util.VarInts;
import souhi.proxytransport.protocol.DisconnectPacket;
import souhi.proxytransport.protocol.ForwardPacket;
import souhi.proxytransport.protocol.PacketPool;
import souhi.proxytransport.protocol.ProxyPacket;
import souhi.proxytransport.protocol.ProxyProtocolInfo;
import souhi.proxytransport.security.EncryptionContext;

public final class ProxyPacketCodec extends MessageToMessageCodec<ByteBuf, ProxyPacket> {
  public static final String NAME = "proxy-packet-codec";
  private final EncryptionContext encryptionContext;
  private final int maxFrameBytes;

  public ProxyPacketCodec(EncryptionContext encryptionContext) {
    this(encryptionContext, ProxyProtocolInfo.MAX_FRAME_LENGTH);
  }

  public ProxyPacketCodec(EncryptionContext encryptionContext, int maxFrameBytes) {
    this.encryptionContext = encryptionContext;
    this.maxFrameBytes = maxFrameBytes;
  }

  @Override
  protected void encode(ChannelHandlerContext ctx, ProxyPacket msg, List<Object> out) {
    boolean encrypted = this.encryptionContext.isEstablished();
    // Encode into pooled heap storage so JCE can consume the readable range directly.
    ByteBuf buf = encrypted ? ctx.alloc().heapBuffer() : ctx.alloc().ioBuffer();
    try {
      msg.encode(buf);

      if (buf.readableBytes() > this.maxFrameBytes) {
        throw new CorruptedFrameException("Transport frame exceeds configured limit");
      }

      if (encrypted) {
        int offset = buf.arrayOffset() + buf.readerIndex();
        byte[] frame = this.encryptionContext.encrypt(buf.array(), offset, buf.readableBytes());
        out.add(Unpooled.wrappedBuffer(frame));
      } else {
        out.add(buf.retain());
      }
    } finally {
      buf.release();
    }
  }

  @Override
  protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
    if (!in.isReadable()) {
      return;
    }

    ByteBuf decoded = in;

    if (this.encryptionContext.isEstablished()) {
      decoded = Unpooled.wrappedBuffer(this.encryptionContext.decrypt(in));
    }

    try {
      int id = VarInts.readUnsignedInt(decoded);
      ProxyPacket packet = PacketPool.getInstance().getPacketById(id);

      if (packet == null) {
        throw new CorruptedFrameException("Unknown ProxyPacket ID");
      }

      packet.decodePayload(decoded);

      if (decoded.isReadable()
          && !(packet instanceof ForwardPacket)
          && !(packet instanceof DisconnectPacket)) {
        throw new CorruptedFrameException(
            "Trailing bytes after " + packet.getClass().getSimpleName());
      }

      out.add(packet);
    } finally {
      if (decoded != in) {
        decoded.release();
      }
    }
  }
}
