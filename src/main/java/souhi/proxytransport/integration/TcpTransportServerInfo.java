package souhi.proxytransport.integration;

import dev.waterdog.waterdogpe.network.connection.client.ClientConnection;
import dev.waterdog.waterdogpe.network.serverinfo.ServerInfo;
import dev.waterdog.waterdogpe.network.serverinfo.ServerInfoType;
import dev.waterdog.waterdogpe.player.ProxiedPlayer;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.epoll.Epoll;
import io.netty.channel.epoll.EpollEventLoopGroup;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.Promise;
import java.net.InetSocketAddress;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import souhi.proxytransport.ProxyTransport;
import souhi.proxytransport.config.TransportConfig;
import souhi.proxytransport.impl.TransportChannelInitializer;

public class TcpTransportServerInfo extends ServerInfo {
  public static final int AVAILABLE_CPU = Runtime.getRuntime().availableProcessors();
  public static final ThreadFactory DOWNSTREAM_THREAD_FACTORY =
      createNamedThreadFactory("TCP-Downstream-");
  public static final EventLoopGroup DOWNSTREAM_LOOP_GROUP =
      Epoll.isAvailable()
          ? new EpollEventLoopGroup(AVAILABLE_CPU, DOWNSTREAM_THREAD_FACTORY)
          : new NioEventLoopGroup(AVAILABLE_CPU, DOWNSTREAM_THREAD_FACTORY);

  public static final String TYPE_IDENT = "tcp";
  public static final ServerInfoType TYPE =
      ServerInfoType.builder()
          .identifier(TYPE_IDENT)
          .serverInfoFactory(TcpTransportServerInfo::new)
          .register();

  public TcpTransportServerInfo(
      String serverName, InetSocketAddress address, InetSocketAddress publicAddress

  ) {
    super(serverName, address, publicAddress);
  }

  @Override
  public ServerInfoType getServerType() {
    return TYPE;
  }

  @Override
  public Future<ClientConnection> createConnection(ProxiedPlayer proxiedPlayer) {
    // The channel must share this loop: Waterdog installs its handlers when the promise completes,
    // and that has to happen before the backend's handshake reply is read.
    EventLoop eventLoop = DOWNSTREAM_LOOP_GROUP.next();
    Promise<ClientConnection> promise = eventLoop.newPromise();

    ProxyTransport plugin = ProxyTransport.getInstance();

    if (plugin == null || plugin.getTransportConfig() == null) {
      promise.tryFailure(new IllegalStateException("Transport plugin configuration is not loaded"));
      return promise;
    }

    TransportConfig config = plugin.getTransportConfig();

    connect(proxiedPlayer, promise, config, eventLoop, 0);

    return promise;
  }

  private void connect(
      ProxiedPlayer proxiedPlayer,
      Promise<ClientConnection> promise,
      TransportConfig config,
      EventLoop eventLoop,
      int attempt

  ) {
    new Bootstrap()
        .group(eventLoop)
        .channel(getProperSocketChannel())
        .option(ChannelOption.TCP_NODELAY, config.isTcpNoDelay())
        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, config.getConnectTimeoutMs())
        .handler(new TransportChannelInitializer(proxiedPlayer, this, promise, config))
        .localAddress(new InetSocketAddress("0.0.0.0", 0))
        .remoteAddress(this.getAddress())
        .connect()
        .addListener(
            (ChannelFuture future) -> {
              if (future.isSuccess()) {
                return;
              }

              future.channel().close();

              if (attempt >= config.getConnectRetries() || promise.isDone()) {
                promise.tryFailure(future.cause());
                return;
              }

              eventLoop.schedule(
                  () -> {
                    if (!promise.isDone()) {
                      connect(proxiedPlayer, promise, config, eventLoop, attempt + 1);
                    }
                  },
                  config.getConnectRetryDelayMs(),
                  TimeUnit.MILLISECONDS);
            });
  }

  public static Class<? extends SocketChannel> getProperSocketChannel() {
    return Epoll.isAvailable() ? EpollSocketChannel.class : NioSocketChannel.class;
  }

  public static void shutdownEventLoopGroup() {
    if (!DOWNSTREAM_LOOP_GROUP.isShuttingDown() && !DOWNSTREAM_LOOP_GROUP.isShutdown()) {
      DOWNSTREAM_LOOP_GROUP.shutdownGracefully();
    }
  }

  private static ThreadFactory createNamedThreadFactory(String prefix) {
    AtomicInteger counter = new AtomicInteger(1);
    return runnable -> {
      Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
      thread.setDaemon(true);
      return thread;
    };
  }
}
