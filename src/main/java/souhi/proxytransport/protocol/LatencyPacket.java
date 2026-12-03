package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public final class LatencyPacket implements ProxyPacket {
    private int upstream;
    private int downstream;

    @Override
    public int pid() {
        return ProxyProtocolInfo.LATENCY_PACKET;
    }

    @Override
    public void encodePayload(ByteBuf out) {
        out.writeIntLE(this.upstream);
        out.writeIntLE(this.downstream);
    }

    @Override
    public void decodePayload(ByteBuf in) {
        this.upstream = in.readIntLE();
        this.downstream = in.readIntLE();
    }
}
