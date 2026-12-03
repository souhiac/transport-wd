package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public final class PingPacket implements ProxyPacket {
    private long timestamp;

    @Override
    public int pid() {
        return ProxyProtocolInfo.PING_PACKET;
    }

    @Override
    public void encodePayload(ByteBuf out) {
        out.writeLongLE(this.timestamp);
    }

    @Override
    public void decodePayload(ByteBuf in) {
        this.timestamp = in.readLongLE();
    }
}
