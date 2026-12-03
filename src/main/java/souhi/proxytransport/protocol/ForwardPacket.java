package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.AbstractReferenceCounted;
import io.netty.util.ReferenceCounted;
import java.util.List;
import lombok.Getter;
import souhi.proxytransport.handler.PacketHandlerInterface;

@Getter
public final class ForwardPacket extends AbstractReferenceCounted implements ProxyPacket {
  private ByteBuf payload;

  public ForwardPacket() {}

  public ForwardPacket(ByteBuf payload) {
    this.payload = payload;
  }

  @Override
  public int pid() {
    return ProxyProtocolInfo.FORWARD_PACKET;
  }

  @Override
  public ProxyPacket copy() {
    return new ForwardPacket();
  }

  @Override
  public void encodePayload(ByteBuf out) {
    if (this.payload != null && this.payload.isReadable()) {
      out.writeBytes(this.payload, this.payload.readerIndex(), this.payload.readableBytes());
    }
  }

  @Override
  public void decodePayload(ByteBuf in) {
    if (this.payload != null) {
      this.payload.release();
    }

    this.payload = in.readRetainedSlice(in.readableBytes());
  }

  @Override
  public boolean handle(
      PacketHandlerInterface handler, ChannelHandlerContext context, List<Object> output

  ) {
    return handler.handleForward(this, context, output);
  }

  @Override
  protected void deallocate() {
    if (this.payload != null) {
      this.payload.release();
      this.payload = null;
    }
  }

  @Override
  public ReferenceCounted touch(Object hint) {
    if (this.payload != null) {
      this.payload.touch(hint);
    }

    return this;
  }
}
