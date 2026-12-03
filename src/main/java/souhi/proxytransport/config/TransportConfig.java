package souhi.proxytransport.config;

import dev.waterdog.waterdogpe.utils.config.Configuration;
import dev.waterdog.waterdogpe.utils.config.YamlConfig;
import lombok.Getter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Getter
public final class TransportConfig {
    private static final int SECRET_KEY_BYTES = 32; // 256-bit secret key (64 hex chars)
    private static final Pattern SECRET_KEY_LINE_PATTERN = Pattern.compile("(?m)^(\\s*secret-key\\s*:\\s*).*$");

    private final String secretKey;
    private final boolean generatedNewKey;
    private final boolean useZstd;
    private final int zstdLevel;
    private final int connectTimeoutMs;
    private final int maxUpstreamPackets;

    private TransportConfig(
            String secretKey,
            boolean generatedNewKey,
            boolean useZstd,
            int zstdLevel,
            int connectTimeoutMs,
            int maxUpstreamPackets
    ) {
        this.secretKey = secretKey;
        this.generatedNewKey = generatedNewKey;
        this.useZstd = useZstd;
        this.zstdLevel = zstdLevel;
        this.connectTimeoutMs = connectTimeoutMs;
        this.maxUpstreamPackets = maxUpstreamPackets;
    }

    public static TransportConfig load(File configFile) {
        Configuration yamlConfig = new YamlConfig(configFile);
        return load(configFile, yamlConfig);
    }

    public static TransportConfig load(File configFile, Configuration config) {
        String configuredKey = config.getString("secret-key", "");
        boolean generated = false;

        if (configuredKey == null || configuredKey.isBlank() || "change-me".equals(configuredKey.trim())) {
            configuredKey = generateSecureSecretKey();
            generated = true;
            persistSecretKey(configFile, config, configuredKey);
        }

        boolean useZstd = config.getBoolean("use-zstd", true);
        int zstdLevel = config.getInt("zstd-level", -1);
        int connectTimeoutMs = Math.max(500, config.getInt("connect-timeout-ms", 5000));
        int maxUpstreamPackets = Math.max(0, config.getInt("max-upstream-packets", 750));

        return new TransportConfig(
                configuredKey,
                generated,
                useZstd,
                zstdLevel,
                connectTimeoutMs,
                maxUpstreamPackets
        );
    }

    public static String generateSecureSecretKey() {
        byte[] bytes = new byte[SECRET_KEY_BYTES];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static void persistSecretKey(File configFile, Configuration config, String newKey) {
        config.setString("secret-key", newKey);

        if (configFile != null && configFile.exists()) {
            try {
                String content = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
                Matcher matcher = SECRET_KEY_LINE_PATTERN.matcher(content);
                if (matcher.find()) {
                    String updated = matcher.replaceFirst("$1\"" + Matcher.quoteReplacement(newKey) + "\"");
                    Files.writeString(configFile.toPath(), updated, StandardCharsets.UTF_8);
                    return;
                }
            } catch (IOException ignored) {
                // Fall back to YamlConfig.save() below
            }
        }

        config.save();
    }
}
