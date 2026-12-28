package souhi.proxytransport.security;

import io.netty.buffer.ByteBuf;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class TransportCipher {
  private static final byte FRAME_MAGIC = 0x7e;
  private static final int HEADER_BYTES = 2 + Long.BYTES;
  private static final int TAG_BYTES = 16;
  private static final byte[] FRAME_AAD = "Transport/frame/v2".getBytes(StandardCharsets.UTF_8);
  private static final byte[] CLIENT_PREFIX = "TRC2".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] SERVER_PREFIX = "TRS2".getBytes(StandardCharsets.US_ASCII);

  private final SecretKeySpec key;
  private final int direction;

  public TransportCipher(byte[] key, int direction) {
    this.key = new SecretKeySpec(key, "ChaCha20");
    this.direction = direction;
  }

  public byte[] encrypt(byte[] plaintext, long sequence) {
    return this.encrypt(plaintext, 0, plaintext.length, sequence);
  }

  byte[] encrypt(byte[] plaintext, int offset, int length, long sequence) {
    try {
      byte[] sequenceBytes = this.sequenceBytes(sequence);
      Cipher cipher = this.createCipher(Cipher.ENCRYPT_MODE, this.nonce(sequenceBytes));
      cipher.updateAAD(this.aad(sequenceBytes));
      byte[] frame = new byte[HEADER_BYTES + cipher.getOutputSize(length)];
      frame[0] = FRAME_MAGIC;
      frame[1] = (byte) this.direction;
      System.arraycopy(sequenceBytes, 0, frame, 2, Long.BYTES);
      int written = cipher.doFinal(plaintext, offset, length, frame, HEADER_BYTES);
      if (written != frame.length - HEADER_BYTES) {
        throw new IllegalStateException("Unexpected Transport ciphertext length");
      }
      return frame;
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Unable to encrypt Transport frame", exception);
    }
  }

  public byte[] decrypt(ByteBuf frame, long expectedSequence) {
    if (frame.readableBytes() < HEADER_BYTES + TAG_BYTES
        || frame.readUnsignedByte() != (FRAME_MAGIC & 0xff)
        || frame.readUnsignedByte() != this.direction) {
      throw new IllegalArgumentException("Invalid encrypted Transport frame");
    }

    long sequence = frame.readLong();

    if (sequence != expectedSequence) {
      throw new IllegalArgumentException("Unexpected Transport frame sequence");
    }

    byte[] ciphertext = new byte[frame.readableBytes()];
    frame.readBytes(ciphertext);
    byte[] sequenceBytes = this.sequenceBytes(sequence);
    try {
      Cipher cipher = this.createCipher(Cipher.DECRYPT_MODE, this.nonce(sequenceBytes));
      cipher.updateAAD(this.aad(sequenceBytes));
      return cipher.doFinal(ciphertext);
    } catch (GeneralSecurityException exception) {
      throw new IllegalArgumentException("Transport frame authentication failed", exception);
    }
  }

  private Cipher createCipher(int mode, byte[] nonce) throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
    cipher.init(mode, this.key, new IvParameterSpec(nonce));
    return cipher;
  }

  private byte[] aad(byte[] sequenceBytes) {
    return this.concat(FRAME_AAD, new byte[] {(byte) this.direction}, sequenceBytes);
  }

  private byte[] nonce(byte[] sequenceBytes) {
    return this.concat(
        this.direction == EncryptionContext.CLIENT_TO_SERVER ? CLIENT_PREFIX : SERVER_PREFIX,
        sequenceBytes);
  }

  private byte[] sequenceBytes(long sequence) {
    return ByteBuffer.allocate(8).putLong(sequence).array();
  }

  private byte[] concat(byte[]... values) {
    int length = 0;

    for (byte[] value : values) length += value.length;
    byte[] result = new byte[length];
    int offset = 0;

    for (byte[] value : values) {
      System.arraycopy(value, 0, result, offset, value.length);
      offset += value.length;
    }

    return result;
  }
}
