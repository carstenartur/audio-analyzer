package org.hammer.audio.dsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ReferenceEffectsTest {
  @Test
  void replayAndValidate() {
    var random = new Random(429);
    double[] a = random.doubles(2048, -1, 1).toArray();
    double[] b = random.doubles(1700, -1, 1).toArray();
    var chain = new ReferenceEffects.Settings(1.5, 2, 1, 0.3);
    var fit = ReferenceEffects.identify(a, chain.render(a, 8000), b, chain.render(b, 8000), 8000);
    assertEquals(chain, fit.settings());
    assertEquals(0.0, fit.validationMse());
    assertTrue(fit.bypassValidationMse() > 0);
    assertEquals(
        new ReferenceEffects.Settings(1, 1, 0, 0),
        ReferenceEffects.identify(a, a, b, b, 8000).settings());
    assertThrows(IllegalArgumentException.class, () -> ReferenceEffects.identify(a, b, b, b, 8000));
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(new double[a.length], a, b, b, 8000));
    a[1] = Double.NaN;
    assertThrows(IllegalArgumentException.class, () -> ReferenceEffects.identify(a, a, b, b, 8000));
  }
}
