package benchmark;

import de.regelsuche.math.algorithms.signals.JointPower;
import de.regelsuche.math.algorithms.signals.PeriodicStatistics;
import java.io.*;

/** Batch adapter for 250 Hz envelope features from stereo block moments. */
public final class Profiles {
    private static double[] read(DataInputStream in, int n) throws IOException {
        double[] row = new double[n];
        for (int i = 0; i < n; i++) row[i] = in.readFloat();
        return row;
    }

    private static void describe(DataInputStream in, DataOutputStream out) throws IOException {
        int n = in.readInt(), k = in.readInt();
        double offset = in.readDouble();
        double[] env = read(in, n);
        var profile = PeriodicStatistics.fold(env, (double) k/n, offset, 16);
        out.writeDouble(250.0*k/n);
        for (var bin : profile) out.writeDouble(bin.mean());
        for (var bin : profile) out.writeDouble(bin.deviation());
        int bins = n/2 + 1, width = (bins-2*k-1)/8;
        double[][] f = new double[4][];
        for (int i=0; i<4; i++) f[i] = read(in, bins);
        for (int shift : new int[]{k, 2*k}) {
            for (int ch : new int[]{0, 2}) {
                for (int i=0; i<8; i++) {
                    int start = 1 + width*i;
                    out.writeDouble(PeriodicStatistics.coherence(f[ch], f[ch+1], start, start+width, shift));
                }
            }
        }
        var p = JointPower.separate(read(in,n), read(in,n), read(in,n));
        double[][] features = new double[5][4];
        for (int j=0; j<4; j++) {
            double[] x = new double[n];
            double mean = 0;
            for (int i=0; i<n; i++) {
                double u = Math.log(Math.max(1e-7,p[0][i])), v = Math.log(Math.max(1e-7,p[1][i]));
                x[i] = switch (j) {case 0 -> u; case 1 -> v; case 2 -> u-v; default -> u+v;};
                mean += x[i]/n;
            }
            double drift = (x[n-1]-x[0])/(n-1);
            for (int i=0; i<n; i++) {
                double d = x[i]-mean;
                features[0][j] += d*d/n;
                features[1][j] = Math.max(features[1][j],d);
                features[2][j] = Math.min(features[2][j],d);
                if (i>0) {
                    double step = x[i]-x[i-1]-drift;
                    features[3][j] += step*step/(n-1);
                }
                features[4][j] += d*d*d*d/n;
            }
            features[0][j] = Math.sqrt(features[0][j]);
            features[3][j] = Math.sqrt(features[3][j]);
        }
        for (var row : features) for (double value : row) out.writeDouble(value);
    }

    public static void main(String[] args) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(System.in));
        var out = new DataOutputStream(new BufferedOutputStream(System.out));
        for (int n=in.readInt(); n>0; n--) describe(in,out);
        out.flush();
    }
}
