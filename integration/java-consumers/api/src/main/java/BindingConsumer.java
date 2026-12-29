// SPDX-License-Identifier: Apache-2.0
import io.schelm.api.Environment;
import io.schelm.api.FactBindings;
import io.schelm.api.PostgresFacts;
import io.schelm.binding.Provides;
import io.schelm.binding.Requires;

import java.util.Objects;

/** Plain typed declarations compiled and read with the independently published API. */
public final class BindingConsumer {
    private BindingConsumer() {}

    public static final class View {
        private final PostgresFacts database;

        public View(@Requires("consumer.database") PostgresFacts database) {
            this.database = database;
        }

        @Provides("checked.database")
        public PostgresFacts getDatabase() {
            return database;
        }
    }

    public static void verify(Environment environment, PostgresFacts original) throws ReflectiveOperationException {
        var input = View.class.getConstructor(PostgresFacts.class).getParameters()[0];
        var requirement = Objects.requireNonNull(input.getAnnotation(Requires.class));
        var bindings = FactBindings.forPackage(environment, "consumer", null);
        var selected = bindings.require("database", "database", null, PostgresFacts.class, requirement.value());
        var getter = View.class.getMethod("getDatabase");
        var publication = Objects.requireNonNull(getter.getAnnotation(Provides.class));
        if (selected != original || getter.invoke(new View(selected)) != original
                || !"checked.database".equals(publication.value())) {
            throw new AssertionError("Plain API binding lost its declaration or original Fact");
        }
        var api = Provides.class.getProtectionDomain().getCodeSource().getLocation();
        if (!api.equals(Requires.class.getProtectionDomain().getCodeSource().getLocation())
                || !api.equals(PostgresFacts.class.getProtectionDomain().getCodeSource().getLocation())
                || View.class.getClassLoader().getResource("io/schelm/projection/Donor.class") != null
                || View.class.getClassLoader().getResource("io/schelm/renderscript/RenderScript.class") != null) {
            throw new AssertionError("Binding annotations must come from the API-only classpath");
        }
    }
}
