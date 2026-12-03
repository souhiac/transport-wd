# SouhiTransport-WDPE

Extension de transport TCP haute performance pour **WaterdogPE 2.x** conçue pour fonctionner avec **SouhiTransport-PM** (PocketMine-MP 5).

## Fonctionnalités

- **Authentification TCP (`HandshakePacket`)** : Génère automatiquement une clé secrète 256 bits (`secret-key`) au premier démarrage dans `plugins/proxytransport/config.yml` et authentifie chaque session TCP auprès des serveurs PMMP.
- **Transmission IP/Port réel (`LoginPacket`)** : Transmet l'adresse IP et le port réels du joueur dès l'ouverture de la socket TCP.
- **Compression rapide (`ForwardPacket`)** : Supporte `Zstd` (`0xFE`), `Zlib` (`0x00`) et `None` (`0xFF`), avec conversion automatique si le client Bedrock amont utilise `Snappy`.
- **Synchronisation native de latence (`PingPacket` / `PongPacket`)** : Répond aux pings périodiques de PMMP en renvoyant le timestamp exact et la latence `Joueur <-> Proxy` (`upstreamLatency`) afin d'alimenter `LatencyData` et `NetworkSession::getPing()`.
- **Faible latence** : Active `TCP_NODELAY` sur toutes les connexions TCP aval.

## Configuration

1. Placez `target/ProxyTransport.jar` dans `plugins/` sur WaterdogPE et démarrez le proxy une première fois.
2. Récupérez la valeur `secret-key` générée automatiquement dans `plugins/proxytransport/config.yml` et copiez-la dans `plugin_data/ProxyTransport/config.yml` sur vos serveurs PocketMine-MP.
3. Dans le `config.yml` principal de WaterdogPE, déclarez vos serveurs aval avec `type: tcp` :

```yaml
servers:
  lobby:
    address: 127.0.0.1:19132
    public_address: play.example.com:19132
    type: tcp
```

## Compilation

```bash
./mvnw clean test package
```

Le JAR prêt à l'emploi est généré dans `target/ProxyTransport.jar`.
