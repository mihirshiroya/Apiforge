package dev.apiforge.gateway;

import io.netty.channel.*;
import java.net.*;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.SpringApplication;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;

/** Isolated test process. Replace outbound connections with local fixtures only. */
public class WireHarness {
  public static void main(String[] args) {
    var app = new SpringApplication(Application.class);
    app.addInitializers(
        ctx ->
            ctx.addBeanFactoryPostProcessor(
                factory -> {
                  ((BeanDefinitionRegistry) factory).removeBeanDefinition("publicOnly");
                  HttpClientCustomizer fixtures =
                      client ->
                          client
                              .followRedirect(false)
                              .doOnChannelInit(
                                  (observer, channel, remote) ->
                                      channel
                                          .pipeline()
                                          .addFirst(
                                              new ChannelOutboundHandlerAdapter() {
                                                @Override
                                                public void connect(
                                                    ChannelHandlerContext context,
                                                    SocketAddress address,
                                                    SocketAddress local,
                                                    ChannelPromise promise)
                                                    throws Exception {
                                                  int port =
                                                      ((InetSocketAddress) address).getPort();
                                                  if (!java.util.Arrays.asList(args)
                                                      .contains(String.valueOf(port))) {
                                                    promise.setFailure(
                                                        new ConnectException("No fixture"));
                                                    context.close();
                                                    return;
                                                  }
                                                  super.connect(
                                                      context,
                                                      new InetSocketAddress("127.0.0.1", port),
                                                      local,
                                                      promise);
                                                }
                                              }));
                  factory.registerSingleton("publicOnly", fixtures);
                }));
    app.run();
  }
}
