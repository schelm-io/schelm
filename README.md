# ScHelm

ScHelm renders deployment manifests from two versioned Packages and authored
Models. An Application Package supplies the Application Schema and renderer.
An Operator Package supplies the Environment Schema and platform contract.
The CLI resolves and verifies both complete ZIPs, records their content pins
in `schelm.lock`, and renders from the verified local cache. It can also
export the packaged authoring schemas.

## Build from source

Use Java 21 and the checked-in Gradle Wrapper. Run `./gradlew build` for
the engine build and its local checks. The renderer tests require
checksum-verified kubeconform v0.7.0 on PATH.

```sh
./gradlew :schelm-cli:shadowJar
java -jar modules/cli/build/libs/schelm-cli.jar --help
```

[Build the CLI](docs/adopter-journey/build-cli.md) documents a first run and
[package authoring](docs/adopter-journey/package-authoring.md) walks through an
independent Package producer. The [validation guide](docs/agents/validation.md)
shows how to build and exercise the full engine/manifests source pair.

## Repository layout

| Path | Responsibility |
| --- | --- |
| [modules](modules) | SDK, runtime, CLI, generic target support, YAML backend, Kubernetes renderer and test support |
| [tooling](tooling) | Package SBOM/promotion and Gradle authoring plugins |
| [libraries](libraries) | Experimental reference platform Schema and Supplier |
| [examples](examples) | Autonomous Application, Operator and Model projects |
| [integration](integration) | Independent Java consumers, producers and semantic controls |
| [qualification](qualification) | Staged publication and executable checks |

The root Gradle build owns the engine modules, tooling and reference platform
Schema. The reference Supplier and example builds consume published JARs and
plugin markers. The separately versioned
[schelm-manifests](https://github.com/schelm-io/schelm-manifests) repository owns
the curated Kubernetes/Strimzi Schema library and its provenance.

See the [CLI contract](modules/cli/README.md),
[execution contract](modules/runtime/RENDER-EXECUTION.md),
[domain vocabulary](CONTEXT.md) and [contribution guide](CONTRIBUTING.md).
First-party source is licensed under [Apache License 2.0](LICENSE).
