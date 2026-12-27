package dev.apiforge.gateway;

import com.github.benmanes.caffeine.cache.*;
import dev.apiforge.common.Grant;
import java.time.*;
import java.util.*;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
class Limits implements GlobalFilter, Ordered {
  final ReactiveStringRedisTemplate redis;
  static final RedisScript<String> LIMIT =
      RedisScript.of(new ClassPathResource("limit.lua"), String.class);
  static final RedisScript<Long> REFUND =
      RedisScript.of(
          "if tonumber(redis.call('get',KEYS[1]) or '0')>0 then return redis.call('decr',KEYS[1]) end return 0",
          Long.class);
  final Cache<String, Boolean> fallback =
      Caffeine.newBuilder().maximumSize(50000).expireAfterWrite(Duration.ofSeconds(1)).build();

  Limits(ReactiveStringRedisTemplate redis) {
    this.redis = redis;
  }

  public int getOrder() {
    return -90;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Grant g = exchange.getRequiredAttribute("grant");
    String sub = "{" + g.tenant() + ":" + g.subscription() + "}";
    String usage = Grant.usage(g.tenant(), g.subscription());
    long reset =
        YearMonth.now(ZoneOffset.UTC)
            .plusMonths(1)
            .atDay(1)
            .atStartOfDay(ZoneOffset.UTC)
            .toEpochSecond();
    var headers = exchange.getResponse().getHeaders();
    int rate = g.rate() > 0 ? g.rate() : 10;
    int burst = g.burst() > 0 ? g.burst() : 20;
    long quota = g.quota() > 0 ? g.quota() : 10000;
    var args = List.of("" + rate, "" + burst, "" + quota, "" + g.soft(), "" + reset);
    return redis
        .execute(LIMIT, List.of("rl:" + sub, usage), args)
        .single()
        .onErrorResume(
            e -> {
              headers.set("X-RateLimit-Mode", "degraded");
              if (fallback.asMap().putIfAbsent(sub, true) != null) return Mono.just("0:0:1");
              return Mono.just("0:0:0");
            })
        .flatMap(
            result -> {
              var parts = result.split(":");
              headers.set("X-RateLimit-Limit", "" + rate);
              headers.set("X-RateLimit-Remaining", parts[0]);
              headers.set("X-Quota-Remaining", "" + Math.max(0, quota - Long.parseLong(parts[1])));
              if (!parts[2].equals("0")) {
                headers.set("Retry-After", parts[2]);
                return Mono.error(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));
              }
              if (headers.containsHeader("X-RateLimit-Mode")) return chain.filter(exchange);
              return chain
                  .filter(exchange)
                  .materialize()
                  .flatMap(
                      signal -> {
                        var status = exchange.getResponse().getStatusCode();
                        var error = signal.getThrowable();
                        boolean refund =
                            error instanceof ResponseStatusException r
                                ? r.getStatusCode().is5xxServerError()
                                : error != null || status != null && status.is5xxServerError();
                        Mono<Void> finish = error == null ? Mono.empty() : Mono.error(error);
                        if (!refund) return finish;
                        return redis.execute(REFUND, List.of(usage)).onErrorComplete().then(finish);
                      });
            });
  }
}
