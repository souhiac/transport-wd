package souhi.proxytransport.compression;

import com.github.luben.zstd.RecyclingBufferPool;
import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdInputStreamNoFinalizer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.CompositeByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.nio.ByteBuffer;
import lombok.Getter;
import lombok.Setter;
import org.cloudburstmc.protocol.bedrock.data.CompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.BatchCompression;

@Getter
@Setter
public final class ZstdCompression implements BatchCompression {
  private static final int MAX_WINDOW_LOG = 21;
  private static final int MAX_BATCH_BYTES = 1 << MAX_WINDOW_LOG;
  private static final int READ_SIZE = 8192;

  private int level;

  public ZstdCompression() {
    this(-1);
  }

  public ZstdCompression(int level) {
    this.level = level;
  }

  @Override
  public ByteBuf encode(ChannelHandlerContext ctx, ByteBuf msg) {
    ByteBuf direct;

    if (!msg.isDirect() || msg instanceof CompositeByteBuf) {
      direct = ctx.alloc().ioBuffer(msg.readableBytes());
      direct.writeBytes(msg, msg.readerIndex(), msg.readableBytes());
    } else {
      direct = msg;
    }

    ByteBuf output = ctx.alloc().directBuffer();
    try {
      int uncompressedLength = direct.readableBytes();
      int maxLength = (int) Zstd.compressBound(uncompressedLength);

      output.ensureWritable(maxLength);

      long compressedResult;

      if (direct.hasMemoryAddress() && output.hasMemoryAddress()) {
        compressedResult =
            Zstd.compressUnsafe(
                output.memoryAddress(),
                maxLength,
                direct.memoryAddress() + direct.readerIndex(),
                uncompressedLength,
                this.level);
      } else {
        ByteBuffer sourceNio = direct.nioBuffer(direct.readerIndex(), uncompressedLength);
        ByteBuffer targetNio = output.nioBuffer(0, maxLength);
        compressedResult = Zstd.compress(targetNio, sourceNio, this.level);
      }

      if (Zstd.isError(compressedResult)) {
        throw new IllegalStateException(
            "Zstd compression failed: " + Zstd.getErrorName(compressedResult));
      }

      output.writerIndex((int) compressedResult);
      return output.retain();
    } finally {
      ReferenceCountUtil.release(output);

      if (direct != msg) {
        ReferenceCountUtil.release(direct);
      }
    }
  }

  @Override
  public ByteBuf decode(ChannelHandlerContext ctx, ByteBuf msg) throws IOException {
    // Dragonfly can omit the content size. Bound both the native window and the full batch.
    ByteBuf output = ctx.alloc().heapBuffer(READ_SIZE, MAX_BATCH_BYTES);
    try {
      try (ZstdInputStreamNoFinalizer input =
          new ZstdInputStreamNoFinalizer(
              new ByteBufInputStream(msg.slice()), RecyclingBufferPool.INSTANCE)) {
        input.setLongMax(MAX_WINDOW_LOG);
        while (output.maxWritableBytes() > 0) {
          int length = Math.min(READ_SIZE, output.maxWritableBytes());
          if (output.writeBytes(input, length) < 0) {
            break;
          }
        }
        if (!output.isReadable()) {
          throw new IOException("Empty Zstandard batch");
        }
        if (output.maxWritableBytes() == 0 && input.read() != -1) {
          throw new IOException("Zstandard batch exceeds " + MAX_BATCH_BYTES + " bytes");
        }
      }
      return output.retain();
    } finally {
      output.release();
    }
  }

  @Override
  public CompressionAlgorithm getAlgorithm() {
    return ProxyTransportAlgorithm.ZSTD;
  }
}
