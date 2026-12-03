package souhi.proxytransport;

import dev.waterdog.waterdogpe.plugin.Plugin;
import java.io.File;
import lombok.Getter;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.integration.TcpTransportServerInfo;

public final class ProxyTransport extends Plugin {

  @Getter
  private static ProxyTransport instance;

  @Getter
  private TransportConfig transportConfig;

  @Override
  public void onStartup() {
    instance = this;
    this.reloadTransportConfig();

    this.getLogger()
        .info(
            "Registered server transport type '{}'.", TcpTransportServerInfo.TYPE.getIdentifier());
  }

  @Override
  public void onEnable() {
    if (this.transportConfig == null) {
      this.reloadTransportConfig();
    }

    this.getLogger()
        .info(
            "Transport enabled (compression={}, forwardedIp={}, maxUpstreamPackets={}/s,"
                + " maxFrameBytes={}, tcpNoDelay={}, connectTimeout={}ms, connectRetries={},"
                + " retryDelay={}ms).",
            this.transportConfig.isUseZstd() ? "zstd" : "zlib",
            this.transportConfig.getForwardedIp().isEmpty()
                ? "player-address"
                : this.transportConfig.getForwardedIp(),
            this.transportConfig.getMaxUpstreamPackets(),
            this.transportConfig.getMaxFrameBytes(),
            this.transportConfig.isTcpNoDelay(),
            this.transportConfig.getConnectTimeoutMs(),
            this.transportConfig.getConnectRetries(),
            this.transportConfig.getConnectRetryDelayMs());
  }

  @Override
  public void onDisable() {
    TcpTransportServerInfo.shutdownEventLoopGroup();
    this.getLogger().info("Transport disabled.");
  }

  public void reloadTransportConfig() {
    this.saveResource("config.yml");
    File configFile = new File(this.getDataFolder(), "config.yml");
    this.transportConfig = TransportConfig.load(configFile, this.getConfig());

    if (this.transportConfig.isGeneratedNewKey()) {
      this.getLogger()
          .info(
              "Generated a new 256-bit secret-key and saved it to {}. Copy this secret-key into"
                  + " your SouhiTransport-PM config.yml!",
              configFile.getPath());
    }
  }
}
