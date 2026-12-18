# ScHelm agent instructions

Read [CONTEXT.md](CONTEXT.md) for product terms and ownership.
Use the [validation guide](docs/agents/validation.md) to select the affected
Java 21 Gradle Wrapper and check boundary. Review live acceptance criteria in
[GitHub Issues](https://github.com/schelm-io/schelm/issues).
For explicitly authorized multi-slice features, follow the
[feature stack workflow](docs/agents/feature-stacks.md).

ScHelm is an experimental PoC. Update current consumers directly when a contract
changes. Preserve original Package and Script execution, type identity and
meaningful regression checks. Independent producer and consumer checks use
finished publications in a fresh isolated Maven repository.

Follow the [Documentary Test policy](docs/agents/testing.md) for user-visible
authoring features and their maintained executable examples.
