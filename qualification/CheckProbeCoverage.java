// SPDX-License-Identifier: Apache-2.0
import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarFile;
import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.internal.data.CRC64;
import org.jacoco.core.tools.ExecFileLoader;

/** Match each standalone/published probe's execution data to its actual publication. */
class CheckProbeCoverage {
    public static void main(String[] args) throws IOException {
        var classes = new TreeMap<String, Long>();
        try (var jar = new JarFile(args[0])) {
            for (var entry : jar.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                try (var stream = jar.getInputStream(entry)) {
                    classes.put(entry.getName().replaceFirst("\\.class$", ""), CRC64.classId(stream.readAllBytes()));
                }
            }
        }
        for (int index = 1; index < args.length; index++) {
            var path = Path.of(args[index]);
            var loader = new ExecFileLoader();
            loader.load(path.toFile());
            Map<String, String> witness = new TreeMap<>();
            for (ExecutionData data : loader.getExecutionDataStore().getContents()) {
                Long expected = classes.get(data.getName());
                // Gradle generates classes outside the publication for its managed objects.
                String owner = data.getName().replaceFirst("_(Decorated|Impl|Inject)$", "");
                if (expected == null && !owner.equals(data.getName()) && classes.containsKey(owner)) {
                    continue;
                }
                if (expected == null || expected.longValue() != data.getId()) {
                    throw new IllegalStateException(path + ": Class ID mismatch for " + data.getName());
                }
                var probes = new StringBuilder(data.getProbes().length);
                for (boolean probe : data.getProbes()) {
                    probes.append(probe ? '1' : '0');
                }
                witness.put(data.getName(), HexFormat.of().toHexDigits(expected) + " " + probes);
            }
            if (witness.isEmpty() || witness.values().stream().noneMatch(row -> row.split(" ")[1].contains("1"))) {
                throw new IllegalStateException(path + ": No covered probes for the published classes");
            }
            witness.forEach((name, data) -> System.out.println(path.getFileName() + " " + name + " " + data));
        }
    }
}
