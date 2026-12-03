package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import org.cloudburstmc.protocol.common.util.VarInts;
import souhi.proxytransport.handler.PacketHandlerInterface;

public interface ProxyPacket {

  int pid();

  ProxyPacket copy();

  void encodePayload(ByteBuf out);

  void decodePayload(ByteBuf in);

  boolean handle(
      PacketHandlerInterface handler, ChannelHandlerContext context, List<Object> output);

  default void encode(ByteBuf out) {
    VarInts.writeUnsignedInt(out, this.pid());
    this.encodePayload(out);
  }

  default void decode(ByteBuf in) {
    int actualPid = VarInts.readUnsignedInt(in);

    if (actualPid != this.pid()) {
      throw new IllegalArgumentException("Expected packet ID " + this.pid() + ", got " + actualPid);
    }

    this.decodePayload(in);
  }
}
