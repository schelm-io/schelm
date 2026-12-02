# Package SBOM producer tooling

Java 21 library/process entry point for completed-Package CycloneDX generation.
It consumes the trusted runtime `ProductDescriptor` and build-tool-neutral
producer evidence. Its promotion service is consumed by the explicit CLI producer operation;
API/runtime/renderers do not depend on it. It does not resolve the consumer
classpath. [Promotion contract](../../docs/contracts/package-promotion.md) [Contract and qualification](../../docs/contracts/package-sbom.md)

From the engine root, run `./gradlew :schelm-package-sbom:check`. The root
build compiles the tooling against the finished runtime JAR. Independent Package
producers resolve the tooling from the isolated Maven repository.
