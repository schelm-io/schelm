// SPDX-License-Identifier: Apache-2.0
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PreparedProduct;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.PackageMetadata;
import io.schelm.renderer.JointPreparer;
import io.schelm.renderer.PackageRenderContext;
import io.schelm.runtime.RenderRuntime;
import io.schelm.runtime.ModelRenderFailure;
import io.schelm.renderexec.RenderExecutionException;
import io.schelm.renderplan.RenderPlanException;
import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.targets.yaml.KubernetesOwnership;

import java.io.File;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;

/** Separately compiled against published runtime/API, running with real package JARs and Models. */
public class RuntimeRendererConsumer {
    public static void main(String[] args) throws Exception {
        File checkout = new File(args[0]);
        Path root = checkout.toPath().toAbsolutePath().normalize();
        var applicationSelection = new PackageResolver.Selection("order-service", "0.1.0-SNAPSHOT", "packages/order-package-0.1.0-SNAPSHOT.zip");
        var operatorSelection = new PackageResolver.Selection("reference-ops", "0.1.0-SNAPSHOT", "packages/ops-package-0.1.0-SNAPSHOT.zip");
        var applicationPin = new PackageResolver.PackagePin(applicationSelection, null,
                root.resolve("locks/test/deployments/acme-order.lock"), "acme-order", null);
        var operatorPin = new PackageResolver.PackagePin(operatorSelection, null,
                root.resolve("locks/test/operations/default.lock"), "default", "default");
        var selected = PackageResolver.admit(root, "test", PackageResolver.LockPolicy.OPTIONAL, applicationPin, operatorPin,
                PackageResolver.AdmissionAction.RESOLVE, null, null);
        var applicationProduct = selected.application().product();
        var operatorProduct = selected.operations().product();
        File application = applicationProduct.role("applicationJar").toFile();
        if (applicationProduct.role("rendererJar") != null || !applicationProduct.descriptor().scriptRenderer())
            throw new AssertionError("Order must use the platform Script renderer without a renderer artifact");
        File operator = operatorProduct.role("environmentJar").toFile();
        var targets = applicationProduct.targetOwners();
        var wrongTargets = new java.util.HashMap<>(targets);
        String configMap = "io.schelm.manifests.kubernetes.configuration.ConfigMap";
        wrongTargets.put(configMap, operator.toPath());
        PackageMetadata applicationPackage = applicationProduct.metadata();
        File base = new File(checkout, "models/test.environment.groovy");
        File production = new File(checkout, "models/prod.yaml");
        File source = new File(checkout, "models/application.acme-order-application.yaml");
        ClassLoader previous = Thread.currentThread().getContextClassLoader();

        Path inputs = Files.createTempDirectory("runtime-order-scripts-");
        try {
            String script;
            for (String path : applicationProduct.scriptEntries())
                Files.copy(applicationProduct.scriptDirectory().resolve(path), inputs.resolve(path));
            for (String path : applicationProduct.scriptHelpers())
                Files.copy(applicationProduct.scriptDirectory().resolve(path), inputs.resolve(path));
            Path entry = inputs.resolve("10-order.render.groovy");
            script = "import io.schelm.manifests.kubernetes.configuration.ConfigMap\n" + Files.readString(entry);
            String probe = """
                    assert !model.hasProperty('environment')
                    assert environment.class.classLoader.getResource('io/schelm/order/OrderApplication.class') != null
                    assert environment.class.classLoader.getResource('META-INF/schelm/render/10-order.render.groovy') == null
                    System.properties.put('schelm.test.loader', environment.class.classLoader)
                    System.properties.put('schelm.test.application', model)
                    System.properties.put('schelm.test.environment', environment)
                    @io.schelm.binding.Requires io.schelm.order.OrderRenderData probeOrder
                    def beforeRendering = groovy.json.JsonOutput.toJson(order.render.OrderViews.from(metadata, probeOrder))
                    """;
            List<File> artifacts = new ArrayList<>(applicationProduct.jars());
            artifacts.addAll(operatorProduct.jars());
            var context = new PackageRenderContext(null, targets, applicationProduct.scriptDirectory(),
                    applicationProduct.scriptEntries(), applicationProduct.scriptHelpers(), applicationProduct.source(), inputs, "order-workloads", null, null);
            // Mismatched selected renderer bytes must fail before model or Script execution.
            try {
                var mismatch = new PackageRenderContext(operator.toPath(), targets, applicationProduct.scriptDirectory(),
                        applicationProduct.scriptEntries(), applicationProduct.scriptHelpers(), applicationProduct.source(), inputs, "order-workloads", null, null);
                RenderRuntime.render(applicationProduct, operatorProduct, base, null, source, checkout.toPath(), Map.of(), "test", mismatch, List.of(), List.of());
                throw new AssertionError("Mismatched selected renderer artifact accepted");
            } catch (ModelRenderFailure failure) {
                requireStage(failure, ModelRenderFailure.Stage.PACKAGE_LOADING);
                var expected = cause(failure, IllegalArgumentException.class);
                if (!expected.getMessage().contains("Renderer implementation must come from explicitly selected artifact")
                        || !expected.getMessage().contains(operator.toString())) throw expected;
            }
            restored(previous);
            Path forbiddenModel = inputs.resolve("must-not-evaluate.groovy");
            Files.writeString(forbiddenModel, "throw new AssertionError('MODEL_EXECUTED')\n");
            // Counterfeit defining-artifact ownership must fail before Model evaluation.
            var forgedValues = applicationProduct.descriptor().toStruct();
            ((Map<String, Object>) ((Map<String, Object>) forgedValues.get("roots")).get("application"))
                    .put("jar", applicationProduct.descriptor().targetOwners().get(configMap));
            var forgedDescriptor = ProductDescriptor.fromStruct(forgedValues, "counterfeit test fixture");
            var counterfeit = new PreparedProduct(forgedDescriptor, applicationProduct.directory(), applicationProduct.source(), applicationProduct.memberDigests());
            try {
                RenderRuntime.render(counterfeit, operatorProduct, forbiddenModel.toFile(), null, source, checkout.toPath(), Map.of(), "test", context, List.of(), List.of());
                throw new AssertionError("Counterfeit applicationJar ownership accepted");
            } catch (ModelRenderFailure failure) {
                requireStage(failure, ModelRenderFailure.Stage.PACKAGE_LOADING);
                var expected = cause(failure, IllegalArgumentException.class);
                if (!expected.getMessage().contains("applicationJar") || expected.getMessage().contains("MODEL_EXECUTED")) throw expected;
            }
            restored(previous);
            try {
                var mismatch = new PackageRenderContext(null, wrongTargets, applicationProduct.scriptDirectory(),
                        applicationProduct.scriptEntries(), applicationProduct.scriptHelpers(), applicationProduct.source(), inputs, "order-workloads", null, null);
                RenderRuntime.render(applicationProduct, operatorProduct, forbiddenModel.toFile(), null, source, checkout.toPath(), Map.of(), "test", mismatch, List.of(), List.of());
                throw new AssertionError("Mismatched selected target artifact accepted before Model evaluation");
            } catch (ModelRenderFailure failure) {
                requireStage(failure, ModelRenderFailure.Stage.PACKAGE_LOADING);
                var expected = cause(failure, IllegalArgumentException.class);
                if (!expected.getMessage().contains("Wrong selected target artifact") || expected.getMessage().contains("MODEL_EXECUTED")) throw expected;
            }
            restored(previous);
            Files.writeString(entry, script + "\nthis is invalid Groovy !!!!\n");
            try {
                RenderRuntime.render(applicationProduct, operatorProduct, base, null, source, checkout.toPath(), Map.of(), "test", context, List.of(), List.of());
                throw new AssertionError("Invalid Script preparation accepted");
            } catch (RuntimeException failure) {
                requireStage(cause(failure, ModelRenderFailure.class), ModelRenderFailure.Stage.RENDERING);
                RenderPlanException expected = cause(failure, RenderPlanException.class);
                var sourceContext = cause(failure, IllegalArgumentException.class);
                if (expected.phase() != RenderPlanException.Phase.PREPARATION
                        || !sourceContext.getMessage().contains(inputs.toString())) throw failure;
            }
            restored(previous);
            Path published = inputs.resolve("published");
            var seen = Collections.newSetFromMap(new IdentityHashMap<ClassLoader, Boolean>());
            for (String mode : List.of("test", "script-failure", "prod", "backend-failure", "check-failure", "uncheckable-failure", "test")) {
                String suffix = switch (mode) {
                    case "script-failure" -> "\nthrow new IllegalStateException('late-runtime-failure')\n";
                    case "backend-failure" -> "\nrender(ConfigMap) { data([wrong: 0]) }\n";
                    case "uncheckable-failure" -> "\nrender(ConfigMap) { }\n";
                    case "check-failure" -> "\nrender(ConfigMap) { metadata { name 'order-service-runtime' } }\n";
                    default -> "";
                };
                String unchanged = """
                        assert model.is(System.properties.get('schelm.test.application'))
                        assert environment.is(System.properties.get('schelm.test.environment'))
                        assert order.is(probeOrder)
                        assert groovy.json.JsonOutput.toJson(order.render.OrderViews.from(metadata, probeOrder)) == beforeRendering
                        """;
                Files.writeString(entry, probe + script + unchanged + suffix);
                boolean failed = false;
                String selectedEnvironment = mode.equals("prod") ? "prod" : "test";
                byte[] previousOutput = Files.exists(published.resolve("application.yaml"))
                        ? Files.readAllBytes(published.resolve("application.yaml")) : null;
                var publisher = new ArtifactPublisher(published);
                try {
                    var snapshot = RenderRuntime.render(applicationProduct, operatorProduct, selectedEnvironment.equals("prod") ? production : base,
                            null, source, checkout.toPath(), Map.of(), selectedEnvironment, context, List.of(), List.of(new KubernetesOwnership(new KubernetesOwnership.Context(
                                    "acme-order", applicationPackage.getId(), applicationPackage.getVersion(), selectedEnvironment)).step()));
                    if (snapshot.artifacts().size() != 1 || !snapshot.artifacts().getFirst().content().startsWith("---\n")) throw new AssertionError("Not YAML");
                    if (!snapshot.artifacts().getFirst().content().contains("schelm.io/deployment-id: \"acme-order\""))
                        throw new AssertionError("Ownership processor did not run");
                    publisher.publish(snapshot, List.of());
                    if (!Files.readString(published.resolve("application.yaml")).equals(snapshot.artifacts().getFirst().content()))
                        throw new AssertionError("Publisher changed final artifact bytes");
                } catch (RuntimeException failure) {
                    assertFailure(mode, failure);
                    failed = true;
                }
                if (failed != mode.endsWith("failure")) throw new AssertionError("Wrong result for " + mode);
                if (failed && !Arrays.equals(previousOutput, Files.readAllBytes(published.resolve("application.yaml"))))
                    throw new AssertionError("Failure replaced previous completed product");
                restored(previous);
                var loader = (URLClassLoader) System.getProperties().remove("schelm.test.loader");
                var model = (Application) System.getProperties().remove("schelm.test.application");
                var environment = (Environment) System.getProperties().remove("schelm.test.environment");
                if (loader == null || !seen.add(loader)) throw new AssertionError("Package loader reused");
                // Package-only resource is resolvable during the Script; URLClassLoader.close removes its URLs afterwards.
                if (loader.getResource("io/schelm/order/OrderApplication.class") != null)
                    throw new AssertionError("Package URLClassLoader was not closed for " + mode);
                if (!model.getClass().getClassLoader().equals(environment.getClass().getClassLoader()))
                    throw new AssertionError("Application and Environment no longer share the admitted loader");
                if (!Path.of(model.getClass().getProtectionDomain().getCodeSource().getLocation().toURI()).equals(application.toPath()))
                    throw new AssertionError("Application did not come from selected Schema JAR");
                var preparer = Class.forName(applicationProduct.descriptor().preparerType(), false, loader)
                        .asSubclass(JointPreparer.class);
                var preparerJar = Path.of(preparer.getProtectionDomain().getCodeSource().getLocation().toURI());
                if (!preparerJar.equals(applicationProduct.role("preparerJar")))
                    throw new AssertionError("Joint Preparer did not come from its selected JAR");

                // Same binary names in another loader cannot masquerade as the selected Models.
                try (var other = new URLClassLoader(artifacts.stream().map(file -> {
                    try { return file.toURI().toURL(); } catch (Exception exception) { throw new RuntimeException(exception); }
                }).toArray(java.net.URL[]::new), previous)) {
                    var adapter = io.schelm.runtime.PackageRendererLoader.loadScript(applicationProduct, other);
                    try {
                        adapter.render(applicationPackage, environment, model, context.forInvocation(other, null));
                        throw new AssertionError("Different target class identity accepted");
                    } catch (IllegalArgumentException expected) {
                        if (!expected.getMessage().contains("identity mismatch")) throw expected;
                    }
                }
                var adapter = io.schelm.runtime.PackageRendererLoader.loadScript(applicationProduct, loader);
                try {
                    var wrongArtifact = new PackageRenderContext(null, wrongTargets, applicationProduct.scriptDirectory(),
                            applicationProduct.scriptEntries(), applicationProduct.scriptHelpers(), applicationProduct.source(), inputs, "order-workloads", loader, null);
                    adapter.render(applicationPackage, environment, model, wrongArtifact);
                    throw new AssertionError("Wrong selected target artifact accepted");
                } catch (IllegalArgumentException expected) {
                    if (!expected.getMessage().contains("Wrong selected target artifact")) throw expected;
                }
            }
        } finally {
            try (var paths = Files.walk(inputs)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Standalone runtime consumer passed: current repeated runs, Model/JAR identities, failures, closed loaders and restored TCCL");
    }
    private static void assertFailure(String mode, RuntimeException failure) {
        requireStage(cause(failure, ModelRenderFailure.class), ModelRenderFailure.Stage.RENDERING);
        switch (mode) {
            case "script-failure", "backend-failure" -> {
                var expected = cause(failure, RenderExecutionException.class);
                var phase = mode.equals("script-failure") ? RenderExecutionException.Phase.SCRIPT : RenderExecutionException.Phase.BACKEND;
                String diagnostic = mode.equals("script-failure") ? "late-runtime-failure" : "expected String";
                if (expected.phase() != phase || !expected.getCause().getMessage().contains(diagnostic)) throw failure;
            }
            case "check-failure", "uncheckable-failure" -> {
                var expected = cause(failure, ArtifactChecks.CheckFailure.class);
                String code = mode.equals("check-failure") ? "DUPLICATE_RESOURCE" : "MISSING_IDENTITY";
                var status = mode.equals("check-failure") ? ArtifactChecks.Status.VIOLATION : ArtifactChecks.Status.UNCHECKABLE;
                if (expected.report().findings().stream().noneMatch(f -> f.code().equals(code) && f.status() == status)) throw failure;
            }
            default -> throw failure;
        }
    }
    private static void requireStage(ModelRenderFailure failure, ModelRenderFailure.Stage stage) {
        if (failure.stage() != stage) throw new AssertionError("Wrong source role: " + failure.stage(), failure);
    }
    private static <T extends Throwable> T cause(Throwable failure, Class<T> type) {
        for (Throwable current = failure; current != null; current = current.getCause())
            if (type.isInstance(current)) return type.cast(current);
        throw new AssertionError("Expected " + type.getName() + ", got " + failure, failure);
    }
    private static void restored(ClassLoader previous) {
        if (Thread.currentThread().getContextClassLoader() != previous) throw new AssertionError("TCCL not restored");
    }
}
