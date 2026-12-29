package dev.apiforge.controlplane.billing;

import java.math.*;

public record Pricing(
    Model model, BigDecimal monthly, BigDecimal unit, Long threshold, BigDecimal additional) {
  public enum Model {
    FREE,
    FLAT,
    PER_REQUEST,
    TIERED,
    INCLUDED,
    TOKENS
  }

  public Pricing {
    if (model == null) model = Model.FREE;
    monthly = price(monthly);
    unit = price(unit);
    additional = price(additional);
    if (threshold == null) threshold = 0L;
    if (threshold < 0) throw new IllegalArgumentException();
  }

  static BigDecimal price(BigDecimal n) {
    if (n == null) return BigDecimal.ZERO;
    if (n.signum() < 0 || n.scale() > 9 || n.compareTo(BigDecimal.valueOf(1000000)) > 0)
      throw new IllegalArgumentException();
    return n;
  }

  public BigDecimal rate(long calls, long active, long duration) {
    return rate(calls, active, duration, 0, 0);
  }

  public BigDecimal rate(long calls, long active, long duration, long input, long output) {
    var base =
        monthly
            .multiply(BigDecimal.valueOf(active))
            .divide(BigDecimal.valueOf(duration), MathContext.DECIMAL128);
    var extra = additional.multiply(BigDecimal.valueOf(Math.max(0, calls - threshold)));
    return (switch (model) {
          case TOKENS ->
              unit.multiply(BigDecimal.valueOf(input, 3))
                  .add(additional.multiply(BigDecimal.valueOf(output, 3)));
          case FREE -> BigDecimal.ZERO;
          case FLAT -> base;
          case PER_REQUEST -> unit.multiply(BigDecimal.valueOf(calls));
          case TIERED -> unit.multiply(BigDecimal.valueOf(Math.min(calls, threshold))).add(extra);
          case INCLUDED -> base.add(extra);
        })
        .setScale(2, RoundingMode.HALF_EVEN);
  }
}
