# Independent projection check

Run with a Java 21 JDK, Python 3 and the Engine Wrapper's Gradle dependencies
already cached. Pass a new absolute results directory.

```sh
bash integration/projection/verify.sh /absolute/new-results
```

The check publishes the Engine projection runtime and compiler, then builds
and publishes a child projection using only those finished publications.
A separate build compiles the consumer against the published child and
runs the consumer JAR in a fresh JVM with the runtime artifacts. The runner
checks dependency metadata, archive contents, KlumWrap notices and expected
compiler diagnostics at their original source positions. It leaves logs and
the isolated Maven repository in the results directory.

The Playground sources compare provisional authoring forms with handwritten
code. They live in the consumer fixture and are exercised by
`verifyPlayground`. Use the same isolated repository as the finished
publication check to run this comparison on its own.

```sh
./gradlew --offline -p integration/projection/consumer \
    -Dmaven.repo.local=/absolute/results/maven verifyPlayground
```

The separate `verifyBindingPlayground` source set uses the finished Engine API
and Runtime alongside the generic projection artifacts. It compares two
Supplier entries with a real KlumAST-created Model, the ScHelm declaration
catalog, and a downstream Application entry. The generic consumer JVM retains
its projection-only dependency graph.

Normal qualification calls the consumer phase immediately after publishing the
Engine. To replay only that phase, supply the existing isolated Maven
repository and a new evidence directory. Pass the same Gradle flags as the
parent build, including `--offline` when appropriate.

```sh
bash integration/projection/verify.sh --published /absolute/maven-repository /absolute/new-results --offline
```
