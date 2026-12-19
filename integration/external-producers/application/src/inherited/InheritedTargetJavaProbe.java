// SPDX-License-Identifier: Apache-2.0
import example.supplier.SupplierDeployment;
import example.supplier.SupplierDeploymentSpec;
import groovy.lang.Closure;
import io.schelm.manifests.base.metadata.ObjectMeta;
import io.schelm.manifests.kubernetes.workload.Deployment;
import io.schelm.targets.PresenceState;
import io.schelm.targets.TargetWire;
import java.util.Map;

class InheritedTargetJavaProbe {
    public static void main(String[] args) throws ReflectiveOperationException {
        SupplierDeployment target = SupplierDeployment.Create.With(new Closure<Void>(null) {
            public Void doCall() {
                var builder = (SupplierDeployment.Builder<?>) getDelegate();
                builder.apiVersion("apps/v1");
                builder.kind("Deployment");
                builder.metadata(new Closure<Void>(null) {
                    public Void doCall() {
                        var metadata = (ObjectMeta.Builder<?>) getDelegate();
                        metadata.name("inventory");
                        metadata.label("app", "inventory");
                        metadata.emptyAnnotations();
                        return null;
                    }
                });
                builder.matchWorkload(Map.of("app", "inventory"), new Closure<Void>(null) {
                    public Void doCall() {
                        var spec = (SupplierDeploymentSpec.Builder<?>) getDelegate();
                        spec.startAtZero();
                        spec.paused(false);
                        return null;
                    }
                });
                return null;
            }
        });
        var wire = TargetWire.document(target.getSpec());
        if (target.getMetadata().getClass() != ObjectMeta.class
                || Deployment.class.getMethod("getMetadata").getReturnType() != ObjectMeta.class
                || !TargetWire.document(target.getMetadata()).equals(
                    Map.of("name", "inventory", "labels", Map.of("app", "inventory"), "annotations", Map.of()))) {
            throw new AssertionError("Wrong shared ObjectMeta class or wire values");
        }
        if (target.getClass() != SupplierDeployment.class || target.getSpec().getClass() != SupplierDeploymentSpec.class
                || TargetWire.presence(target, "spec") != PresenceState.VALUE
                || TargetWire.presence(target.getSpec(), "paused") != PresenceState.VALUE
                || !Boolean.FALSE.equals(wire.get("paused")) || !Integer.valueOf(0).equals(wire.get("replicas"))) {
            throw new AssertionError("Wrong Supplier target, nested target or inherited wire values");
        }

        SupplierDeployment partial = SupplierDeployment.Create.With(new Closure<Void>(null) {
            public Void doCall() {
                var builder = (SupplierDeployment.Builder<?>) getDelegate();
                try {
                    builder.matchWorkload(null, new Closure<Void>(null) {
                        public Void doCall() {
                            ((SupplierDeploymentSpec.Builder<?>) getDelegate()).startAtZero();
                            return null;
                        }
                    });
                    throw new AssertionError("Expected selector assignment to reject null");
                } catch (IllegalArgumentException expected) {
                    if (!expected.getMessage().contains("matchLabels") || !expected.getMessage().contains("field is not nullable")) {
                        throw expected;
                    }
                }
                return null;
            }
        });
        if (!(partial.getSpec() instanceof SupplierDeploymentSpec spec)
                || TargetWire.presence(partial, "spec") != PresenceState.VALUE
                || spec.getReplicas() != 0
                || spec.getSelector() != null) {
            throw new AssertionError("Caught selector failure changed the attached Supplier spec");
        }
    }
}
