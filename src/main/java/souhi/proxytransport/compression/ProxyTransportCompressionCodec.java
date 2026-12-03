package souhi.proxytransport.compression;

import dev.waterdog.waterdogpe.network.connection.codec.compression.ProxiedCompressionCodec;
import dev.waterdog.waterdogpe.network.connection.codec.initializer.ProxiedSessionInitializer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.CompositeByteBuf;
import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.data.CompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.BatchCompression;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionStrategy;

public final class ProxyTransportCompressionCodec extends ProxiedCompressionCodec {
  public static final byte ZSTD_HEADER =
      (byte) 0xFE; // -2, matches CompressionAlgorithm::NONE->value - 1 in PMMP

  private final boolean preserveExistingPrefix;
  private final boolean useZstd;
  private final ZstdCompression zstdCompression;

  public ProxyTransportCompressionCodec(
      CompressionStrategy strategy, boolean prefixed, boolean useZstd, int zstdLevel

  ) {
    this(strategy, prefixed, prefixed, useZstd, zstdLevel);
  }

  public ProxyTransportCompressionCodec(
      CompressionStrategy strategy,
      boolean decodePrefixed,
      boolean preserveExistingPrefix,
      boolean useZstd,
      int zstdLevel

  ) {
    super(strategy, decodePrefixed);
    this.preserveExistingPrefix = preserveExistingPrefix;
    this.useZstd = useZstd;
    this.zstdCompression = new ZstdCompression(zstdLevel);
  }

  @Override
  protected void encode(ChannelHandlerContext ctx, BedrockBatchWrapper msg, List<Object> out)
      throws Exception {
    if (msg.getCompressed() == null && msg.getUncompressed() == null) {
      throw new IllegalStateException("Batch was not encoded before");
    }

    if (msg.getCompressed() != null && !msg.isModified() && isSupportedByPmmp(msg.getAlgorithm())) {
      if (!this.preserveExistingPrefix) {
        CompositeByteBuf buf = ctx.alloc().compositeDirectBuffer(2);
        buf.addComponent(
            true, ctx.alloc().ioBuffer(1).writeByte(this.getCompressionHeader(msg.getAlgorithm())));
        buf.addComponent(true, msg.getCompressed().retainedSlice());
        msg.setCompressed(buf, msg.getAlgorithm());
      }

      this.onPassedThrough(ctx, msg);
      out.add(msg.retain());
      return;
    }

    BatchCompression compression = this.getStrategy().getCompression(msg);

    if (!PacketCompressionAlgorithm.NONE.equals(compression.getAlgorithm())) {
      if (this.useZstd) {
        compression = this.zstdCompression;
      } else if (PacketCompressionAlgorithm.SNAPPY.equals(compression.getAlgorithm())) {
        compression = ProxiedSessionInitializer.ZLIB_RAW_STRATEGY.getDefaultCompression();
      }
    }

    ByteBuf compressed = compression.encode(ctx, msg.getUncompressed());
    try {
      ByteBuf outBuf = ctx.alloc().ioBuffer(1 + compressed.readableBytes());
      outBuf.writeByte(this.getCompressionHeader(compression.getAlgorithm()));
      outBuf.writeBytes(compressed);

      msg.setCompressed(outBuf, compression.getAlgorithm());
    } finally {
      compressed.release();
    }

    this.onCompressed(ctx, msg);
    out.add(msg.retain());
  }

  private boolean isSupportedByPmmp(CompressionAlgorithm algorithm) {
    if (algorithm == null) {
      return false;
    }

    if (PacketCompressionAlgorithm.NONE.equals(algorithm)
        || PacketCompressionAlgorithm.ZLIB.equals(algorithm)) {
      return true;
    }

    return this.useZstd && algorithm instanceof ProxyTransportAlgorithm;
  }

  @Override
  protected byte getCompressionHeader0(CompressionAlgorithm algorithm) {
    if (algorithm instanceof ProxyTransportAlgorithm) {
      return ZSTD_HEADER;
    }

    return super.getCompressionHeader0(algorithm);
  }

  @Override
  protected CompressionAlgorithm getCompressionAlgorithm0(byte header) {
    if (header == ZSTD_HEADER) {
      return ProxyTransportAlgorithm.ZSTD;
    }

    return super.getCompressionAlgorithm0(header);
  }
}
