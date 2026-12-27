package dev.apiforge.gateway;

import dev.apiforge.common.Addresses;
import io.netty.channel.*;
import java.net.*;
import java.util.UUID;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.server.WebFilter;

@Configuration
class Transport {
  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE + 1)
  org.springframework.web.cors.reactive.CorsWebFilter cors(Routes routes) {
    return new org.springframework.web.cors.reactive.CorsWebFilter(routes::cors);
  }

  @Bean
  HttpClientCustomizer publicOnly() {
    return client ->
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
                                if (!(address instanceof InetSocketAddress socket)
                                    || socket.isUnresolved()
                                    || !Addresses.allowed(socket.getAddress())) {
                                  promise.setFailure(
                                      new ConnectException("Upstream address denied"));
                                  context.close();
                                  return;
                                }
                                super.connect(context, address, local, promise);
                              }
                            }));
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  WebFilter requestId() {
    return (exchange, chain) -> {
      String id = UUID.randomUUID().toString();
      exchange.getResponse().getHeaders().set("X-Request-ID", id);
      return chain.filter(
          exchange
              .mutate()
              .request(req -> req.headers(headers -> headers.set("X-Request-ID", id)))
              .build());
    };
  }
}
