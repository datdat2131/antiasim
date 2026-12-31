package vn.astrax.anti.analysis;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

/** Logistic regression huấn luyện offline bằng tools/train.py. */
public record MlModel(double[] mean, double[] scale, double[] weight, double bias, double threshold) {
    public static MlModel load(Path file) throws IOException {
        if (!Files.exists(file)) return null;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
        MlModel m = new MlModel(arr(p, "mean"), arr(p, "scale"), arr(p, "weight"),
                Double.parseDouble(p.getProperty("bias")), Double.parseDouble(p.getProperty("threshold")));
        if (m.mean.length != 7 || m.scale.length != 7 || m.weight.length != 7)
            throw new IOException("model.properties sai số đặc trưng");
        return m;
    }

    public int hashWeights() {
        return 31 * (31 * Arrays.hashCode(weight) + Double.hashCode(bias)) + Arrays.hashCode(mean);
    }

    public double score(double[] x) {
        double z = bias;
        for (int i = 0; i < weight.length; i++) z += weight[i] * (x[i] - mean[i]) / scale[i];
        return 1 / (1 + Math.exp(-z));
    }

    private static double[] arr(Properties p, String key) {
        return Arrays.stream(p.getProperty(key).split(",")).mapToDouble(Double::parseDouble).toArray();
    }
}
