package souhi.proxytransport.impl;

import static org.junit.jupiter.api.Assertions.*;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.junit.jupiter.api.Test;

final class BlockClickFilterTest {
  private long now;
  private final BlockClickFilter filter = new BlockClickFilter(() -> this.now);

  @Test
  void heldClickRefreshesWindowUntilAFullHundredMillisecondsOfSilence() {
    assertFalse(this.filter.isDuplicate(click()));
    for (int i = 0; i < 1000; i++) {
      this.now += 1_000_000;
      assertTrue(this.filter.isDuplicate(click()));
    }
    this.now += 100_000_000;
    assertFalse(this.filter.isDuplicate(click()));
  }

  @Test
  void keepsDistinctClicksAndUnrelatedTransactions() {
    InventoryTransactionPacket packet = click();
    assertFalse(this.filter.isDuplicate(packet));
    packet.setClickPosition(Vector3f.from(0.001f, 0, 0));
    assertTrue(this.filter.isDuplicate(packet));
    packet.setClickPosition(Vector3f.from(0.01f, 0, 0));
    assertFalse(this.filter.isDuplicate(packet));
    packet.setPlayerPosition(Vector3f.UNIT_X);
    assertFalse(this.filter.isDuplicate(packet));
    packet.setBlockPosition(Vector3i.UNIT_Y);
    assertFalse(this.filter.isDuplicate(packet));
    packet.setBlockFace(2);
    assertFalse(this.filter.isDuplicate(packet));
    packet.setActionType(1);
    assertFalse(this.filter.isDuplicate(packet));
    packet.setActionType(0);
    packet.setTransactionType(InventoryTransactionType.ITEM_USE_ON_ENTITY);
    assertFalse(this.filter.isDuplicate(packet));
    packet.setTransactionType(InventoryTransactionType.ITEM_USE);
    assertTrue(this.filter.isDuplicate(packet));
    assertFalse(new BlockClickFilter(() -> this.now).isDuplicate(packet));
  }

  @Test
  void removesOnlyDuplicatesBeforeCountingAndReleasesRemovedWrappers() {
    TextPacket text = new TextPacket();
    BedrockBatchWrapper mixed = BedrockBatchWrapper.create(0, click(), text, click());
    BedrockBatchWrapper repeated = BedrockBatchWrapper.create(0, click(), click());
    try {
      mixed.setModified(false);
      var removed = mixed.getPackets().get(2);
      assertFalse(this.filter.filter(mixed));
      assertTrue(mixed.isModified());
      assertEquals(0, removed.refCnt());
      assertEquals(2, mixed.getPackets().size());
      assertSame(text, mixed.getPackets().get(1).getPacket());
      assertTrue(this.filter.filter(repeated));
      assertTrue(repeated.getPackets().isEmpty());
    } finally {
      mixed.release();
      repeated.release();
    }
  }

  private static InventoryTransactionPacket click() {
    InventoryTransactionPacket packet = new InventoryTransactionPacket();
    packet.setTransactionType(InventoryTransactionType.ITEM_USE);
    packet.setActionType(0);
    packet.setBlockFace(1);
    packet.setBlockPosition(Vector3i.ZERO);
    packet.setPlayerPosition(Vector3f.ZERO);
    packet.setClickPosition(Vector3f.ZERO);
    return packet;
  }
}
