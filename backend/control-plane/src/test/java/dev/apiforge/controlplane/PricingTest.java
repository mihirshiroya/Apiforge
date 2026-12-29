package dev.apiforge.controlplane;

import static org.junit.jupiter.api.Assertions.*;

import dev.apiforge.controlplane.billing.Pricing;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PricingTest {
  @Test
  void prices() {
    assertEquals(
        new BigDecimal("2.75"),
        new Pricing(Pricing.Model.TOKENS, null, BigDecimal.ONE, null, new BigDecimal("3"))
            .rate(10, 1, 1, 1250, 500));
    String[] amounts = {"0.00", "5.00", "1.50", "1.25", "5.25", "0.00"};
    for (var model : Pricing.Model.values()) {
      var p = new Pricing(model, BigDecimal.TEN, new BigDecimal(".1"), 10L, new BigDecimal(".05"));
      assertEquals(new BigDecimal(amounts[model.ordinal()]), p.rate(15, 1, 2));
    }
  }
}
