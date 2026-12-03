// SPDX-License-Identifier: Apache-2.0
import java.nio.file.Path;

public class JacksonProvider {
    public static void main(String[] args) throws Exception {
        Path repository = Path.of(args[0]);
        String version = args[1];
        verify(repository, version, "core", "jackson-core",
                "com.fasterxml.jackson.core.JsonFactory", "com.fasterxml.jackson.core.json.PackageVersion");
        verify(repository, version, "core", "jackson-databind",
                "com.fasterxml.jackson.databind.ObjectMapper", "com.fasterxml.jackson.databind.cfg.PackageVersion");
        verify(repository, version, "dataformat", "jackson-dataformat-yaml",
                "com.fasterxml.jackson.dataformat.yaml.YAMLFactory", "com.fasterxml.jackson.dataformat.yaml.PackageVersion");
    }

    private static void verify(Path repository, String expectedVersion, String group, String module,
                               String className, String versionClassName) throws Exception {
        Class<?> type = Class.forName(className);
        Class<?> versionType = Class.forName(versionClassName, true, type.getClassLoader());
        String actualVersion = versionType.getField("VERSION").get(null).toString();
        Path jar = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
        Path expectedJar = repository.resolve("com/fasterxml/jackson").resolve(group)
                .resolve(module).resolve(expectedVersion).resolve(module + "-" + expectedVersion + ".jar");
        if (!actualVersion.equals(expectedVersion) || !jar.equals(expectedJar.toRealPath())) {
            throw new IllegalStateException(className + " loaded " + actualVersion + " from " + jar
                    + "; expected " + expectedVersion + " from " + expectedJar);
        }
        System.out.println(className + " " + actualVersion + " " + jar);
    }
}
