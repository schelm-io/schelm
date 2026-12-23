// SPDX-License-Identifier: Apache-2.0
package example;

import com.google.inject.ConfigurationException;
import com.google.inject.CreationException;
import com.google.inject.Guice;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.name.Names;
import io.schelm.projection.CanvasConstructor;
import jakarta.inject.Inject;

import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static example.Conventions.*;

public final class JavaCaller {
    private static final Key<Region> PRIMARY = Key.get(Region.class, PrimaryRegion.class);
    private static final Key<Region> BACKUP = Key.get(Region.class, Names.named("backup"));

    public static void main(String[] args) throws ReflectiveOperationException {
        var service = new Service("ledger");
        var primary = new Region("eu");
        var backup = new Region("us");
        var bindings = bindings(service, primary, backup);
        var injector = Guice.createInjector(bindings);
        check(injector.getInstance(PRIMARY) == primary && injector.getInstance(BACKUP) == backup,
                "qualified bindings must retain their originals");

        var constructor = LedgerSummary.class.getConstructor(Service.class, Region.class);
        check(LedgerSummary.class.getDeclaredConstructors().length == 1, "one public donor constructor");
        var annotations = Arrays.stream(constructor.getDeclaredAnnotations())
                .map(annotation -> annotation.annotationType()).collect(Collectors.toSet());
        check(constructor.getDeclaredAnnotations().length == 2
                        && annotations.equals(Set.of(CanvasConstructor.class, Inject.class)),
                "only intrinsic and runtime injection markers are visible");
        check(constructor.getParameters()[0].getDeclaredAnnotations().length == 0,
                "first donor stays unqualified");
        check(constructor.getParameters()[1].getDeclaredAnnotations().length == 1
                        && constructor.getParameters()[1].isAnnotationPresent(PrimaryRegion.class),
                "second donor keeps its Jakarta qualifier");
        System.out.println("descriptor=" + MethodType.methodType(void.class, constructor.getParameterTypes())
                .toMethodDescriptorString());
        System.out.println("constructor annotations=" + Arrays.toString(constructor.getDeclaredAnnotations()));
        System.out.println("parameter annotations=" + Arrays.deepToString(constructor.getParameterAnnotations()));

        verify("direct Java", service, primary, new LedgerSummary(service, primary));
        verify("Guice auto", service, primary, injector.getInstance(LedgerSummary.class));

        var explicit = ExplicitLedger.class.getConstructor(Service.class, Region.class);
        check(!explicit.isAnnotationPresent(Inject.class), "explicit control has no injection marker");
        try {
            injector.getInstance(ExplicitLedger.class);
            throw new AssertionError("Guice selected the unmarked constructor");
        } catch (ConfigurationException error) {
            report("unmarked constructor", "MissingConstructor", error);
        }
        var explicitInjector = Guice.createInjector(bindings,
                binder -> binder.bind(ExplicitLedger.class).toConstructor(explicit));
        var ledger = explicitInjector.getInstance(ExplicitLedger.class);
        check(ledger.getService() == service && ledger.getRegion() == primary, "explicit binding preserved both donors");
        System.out.println("Guice toConstructor: preserved both original donors without @Inject");

        try {
            new LedgerSummary(service, null);
            throw new AssertionError("Canvas accepted a null donor");
        } catch (IllegalArgumentException error) {
            report("null donor", "Canvas example.LedgerSummary requires non-null donor 'region'", error);
        }
        try {
            Guice.createInjector(bindings(service, null, backup)).getInstance(LedgerSummary.class);
            throw new AssertionError("Guice resolved a missing primary key");
        } catch (ConfigurationException error) {
            report("missing primary with backup present", "MissingImplementation", error);
        }
        try {
            Guice.createInjector(bindings, binder -> binder.bind(PRIMARY).toInstance(backup));
            throw new AssertionError("Guice accepted a duplicate primary key");
        } catch (CreationException error) {
            report("duplicate primary", "BindingAlreadySet", error);
        }

        for (Class<?> type : new Class<?>[]{Conventions.class, LedgerSummary.class, CanvasConstructor.class}) {
            var origin = type.getProtectionDomain().getCodeSource().getLocation();
            check(origin.getPath().endsWith(".jar"), type.getName() + " must load from a finished JAR");
            System.out.printf("%s loaded from %s%n", type.getName(), origin);
        }
        check(LedgerSummary.class.getClassLoader().getResource(
                "io/schelm/projection/compiler/CanvasTransform.class") == null, "compiler stays off the runtime path");
    }

    private static Module bindings(Service service, Region primary, Region backup) {
        return binder -> {
            binder.bind(Service.class).toInstance(service);
            if (primary != null) {
                binder.bind(PRIMARY).toInstance(primary);
            }
            binder.bind(BACKUP).toInstance(backup);
        };
    }

    private static void verify(String route, Service service, Region primary, LedgerSummary view) {
        check(view.getService() == service && view.getRegion() == primary, route + " lost donor identity");
        check("ledger@eu".equals(view.getLabel()), route + " changed the derived label");
        check(view.getEffectiveRegion() == primary, route + " lost the derived reference");
        System.out.println(route + ": label=" + view.getLabel() + ", both original donors retained");
    }

    private static void report(String scenario, String expected, RuntimeException error) {
        check(error.getMessage().contains(expected), scenario + " emitted an unexpected diagnostic: " + error);
        System.out.println(scenario + ": " + error.getClass().getSimpleName() + " " + expected);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
