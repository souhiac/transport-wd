package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.cloudburstmc.protocol.common.util.VarInts;

import java.nio.charset.StandardCharsets;

@Data
@NoArgsConstructor
@AllArgsConstructor
public final class HandshakePacket implements ProxyPacket {
    private String key = "";

    @Override
    public int pid() {
        return ProxyProtocolInfo.HANDSHAKE_PACKET;
    }

    @Override
    public void encodePayload(ByteBuf out) {
        byte[] bytes = this.key.getBytes(StandardCharsets.UTF_8);
        VarInts.writeUnsignedInt(out, bytes.length);
        out.writeBytes(bytes);
    }

    @Override
    public void decodePayload(ByteBuf in) {
        int length = VarInts.readUnsignedInt(in);
        if (length < 0 || length > in.readableBytes()) {
            throw new IllegalArgumentException("Invalid HandshakePacket key length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readBytes(bytes);
        this.key = new String(bytes, StandardCharsets.UTF_8);
    }
}
