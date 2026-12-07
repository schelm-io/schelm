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
