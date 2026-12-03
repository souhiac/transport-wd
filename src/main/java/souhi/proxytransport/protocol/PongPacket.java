package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public final class PongPacket implements ProxyPacket {
    private long timestamp;
    private int upstreamLatency;

    @Override
    public int pid() {
        return ProxyProtocolInfo.PONG_PACKET;
    }

    @Override
    public void encodePayload(ByteBuf out) {
        out.writeLongLE(this.timestamp);
        out.writeIntLE(this.upstreamLatency);
    }

    @Override
    public void decodePayload(ByteBuf in) {
        this.timestamp = in.readLongLE();
        this.upstreamLatency = in.readIntLE();
    }
}
