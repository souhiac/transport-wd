package souhi.proxytransport;

import dev.waterdog.waterdogpe.plugin.Plugin;
import lombok.Getter;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.integration.TcpTransportServerInfo;

import java.io.File;

public final class ProxyTransport extends Plugin {

    @Getter
    private static ProxyTransport instance;

    @Getter
    private TransportConfig transportConfig;

    @Override
    public void onStartup() {
        instance = this;
        this.reloadTransportConfig();

        this.getLogger().info("Registered server transport type '{}'.", TcpTransportServerInfo.TYPE.getIdentifier());
    }

    @Override
    public void onEnable() {
        if (this.transportConfig == null) {
            this.reloadTransportConfig();
        }

        this.getLogger().info(
                "ProxyTransport enabled (compression={}, maxUpstreamPackets={}/s, connectTimeout={}ms).",
                this.transportConfig.isUseZstd() ? "zstd" : "zlib",
                this.transportConfig.getMaxUpstreamPackets(),
                this.transportConfig.getConnectTimeoutMs()
        );
    }

    @Override
    public void onDisable() {
        TcpTransportServerInfo.shutdownEventLoopGroup();
        this.getLogger().info("ProxyTransport disabled.");
    }

    public void reloadTransportConfig() {
        this.saveResource("config.yml");
        File configFile = new File(this.getDataFolder(), "config.yml");
        this.transportConfig = TransportConfig.load(configFile, this.getConfig());

        if (this.transportConfig.isGeneratedNewKey()) {
            this.getLogger().info(
                    "Generated a new 256-bit secret-key and saved it to {}. Copy this secret-key into your SouhiTransport-PM config.yml!",
                    configFile.getPath()
            );
        }
    }
}
