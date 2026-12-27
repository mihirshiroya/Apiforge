package dev.apiforge.gateway;

import java.time.Duration;
import java.util.*;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class Deployment {
  final RouteLocator routes;
  final StringRedisTemplate redis;
  final String instance = UUID.randomUUID().toString();

  Deployment(RouteLocator routes, StringRedisTemplate redis) {
    this.routes = routes;
    this.redis = redis;
  }

  @Scheduled(fixedDelay = 2000)
  void report() {
    var loaded =
        routes
            .getRoutes()
            .filter(r -> r.getMetadata().containsKey("version"))
            .collectMap(
                r -> r.getMetadata().get("version").toString(),
                r -> r.getMetadata().get("revision").toString())
            .block(Duration.ofSeconds(2));
    if (loaded != null)
      loaded.forEach(
          (id, rev) -> {
            String key = "loaded:" + id;
            redis.opsForZSet().add(key, instance + ":" + rev, System.currentTimeMillis());
            redis.opsForZSet().removeRangeByScore(key, 0, System.currentTimeMillis() - 10000);
            redis.expire(key, Duration.ofSeconds(10));
          });
  }
}
