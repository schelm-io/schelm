# Reference Operations Package

This build packages the finished published
[reference platform Schema](../../libraries/reference-platform-schema/README.md)
as the `reference-ops` Operator. From the engine root after publishing the
engine into an isolated Maven repository:

```sh
./examples/reference-operator/gradlew -p examples/reference-operator   -Dmaven.repo.local=/absolute/repository check publishToMavenLocal
```

The resulting ZIP is `build/distributions/ops-package-0.1.0-SNAPSHOT.zip` in
this build directory.
