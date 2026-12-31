import me.lucko.spark.paper.proto.SparkSamplerProtos.SamplerData;

import java.io.BufferedInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Read the local spark export using the protobuf definitions bundled with the tested server. */
public final class SparkSummary {
    public static void main(String[] args) throws Exception {
        try (var input = new BufferedInputStream(Files.newInputStream(Path.of(args[0])))) {
            input.mark(2);
            boolean gzip = input.read() == 0x1f && input.read() == 0x8b;
            input.reset();
            var profile = SamplerData.parseFrom(gzip ? new GZIPInputStream(input) : input);
            for (var thread : profile.getThreadsList()) {
                double total = thread.getTimesList().stream().mapToDouble(Double::doubleValue).sum();
                System.out.println(thread.getName() + " total=" + total);
                Map<String, Double> inclusive = new HashMap<>();
                for (var node : thread.getChildrenList()) {
                    String name = node.getClassName() + "." + node.getMethodName();
                    double time = node.getTimesList().stream().mapToDouble(Double::doubleValue).sum();
                    inclusive.merge(name, time, Double::sum);
                }
                for (String prefix : new String[]{"dev.myevent.", "net.minecraft.", "org.sqlite."}) {
                    inclusive.entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                            .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).limit(10)
                            .forEach(e -> System.out.printf(Locale.ROOT, "%s %.2f %.4f%%%n",
                                    e.getKey(), e.getValue(), 100 * e.getValue() / total));
                }
            }
        }
    }
}
