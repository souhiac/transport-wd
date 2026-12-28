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
* Outbound handlers execute in reverse pipeline order. The login filter now
  removes bootstrap packets before the batch encoder concatenates packet
  buffers. Previously the packet list could exclude a bootstrap packet while
  the encoded bytes still included it. Ordinary gameplay batches keep their
  existing packet list and encoded data.

## Outbound frame allocations

The sender encodes into pooled heap storage, passes its readable range to the
cipher and writes the result directly into the final frame after the header.
The receive path reads each packet identifier once. Transport v2 keeps its
original wire format. A regression vector checks compatibility with 1.0.3.

Median allocated bytes per outbound frame across four alternating runs per
revision on Corretto 21, with a fixed 512 MiB heap and six processors visible
to the JVM. The [workload](../README.md#measure-outbound-transport-frames)
uses 150 embedded channels and a direct input buffer with a nonzero reader index.

| Payload | Frames per run | 1.0.3 (`eb0d547`) | Updated encoder | Reduction |
| --- | ---: | ---: | ---: | ---: |
| 128 bytes | 90,000 | 6,592 B | 6,161 B | 6.5% |
| 4 KiB | 90,000 | 18,239 B | 9,911 B | 45.7% |
| 32 KiB | 24,000 | 104,254 B | 38,583 B | 63.0% |

These are temporary Java allocations measured on the calling thread. They
exclude native memory. End-to-end latency and the capacity of a running proxy
require separate measurements under live load.

## PocketMine comparison

The Java packet classes mirror the PHP packet IDs, fixed-width fields, single
`LatencyPacket`, and directional encryption context. PocketMine owns the
main-thread `NetworkSession`; WaterdogPE owns the Netty channel and Bedrock
player connection. This difference is intentional: Netty's channel pipeline
is the Java event loop equivalent of the PHP transport thread.

## Remaining verification

`./mvnw.cmd -q test` and `./mvnw.cmd -q clean package` pass. A live proxy to
PocketMine integration run remains necessary to validate the host WaterdogPE
runtime and optional Zstandard path.
