// SPDX-License-Identifier: Apache-2.0
import example.supplier.SupplierDeployment;
import example.supplier.SupplierDeploymentSpec;
import groovy.lang.Closure;
import io.schelm.targets.PresenceState;
import io.schelm.targets.TargetWire;
import java.util.Map;

class InheritedTargetJavaProbe {
    public static void main(String[] args) {
        SupplierDeployment target = SupplierDeployment.Create.With(new Closure<Void>(null) {
            public Void doCall() {
                var builder = (SupplierDeployment.Builder<?>) getDelegate();
                builder.apiVersion("apps/v1");
                builder.kind("Deployment");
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
        if (target.getClass() != SupplierDeployment.class || target.getSpec().getClass() != SupplierDeploymentSpec.class
                || TargetWire.presence(target.getSpec(), "paused") != PresenceState.VALUE
                || !Boolean.FALSE.equals(wire.get("paused")) || !Integer.valueOf(0).equals(wire.get("replicas"))) {
            throw new AssertionError("Wrong Supplier target, nested target or inherited wire values");
        }
    }
}
