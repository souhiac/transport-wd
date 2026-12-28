package souhi.proxytransport.impl;

import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;

final class BlockClickFilter {
  private static final int CLICK_BLOCK = 0;
  private static final long WINDOW_NANOS = 100_000_000L;
  private static final double POSITION_TOLERANCE_SQUARED = 0.00001;

  private final LongSupplier clock;
  private final Predicate<BedrockPacketWrapper> removeDuplicate = wrapper -> {
    if (!this.isDuplicate(wrapper.getPacket())) {
      return false;
    }
    wrapper.release();
    return true;
  };

  private Vector3i block;
  private int face;
  private Vector3f player;
  private Vector3f click;
  private long lastClickNanos;

  BlockClickFilter(LongSupplier clock) {
    this.clock = clock;
  }

  boolean filter(BedrockBatchWrapper batch) {
    if (batch.getPackets().removeIf(this.removeDuplicate)) {
      batch.modify();
      return batch.getPackets().isEmpty();
    }
    return false;
  }

  boolean isDuplicate(BedrockPacket packet) {
    return packet instanceof InventoryTransactionPacket transaction
        && transaction.getTransactionType() == InventoryTransactionType.ITEM_USE
        && transaction.getActionType() == CLICK_BLOCK
        && this.checkClick(transaction);
  }

  private synchronized boolean checkClick(InventoryTransactionPacket packet) {
    if (packet.getBlockPosition() == null
        || packet.getPlayerPosition() == null
        || packet.getClickPosition() == null) {
      return false;
    }

    long now = this.clock.getAsLong();
    boolean duplicate =
        this.block != null
            && now - this.lastClickNanos < WINDOW_NANOS
            && this.face == packet.getBlockFace()
            && this.block.equals(packet.getBlockPosition())
            && this.player.distanceSquared(packet.getPlayerPosition()) < POSITION_TOLERANCE_SQUARED
            && this.click.distanceSquared(packet.getClickPosition()) < POSITION_TOLERANCE_SQUARED;

    // PocketMine refreshes the window even for duplicates while right-click is held.
    this.block = packet.getBlockPosition();
    this.face = packet.getBlockFace();
    this.player = packet.getPlayerPosition();
    this.click = packet.getClickPosition();
    this.lastClickNanos = now;
    return duplicate;
  }
}
