package souhi.proxytransport.handler;

import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import souhi.proxytransport.protocol.DisconnectPacket;
import souhi.proxytransport.protocol.ForwardPacket;
import souhi.proxytransport.protocol.HandshakePacket;
import souhi.proxytransport.protocol.HandshakeResponsePacket;
import souhi.proxytransport.protocol.LatencyPacket;
import souhi.proxytransport.protocol.LoginPacket;

public interface PacketHandlerInterface {
  boolean handleLogin(LoginPacket packet, ChannelHandlerContext context);

  boolean handleDisconnect(DisconnectPacket packet, ChannelHandlerContext context);

  boolean handleForward(ForwardPacket packet, ChannelHandlerContext context, List<Object> output);

  boolean handleHandshake(HandshakePacket packet, ChannelHandlerContext context);

  boolean handleHandshakeResponse(HandshakeResponsePacket packet, ChannelHandlerContext context);

  boolean handleLatency(LatencyPacket packet, ChannelHandlerContext context);
}
