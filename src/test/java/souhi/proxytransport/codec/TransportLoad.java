package souhi.proxytransport.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.management.ThreadMXBean;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import souhi.proxytransport.protocol.ForwardPacket;
import souhi.proxytransport.security.EncryptionContext;
import souhi.proxytransport.security.TransportHandshake;

/** Opt in with -Dtest=TransportLoad. Measurements are diagnostic, never pass/fail thresholds. */
final class TransportLoad {
  private static final int CLIENTS = 150;
  private static final int PREFIX_BYTES = Integer.BYTES;
  private static final int FRAME_OVERHEAD = 1 + 2 + Long.BYTES + 16; // ID, magic, direction, sequence and tag.

  private final EmbeddedChannel[] channels = new EmbeddedChannel[CLIENTS];

  @Test
  void measureForwardEncoding() {
    if (!(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean threads)
        || !threads.isThreadAllocatedMemorySupported()) {
      throw new UnsupportedOperationException("Run the allocation benchmark with HotSpot");
    }
    if (!threads.isThreadAllocatedMemoryEnabled()) {
      threads.setThreadAllocatedMemoryEnabled(true);
    }

    try {
      for (int i = 0; i < CLIENTS; i++) {
        var handshake = new TransportHandshake("local-transport-benchmark");
        var context = new EncryptionContext(handshake);
        context.acceptServerResponse(handshake.createServerResponse(context.createClientHandshake()));
        this.channels[i] = new EmbeddedChannel(new ProxyPacketCodec(context));
      }

      this.measure(threads, 128, 600);
      this.measure(threads, 4096, 600);
      this.measure(threads, 32768, 160);
    } finally {
      for (EmbeddedChannel channel : this.channels) {
        if (channel != null) {
          channel.finishAndReleaseAll();
        }
      }
    }
  }

  private void measure(ThreadMXBean threads, int size, int rounds) {
    ByteBuf data = Unpooled.directBuffer(size + PREFIX_BYTES).writeInt(0).writeZero(size).skipBytes(PREFIX_BYTES);
    try {
      for (int i = 0; i < rounds / 2; i++) {
        this.writeRound(data);
      }

      long[] durations = new long[rounds];
      long bytes = threads.getCurrentThreadAllocatedBytes();
      for (int i = 0; i < rounds; i++) {
        long start = System.nanoTime();
        this.writeRound(data);
        durations[i] = System.nanoTime() - start;
      }
      bytes = threads.getCurrentThreadAllocatedBytes() - bytes;
      assertEquals(1, data.refCnt());
      assertEquals(PREFIX_BYTES, data.readerIndex());
      Arrays.sort(durations);
      int frames = rounds * CLIENTS;
      System.out.printf(
          Locale.ROOT,
          "payload=%d sessions=%d frames=%d B/frame=%.1f round_p50_us=%.1f round_p99_us=%.1f%n",
          size, CLIENTS, frames, (double) bytes / frames, durations[(rounds - 1) / 2] / 1000.0,
          durations[(int) Math.ceil(rounds * 0.99) - 1] / 1000.0);
    } finally {
      data.release();
    }
  }

  private void writeRound(ByteBuf data) {
    for (EmbeddedChannel channel : this.channels) {
      channel.writeOutbound(new ForwardPacket(data.retain()));
      ByteBuf wire = channel.readOutbound();
      try {
        assertEquals(data.readableBytes() + FRAME_OVERHEAD, wire.readableBytes());
      } finally {
        wire.release();
      }
    }
  }
}
