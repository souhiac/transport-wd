package souhi.proxytransport.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TransportConfigTest {

  @Test
  void autoGeneratesAndPersistsSecretKeyWhenEmpty(@TempDir Path tempDir) throws Exception {
    File configFile = tempDir.resolve("config.yml").toFile();
    String initialYaml =
        """
        # Important comment to preserve
        secret-key: ""
        use-zstd: true
        zstd-level: -1
        connect-timeout-ms: 4000
        connect-retries: 4
        connect-retry-delay-ms: 750
        max-upstream-packets: 600
        """;
    Files.writeString(configFile.toPath(), initialYaml, StandardCharsets.UTF_8);

    TransportConfig firstLoad = TransportConfig.load(configFile);
    assertTrue(firstLoad.isGeneratedNewKey(), "Should report that a new secret-key was generated");
    assertEquals(
        64, firstLoad.getSecretKey().length(), "Generated 256-bit hex key must be 64 hex chars");
    assertTrue(firstLoad.getSecretKey().matches("[0-9a-f]{64}"), "Key must be valid lowercase hex");
    assertTrue(firstLoad.isUseZstd());
    assertEquals(4000, firstLoad.getConnectTimeoutMs());
    assertEquals(4, firstLoad.getConnectRetries());
    assertEquals(750, firstLoad.getConnectRetryDelayMs());
    assertEquals(600, firstLoad.getMaxUpstreamPackets());

    String savedContent = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
    assertTrue(
        savedContent.contains("# Important comment to preserve"),
        "YAML comments should be preserved");
    assertTrue(savedContent.contains("secret-key: \"" + firstLoad.getSecretKey() + "\""));

    // Subsequent proxy restarts must reuse the persisted key without regenerating
    TransportConfig secondLoad = TransportConfig.load(configFile);
    assertFalse(secondLoad.isGeneratedNewKey(), "Should not regenerate key on subsequent startups");
    assertEquals(firstLoad.getSecretKey(), secondLoad.getSecretKey());
  }

  @Test
  void autoGeneratesWhenDefaultPlaceholderChangeMe(@TempDir Path tempDir) throws Exception {
    File configFile = tempDir.resolve("config.yml").toFile();
    Files.writeString(
        configFile.toPath(),
        "secret-key: \"change-me\"\nuse-zstd: false\n",
        StandardCharsets.UTF_8);

    TransportConfig config = TransportConfig.load(configFile);
    assertTrue(config.isGeneratedNewKey());
    assertNotEquals("change-me", config.getSecretKey());
    assertEquals(64, config.getSecretKey().length());
    assertFalse(config.isUseZstd());
  }

  @Test
  void keepsCustomSecretKeyUntouched(@TempDir Path tempDir) throws Exception {
    File configFile = tempDir.resolve("config.yml").toFile();
    Files.writeString(
        configFile.toPath(),
        "secret-key: \"my-custom-production-secret\"\n",
        StandardCharsets.UTF_8);

    TransportConfig config = TransportConfig.load(configFile);
    assertFalse(config.isGeneratedNewKey());
    assertEquals("my-custom-production-secret", config.getSecretKey());
  }
}
