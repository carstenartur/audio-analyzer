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

  @Test
  void rejectsSilentAndNonFiniteSignals() {
    double[] probe = new Random(427).doubles(800, -1, 1).toArray();
    double[] silence = new double[probe.length];
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, silence, probe, probe, 8000));
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, probe, probe, silence, 8000));
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, probe, silence, probe, 8000));
    double[] invalid = probe.clone();
    invalid[0] = Double.POSITIVE_INFINITY;
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, probe, probe, invalid, 8000));
  }

  @Test
  void enforcesFullHundredMillisecondsAtFractionalSampleBoundary() {
    var random = new Random(428);
    double[] shortProbe = random.doubles(1102, -1, 1).toArray();
    double[] probe = random.doubles(1103, -1, 1).toArray();
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(shortProbe, shortProbe, probe, probe, 11025));
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, probe, shortProbe, shortProbe, 11025));
    assertThrows(
        IllegalArgumentException.class,
        () -> ReferenceEffects.identify(probe, probe, probe, probe, 7999));
    assertEquals(0.0, ReferenceEffects.identify(probe, probe, probe, probe, 11025).validationMse());
  }

  @Test
  void validationDoesNotSelectTheSettings() {
    var random = new Random(430);
    double[] dry = random.doubles(1000, -1, 1).toArray();
    double[] check = random.doubles(1000, -1, 1).toArray();
    var chain = new ReferenceEffects.Settings(1.5, 2, 1, 0.3);
    double[] wet = chain.render(dry, 8000);
    var fit = ReferenceEffects.identify(dry, wet, check, check, 8000);
    assertEquals(chain, fit.settings());
    assertEquals(0.0, fit.bypassValidationMse());
    assertTrue(fit.validationMse() > 0);
  }
}
