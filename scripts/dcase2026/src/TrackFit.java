package benchmark;

import de.regelsuche.math.algorithms.scientific.ConditionedWaveform;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Fit frequency-translated narrow bands to the shared sub-bin carrier and its octave. */
public final class TrackFit {
    private static final int SIZE = 16;

    public static void main(String[] args) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(System.in));
        var out = new DataOutputStream(new BufferedOutputStream(System.out));
        double[] time = new double[SIZE], values = new double[SIZE];
        for (int i = 0; i < SIZE; i++) time[i] = (double) i / SIZE;
        for (int clips = in.readInt(); clips > 0; clips--) {
            int count = in.readInt();
            double fraction = in.readDouble();
            if (!(Math.abs(fraction) <= .5) || count < 1) throw new IOException("Invalid carrier");
            for (int harmonic = 1; harmonic <= 2; harmonic++) {
                double omega = 2 * Math.PI * (4 + harmonic * fraction);
                for (int j = 0; j < 2 * count; j++) {
                    for (int i = 0; i < SIZE; i++) values[i] = in.readFloat();
                    var fit = ConditionedWaveform.fit(omega, time, values, false).orElseThrow();
                    double error = 0;
                    for (int i = 0; i < SIZE; i++) {
                        double difference = values[i] - fit.predict(time[i]);
                        error += difference * difference;
                    }
                    out.writeDouble(fit.tone().amplitude());
                    out.writeDouble(fit.tone().phase());
                    out.writeDouble(Math.sqrt(error / SIZE));
                }
            }
        }
        out.flush();
    }
}
