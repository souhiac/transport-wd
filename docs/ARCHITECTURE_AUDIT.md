# WaterdogPE Transport architecture audit

## Baseline

The plugin already followed the essential Netty shape: one shared downstream
event-loop group, a length-field frame codec, a Transport packet codec, a
Bedrock batch pipeline, and a `ClientConnection` handler. The main risks were
protocol drift and resource handling rather than a thread-per-player design.

## Findings and changes

* The Java frame decoder accepted 16 MiB while PocketMine accepted 65,535
  bytes. Both sides now use a shared 2 MiB limit (with Netty's four-byte
  length field accounted for in the decoder).
* Fixed-size packets could leave unread bytes after decoding. The packet codec
  now rejects trailing bytes for handshake, login, and latency packets while
  allowing the intentionally variable-length disconnect and forward packets.
* Decrypted temporary `ByteBuf` instances were released only on the success
  path. Decoding now releases them in `finally`, including malformed-input
  failures.
* The pipeline remains ordered as frame decoder/encoder, Transport packet and
  frame processing, compression, Bedrock batch codecs, and the connection
  handler. No blocking work or player-specific thread was introduced.

## PocketMine comparison

The Java packet classes mirror the PHP packet IDs, fixed-width fields, single
`LatencyPacket`, and directional encryption context. PocketMine owns the
main-thread `NetworkSession`; WaterdogPE owns the Netty channel and Bedrock
player connection. This difference is intentional: Netty's channel pipeline
is the Java event loop equivalent of the PHP transport thread.

## Remaining verification

`./mvnw.cmd -q test` and `./mvnw.cmd -q clean package` pass. A live proxy to
PocketMine integration run remains necessary to validate the host WaterdogPE
runtime and optional Zstandard path. No commit or push was performed.
