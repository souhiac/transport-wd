package souhi.proxytransport.protocol;

import io.netty.buffer.ByteBuf;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.charset.StandardCharsets;

@Data
@NoArgsConstructor
@AllArgsConstructor
public final class LoginPacket implements ProxyPacket {
    private String ip = "";
    private int port;

    @Override
    public int pid() {
        return ProxyProtocolInfo.LOGIN_PACKET;
    }

    @Override
    public void encodePayload(ByteBuf out) {
        byte[] ipBytes = this.ip.getBytes(StandardCharsets.UTF_8);
        out.writeShort(ipBytes.length);
        out.writeBytes(ipBytes);
        out.writeShort(this.port & 0xFFFF);
    }

    @Override
    public void decodePayload(ByteBuf in) {
        int ipLength = in.readUnsignedShort();
        if (ipLength > in.readableBytes() - 2) {
            throw new IllegalArgumentException("Invalid LoginPacket IP length: " + ipLength);
        }
        byte[] ipBytes = new byte[ipLength];
        in.readBytes(ipBytes);
        this.ip = new String(ipBytes, StandardCharsets.UTF_8);
        this.port = in.readUnsignedShort();
    }
}
