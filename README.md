# Souhi Transport for WaterdogPE

`transport-wd` is the WaterdogPE half of the shared TCP transport used with
`transport-pm` on PocketMine-MP 5. It keeps Netty event loops non-blocking,
preserves Bedrock batch ordering, and authenticates every downstream
connection before login data is accepted.

## Architecture

```mermaid
flowchart LR
    C[Bedrock client] --> W[WaterdogPE]
    W --> E[Netty downstream event loop]
    E <-->|Length framed Transport v2| P[PocketMine Transport]
    P --> S[PocketMine NetworkSession]
```

```mermaid
sequenceDiagram
    participant W as WaterdogPE
    participant E as Netty event loop
    participant P as PocketMine
    W->>E: TCP connect
    E->>P: HandshakePacket
    P->>E: HandshakeResponsePacket
    E->>P: Encrypted LoginPacket
    W->>P: Encrypted ForwardPacket(batch)
    P->>W: Encrypted ForwardPacket(batch)
```

Each connection uses one Netty event loop. The pipeline is deliberately
ordered so framing and Transport encryption happen before the Bedrock batch
codec:

```text
LengthFieldDecoder
LengthFieldPrepender
ProxyPacketCodec
ProxyFrameCodec
Transport compression codec
Bedrock batch decoder/encoder
Bedrock packet codec
ClientConnection
```

No player-specific blocking thread is created. Compression remains inside the
Netty pipeline, and channel backpressure is handled by Netty's write queue.
The shared frame limit is 2 MiB; PocketMine also caps the decompressed Bedrock
batch at 2 MiB and the batch at 100 packets.

## Transport v2 protocol

| ID | Packet | Direction | Payload |
|---:|---|---|---|
| `0x01` | `LoginPacket` | WaterdogPE -> PocketMine | big-endian IP length, UTF-8 IP, big-endian port |
| `0x02` | `DisconnectPacket` | both | UTF-8 reason |
| `0x03` | `ForwardPacket` | both | one compressed Bedrock batch |
| `0x04` | `HandshakePacket` | WaterdogPE -> PocketMine | version, capabilities, 16-byte nonce, HMAC-SHA-256 proof |
| `0x05` | `LatencyPacket` | both | little-endian timestamp and latency fields |
| `0x08` | `HandshakeResponsePacket` | PocketMine -> WaterdogPE | version, capabilities, both nonces, HMAC-SHA-256 proof |

The handshake authenticates both peers with the configured shared secret.
HKDF-SHA-256 derives separate client-to-server and server-to-client keys once;
ChaCha20-Poly1305 then authenticates every frame with a monotonic sequence and
direction-bound AAD. Reordered, replayed, truncated, or modified frames are
rejected and close only the affected channel.

There is one latency packet, not separate ping/pong classes:

```mermaid
sequenceDiagram
    participant P as PocketMine
    participant W as WaterdogPE
    P->>W: LatencyPacket(timestamp, upstream=-1)
    W->>W: Read player -> proxy ping
    W->>P: LatencyPacket(timestamp, upstream)
    P->>P: Measure proxy -> PocketMine and update NetworkSession ping
```

## Compression

`ForwardPacket` carries the Bedrock batch's compression header and bytes.
Use Zlib (`0x00`) or no compression (`0xff`) for the widest compatibility.
Enable `use-zstd` only if all configured Transport backends can receive
Zstandard (`0xfe`). The proxy also accepts Zstandard responses from Transport-DF
when this option is enabled. The native window and decoded batch are limited
to 2 MiB. The proxy discards the private compressed bytes after decoding
and lets the client connection select its normal Bedrock compression.

## Configuration

```yaml
secret-key: ""
use-zstd: false
zstd-level: -1
connect-timeout-ms: 5000
connect-retries: 3
connect-retry-delay-ms: 1000
max-upstream-packets: 750
max-frame-bytes: 2097152
tcp-no-delay: true
```

An empty key or `change-me` is replaced with a generated 256-bit key. Copy the
same value to the PocketMine plugin configuration. Configure the downstream
server with `type: tcp`.

## Build and tests

Run the same build as CI and release jobs with PowerShell. It verifies the
[Souhi WaterdogPE release](https://github.com/souhiac/WaterdogPE/releases/tag/v2.0.4-souhi.4)
against its pinned SHA-256, installs it in the local Maven repository and
selects it as the provided host during compilation and tests.

```powershell
.\scripts\build.ps1
```

The shaded plugin is written to `target/Transport.jar`. Transport 1.0.4 uses the player's Waterdog catalogue for the
packet-limit disconnect message and requires WaterdogPE 2.0.4-souhi.4 or a compatible later fork build.
After the first verified build you can run `./mvnw -o test` with the installed host artifact.

### Measure outbound Transport frames

Run the optional workload on JDK 21 from the repository root.

```powershell
.\mvnw.cmd "-Dtest=TransportLoad" "-DargLine=-Xms512m -Xmx512m -XX:ActiveProcessorCount=6" test
```

Each round encodes one forward packet on each of 150 established embedded
channels on one thread. The workload checks frame size and buffer ownership.
It reports thread allocations per frame and elapsed time per round after
warm-up. It excludes compression, sockets, the anticheat and game servers.
See the [measurement notes](docs/ARCHITECTURE_AUDIT.md#outbound-frame-allocations).

## Releases

The `Transport.jar` artifact is built and attached automatically when a `v*` tag is pushed.
Changing the Maven project version in `pom.xml` on `master` also creates the matching tag and
GitHub release automatically. Ordinary commits without a version change only run the build workflow.

## Remaining integration work

The unit tests cover wire formats, directional encryption, handshake/login,
latency, sequence checks, and pipeline behavior. A live WaterdogPE-to-PMMP
connection test remains useful for validating the exact host runtime APIs and
compression capabilities; it is intentionally not simulated by the unit
suite.
