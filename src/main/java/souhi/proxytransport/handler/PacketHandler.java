package souhi.proxytransport.handler;

import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import souhi.proxytransport.protocol.DisconnectPacket;
import souhi.proxytransport.protocol.ForwardPacket;
import souhi.proxytransport.protocol.HandshakePacket;
import souhi.proxytransport.protocol.HandshakeResponsePacket;
import souhi.proxytransport.protocol.LatencyPacket;
import souhi.proxytransport.protocol.LoginPacket;

public abstract class PacketHandler implements PacketHandlerInterface {
  @Override
  public boolean handleLogin(LoginPacket packet, ChannelHandlerContext context) {
    return false;
  }

  @Override
  public boolean handleDisconnect(DisconnectPacket packet, ChannelHandlerContext context) {
    return false;
  }

  @Override
  public boolean handleForward(
      ForwardPacket packet, ChannelHandlerContext context, List<Object> output

  ) {
    return false;
  }

  @Override
  public boolean handleHandshake(HandshakePacket packet, ChannelHandlerContext context) {
    return false;
  }

  @Override
  public boolean handleHandshakeResponse(
      HandshakeResponsePacket packet, ChannelHandlerContext context

  ) {
    return false;
  }

  @Override
  public boolean handleLatency(LatencyPacket packet, ChannelHandlerContext context) {
    return false;
  }
}
