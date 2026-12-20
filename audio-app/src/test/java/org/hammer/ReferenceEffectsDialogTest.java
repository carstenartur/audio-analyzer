package org.hammer;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.hammer.audio.dsp.ReferenceEffects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReferenceEffectsDialogTest {
  @Test
  void noisyOffGridProbe(@TempDir Path temp) throws IOException {
    var input = temp.resolve("probe.csv");
    Files.writeString(input, "1,2,3");
    assertThrows(IOException.class, () -> ReferenceEffectsDialog.read(input));
    var random = new Random(2342);
    double[] a = random.doubles(4096, -1, 1).toArray();
    double[] b = random.doubles(4096, -1, 1).toArray();
    var chain = new ReferenceEffects.Settings(1.43, 2.1, 0.93, 0.28);
    double[] wet = chain.render(a, 16000);
    double[] check = chain.render(b, 16000);
    var csv = new StringBuilder();
    for (int i = 0; i < a.length; i++) {
      csv.append(a[i])
          .append(',')
          .append(wet[i] + .002 * random.nextGaussian())
          .append(',')
          .append(b[i])
          .append(',')
          .append(check[i])
          .append('\n');
    }
    Files.writeString(input, csv);
    var data = ReferenceEffectsDialog.read(input);
    var fit = ReferenceEffects.identify(data[0], data[1], data[2], data[3], 16000);
    assertTrue(fit.validationMse() < fit.bypassValidationMse() * .1, fit::toString);
  }
}
