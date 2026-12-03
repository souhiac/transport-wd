package souhi.proxytransport.protocol;

import com.github.luben.zstd.Zstd;
import dev.waterdog.waterdogpe.network.connection.codec.initializer.ProxiedSessionInitializer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.junit.jupiter.api.Test;
import souhi.proxytransport.codec.ProxyFrameCodec;
import souhi.proxytransport.codec.ProxyPacketCodec;
import souhi.proxytransport.compression.ProxyTransportCompressionCodec;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ProxyProtocolTest {

    @Test
    void handshakePacketWireFormatMatchesPmmpCommonTypes() {
        ByteBuf buf = Unpooled.buffer();
        try {
            HandshakePacket out = new HandshakePacket("super-secret-123");
            out.encode(buf);

            // Expected PMMP format: VarInt(0x04) + VarInt(16) + UTF-8("super-secret-123")
            assertEquals(1 + 1 + 16, buf.readableBytes());
            assertEquals(0x04, buf.getByte(0));
            assertEquals(16, buf.getByte(1));

            HandshakePacket decoded = new HandshakePacket();
            decoded.decode(buf);
            assertEquals("super-secret-123", decoded.getKey());
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

    @Test
    void loginPacketWireFormatMatchesPmmpSerializer() {
        ByteBuf buf = Unpooled.buffer();
        try {
            LoginPacket out = new LoginPacket("203.0.113.42", 54321);
            out.encode(buf);

            // Expected PMMP format: VarInt(0x01) + UShortBE(12) + "203.0.113.42" + UShortBE(54321)
            assertEquals(1 + 2 + 12 + 2, buf.readableBytes());
            assertEquals(0x01, buf.getByte(0));
            assertEquals(12, buf.getUnsignedShort(1));
            assertEquals(54321, buf.getUnsignedShort(15));

            LoginPacket decoded = new LoginPacket();
            decoded.decode(buf);
            assertEquals("203.0.113.42", decoded.getIp());
            assertEquals(54321, decoded.getPort());
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

    @Test
    void pingPongAndLatencyLittleEndianWireFormatMatchesPmmp() {
        ByteBuf buf = Unpooled.buffer();
        try {
            long ts = 987_654_321_987L;
            PingPacket ping = new PingPacket(ts);
            ping.encode(buf);

            assertEquals(1 + 8, buf.readableBytes());
            assertEquals(0x05, buf.getByte(0));
            assertEquals(ts, buf.getLongLE(1));

            PingPacket decodedPing = new PingPacket();
            decodedPing.decode(buf);
            assertEquals(ts, decodedPing.getTimestamp());

            buf.clear();
            PongPacket pong = new PongPacket(ts, 47);
            pong.encode(buf);

            assertEquals(1 + 8 + 4, buf.readableBytes());
            assertEquals(0x06, buf.getByte(0));
            assertEquals(ts, buf.getLongLE(1));
            assertEquals(47, buf.getIntLE(9));

            PongPacket decodedPong = new PongPacket();
            decodedPong.decode(buf);
            assertEquals(ts, decodedPong.getTimestamp());
            assertEquals(47, decodedPong.getUpstreamLatency());

            buf.clear();
            LatencyPacket latency = new LatencyPacket(35, 2);
            latency.encode(buf);
            assertEquals(1 + 4 + 4, buf.readableBytes());
            assertEquals(0x07, buf.getByte(0));

            LatencyPacket decodedLatency = new LatencyPacket();
            decodedLatency.decode(buf);
            assertEquals(35, decodedLatency.getUpstream());
            assertEquals(2, decodedLatency.getDownstream());
        } finally {
            buf.release();
        }
    }

    @Test
    void fullPipelineHandshakePingPongForwardAndDisconnect() {
        AtomicReference<String> remoteDisconnect = new AtomicReference<>();
        AtomicBoolean pingRefreshed = new AtomicBoolean(false);

        EmbeddedChannel channel = new EmbeddedChannel(
                new LengthFieldBasedFrameDecoder(1024 * 1024, 0, 4, 0, 4),
                new LengthFieldPrepender(4),
                new ProxyPacketCodec(),
                new ProxyFrameCodec(
                        "test-secret-key",
                        ProxyFrameCodec.extractCleanIp(new InetSocketAddress("198.51.100.7", 19132)),
                        19132,
                        () -> 62L,
                        remoteDisconnect::set,
                        () -> pingRefreshed.set(true)
                ),
                new ProxyTransportCompressionCodec(
                        ProxiedSessionInitializer.SNAPPY_STRATEGY,
                        true,
                        true,
                        -1
                )
        );

        try {
            ByteBuf tcpOutboundStream = Unpooled.buffer();

            // 1. Verify HandshakePacket (frame #1) and LoginPacket (frame #2) were immediately emitted on channelActive
            ByteBuf frame1 = readNextTcpFrame(channel, tcpOutboundStream);
            try {
                HandshakePacket hs = new HandshakePacket();
                hs.decode(frame1);
                assertEquals("test-secret-key", hs.getKey());
                assertEquals(0, frame1.readableBytes());
            } finally {
                frame1.release();
            }

            ByteBuf frame2 = readNextTcpFrame(channel, tcpOutboundStream);
            try {
                LoginPacket login = new LoginPacket();
                login.decode(frame2);
                assertEquals("198.51.100.7", login.getIp());
                assertEquals(19132, login.getPort());
                assertEquals(0, frame2.readableBytes());
            } finally {
                frame2.release();
            }

            // 2. Simulate PMMP sending PingPacket(timestamp) -> Proxy must reply with PongPacket(timestamp, 62)
            ByteBuf inboundPingFrame = Unpooled.buffer();
            ByteBuf pingBody = Unpooled.buffer();
            new PingPacket(123_456_789L).encode(pingBody);
            inboundPingFrame.writeInt(pingBody.readableBytes());
            inboundPingFrame.writeBytes(pingBody);
            pingBody.release();

            assertFalse(channel.writeInbound(inboundPingFrame));
            assertTrue(pingRefreshed.get(), "Ping callback should be invoked");

            ByteBuf pongFrame = readNextTcpFrame(channel, tcpOutboundStream);
            try {
                PongPacket pong = new PongPacket();
                pong.decode(pongFrame);
                assertEquals(123_456_789L, pong.getTimestamp());
                assertEquals(62, pong.getUpstreamLatency());
                assertEquals(0, pongFrame.readableBytes());
            } finally {
                pongFrame.release();
            }

            // 3. Simulate Upstream Snappy batch -> re-encoded to Zstd (0xFE) inside ForwardPacket (0x03)
            byte[] sampleUncompressed = "Hello SouhiTransport Bedrock Batch Payload!".repeat(8).getBytes(StandardCharsets.UTF_8);
            ByteBuf uncompressedBuf = Unpooled.wrappedBuffer(sampleUncompressed);
            ByteBuf fakeSnappyCompressed = Unpooled.wrappedBuffer(new byte[]{0x01, 0x11, 0x22});
            BedrockBatchWrapper wrapper = BedrockBatchWrapper.newInstance(fakeSnappyCompressed, uncompressedBuf);
            wrapper.setAlgorithm(PacketCompressionAlgorithm.SNAPPY);

            assertTrue(channel.writeOutbound(wrapper));
            ByteBuf forwardFrame = readNextTcpFrame(channel, tcpOutboundStream);
            try {
                assertEquals(ProxyProtocolInfo.FORWARD_PACKET, forwardFrame.readByte());
                assertEquals(ProxyTransportCompressionCodec.ZSTD_HEADER, forwardFrame.readByte());

                byte[] compressedBytes = new byte[forwardFrame.readableBytes()];
                forwardFrame.readBytes(compressedBytes);
                byte[] decompressed = Zstd.decompress(compressedBytes, sampleUncompressed.length);
                assertArrayEquals(sampleUncompressed, decompressed);
            } finally {
                forwardFrame.release();
            }

            // 4. Simulate PMMP sending ForwardPacket (0x03) back to Proxy
            byte[] serverBatchBytes = new byte[]{0x00, 0x01, 0x02, 0x03, 0x04};
            ByteBuf inboundFwdBody = Unpooled.buffer();
            ForwardPacket serverFwd = new ForwardPacket(Unpooled.wrappedBuffer(serverBatchBytes));
            serverFwd.encode(inboundFwdBody);
            serverFwd.release();

            ByteBuf inboundFwdFrame = Unpooled.buffer();
            inboundFwdFrame.writeInt(inboundFwdBody.readableBytes());
            inboundFwdFrame.writeBytes(inboundFwdBody);
            inboundFwdBody.release();

            // Replace compression codec with prefixed=true ZLIB/NONE test or read from ProxyFrameCodec output:
            // Here inbound serverBatchBytes starts with 0xFF (NONE) to pass cleanly through prefixed CompressionCodec
            inboundFwdFrame.setByte(5, 0xFF);
            assertTrue(channel.writeInbound(inboundFwdFrame));
            BedrockBatchWrapper receivedBatch = channel.readInbound();
            assertNotNull(receivedBatch);
            try {
                assertEquals(PacketCompressionAlgorithm.NONE, receivedBatch.getAlgorithm());
                byte[] actualUncompressed = new byte[receivedBatch.getUncompressed().readableBytes()];
                receivedBatch.getUncompressed().readBytes(actualUncompressed);
                assertArrayEquals(new byte[]{0x01, 0x02, 0x03, 0x04}, actualUncompressed);
            } finally {
                receivedBatch.release();
            }

            // 5. Simulate PMMP sending DisconnectPacket("Invalid handshake key")
            ByteBuf disconnectBody = Unpooled.buffer();
            new DisconnectPacket("Invalid handshake key").encode(disconnectBody);
            ByteBuf inboundDisconnect = Unpooled.buffer();
            inboundDisconnect.writeInt(disconnectBody.readableBytes());
            inboundDisconnect.writeBytes(disconnectBody);
            disconnectBody.release();

            channel.writeInbound(inboundDisconnect);
            assertEquals("Invalid handshake key", remoteDisconnect.get());

            tcpOutboundStream.release();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static ByteBuf readNextTcpFrame(EmbeddedChannel channel, ByteBuf streamAccumulator) {
        ByteBuf chunk;
        while ((chunk = channel.readOutbound()) != null) {
            try {
                streamAccumulator.writeBytes(chunk);
            } finally {
                chunk.release();
            }
        }
        assertTrue(streamAccumulator.readableBytes() >= 4, "Expected at least 4-byte length prefix on TCP stream");
        int frameLength = streamAccumulator.readInt();
        assertTrue(streamAccumulator.readableBytes() >= frameLength, "Expected full frame payload on TCP stream");
        ByteBuf frame = streamAccumulator.readBytes(frameLength);
        streamAccumulator.discardReadBytes();
        return frame;
    }
}
