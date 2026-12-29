# KlumCLI

KlumCLI turns trusted, compiled KlumAST Schemas into a picocli command tree.
Use it to derive options and help, bind matched values and complete one typed
invocation before creating application services. The Engine publishes the
ordinary JVM library as `io.schelm:klum-cli` at its root Takt version.
The [ScHelm application adapter](../cli/README.md#invocation-schema) uses the
same version.

## Author a command

Use Java 21, Groovy 5.1.3 and KlumAST 4.3.0-rc.1. Add the staged
`io.schelm:klum-cli:<engine-version>` library, Groovy, and the KlumAST
compiler to the Groovy compilation classpath. The complete [independent
build](../../qualification/klum-cli-consumer/build.gradle) and
[callable example](../../qualification/klum-cli-consumer/src/main/groovy/example/echo/EchoCli.groovy)
show the dependency setup, imports and application entry point.

```groovy
@DSL
class EchoInvocation {
    EchoRequest echo
}

@DSL
@CliHelp('Print one message.')
class EchoRequest {
    @CliHelp('Message to print.')
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String message

    @CliHelp('Convert the message to uppercase.')
    boolean uppercase

    @CliOnly String label
}

def cli = new KlumCli<>('word-tool', 'word-tool 1', EchoInvocation, [echo: EchoRequest],
        { tree -> EchoInvocation.Create.FromStruct(tree) },
        { model -> [echo: model.echo] },
        { model -> [] })

def request = cli.prepare(['echo', 'hello', '--uppercase', '--label='] as String[], out, err)
if (request.present) {
    cli.dispatch(request.get(), out, err, { EchoRequest selected ->
        { PrintWriter output, PrintWriter diagnostic ->
            output.println(selected.uppercase ? selected.message.toUpperCase(Locale.ROOT) : selected.message)
        } as KlumCli.Handler
    })
}
```

With caller-supplied writers, this prints `HELLO` to `out`.
`echo --help` prints the description and generated syntax, and
`prepare` returns empty before any Model construction. The CLI reports a blank
message as invalid. The [documentary test](src/test/groovy/com/blackbuild/klum/cli/KlumCliSpec.groovy)
*“a compiled Echo Schema supplies generated help and a typed request”* checks
the help and typed result.

The command alias matches a child of the root Struct. Pass the root factory,
an accessor for built requests by alias, and an accessor for shared scopes to
validate. A command request can refer to its owning root via KlumAST
`@Owner`. `dispatch` checks cancellation before calling the application's
handler factory and passes the supplied writers to the handler. The application
owns service lifetime, exit codes and error reporting. Picocli and KlumAST
exceptions can include supplied values, so choose the diagnostics exposed to
your callers.

### Syntax and inputs

- Admitted String, boolean, enum and `List<String>` fields receive long options
  by default. `@CliSyntax` sets aliases, a position, or visibility.
  `@CliPolicy` controls automatic option and short-alias generation independently.
  A bare boolean option supplies `true`. Use `--all=false` or `--all false`
  for explicit false. A separated `true` or `false` immediately after the
  option is its value. Use `--` before an operand with either spelling if
  needed to disambiguate. Boolean positionals require an explicit value.
  Enums use their Struct tokens. A visible `@Struct.Required` field must appear
  in argv because picocli checks the grammar before the config supplier is called.
- `@CliHelp` supplies terminal wording. Compiled member documentation can
  supply help text where the Schema build retains it. `@CliScope` exposes an
  owned shared bundle as a named help section and inherits its options into
  each command. Root options can appear before or after a command.
- For a typed virtual setter, supply a mapping decoder through the
  `grammar` overload. The decoder accepts the argv token and returns a Struct
  mapping or throws `IllegalArgumentException` to signal invalid input.
- The extended `prepare` overload takes a supplier of an explicit root Struct
  mapping. Supply command inputs under their alias. KlumCLI checks
  `@CliOnly` when admitting config, then places matched argv values over that
  map before applying Schema defaults. An explicit `false` or empty string is
  supplied input. The caller chooses any config source and file format.
- A Struct input rejected during admission or payload decoding, such as an unknown
  config member, produces `KlumCli.InputFailure`. Its message identifies the
  affected member when available. The original exception is available as the cause for
  deliberate diagnostics. Schema validation, factory faults and failures inside
  an invoked setter or handler retain their own exception types.
- KlumCLI completes the root once, then verifies root constraints, the shared
  scopes and the selected subtree. Dormant requests can retain findings on
  missing inputs. A failing constraint on a supplied direct dormant field
  or a supplied member of its `@CliScope` bundle blocks dispatch. Help and
  version bypass config, completion and
  handler allocation.

### Repeat options and accept variadic operands

A `List<String>` option consumes one element per occurrence. Occurrences
using any of its aliases contribute in argv order. A positional
`List<String>` starts at its declared position and consumes the remaining
operands. Make it the last positional in the command. It accepts zero or
more operands, or one or more with `@Struct.Required`.

```groovy
@DSL
class CheckRequest {
    @CliHelp('Products to check.')
    @CliSyntax(position = 0)
    List<String> products

    @CliHelp('Expression to evaluate.')
    @CliSyntax(options = ['-e', '--eval'])
    @Struct.Name('eval')
    List<String> expressions

    @CliSyntax(options = ['-a', '--all'])
    Boolean all = false
}

def completed = cli.prepare(
        ['check', 'alpha', 'beta', '-e', 'first', '-e', 'second', '-a'] as String[], out, err).get()
assert completed.selected.products == ['alpha', 'beta']
assert completed.selected.expressions == ['first', 'second']
assert completed.selected.all
```

The example registers `CheckRequest` under the `check` alias in its root
Schema, as in the [documentary test](src/test/groovy/com/blackbuild/klum/cli/KlumCliSpec.groovy)
*“a check Schema admits ordered products and expressions with a bare boolean alias”*.

Matched argv lists replace the corresponding config lists before the single
Struct construction. An omitted argv list keeps the config entry, if present,
or leaves the member to the Schema. Config can supply `eval: []` explicitly.
KlumAST adds supplied elements to a nonempty Schema list initializer. Use an
empty initializer when the supplied list should be the complete value.

In argv, `--eval=` contributes one empty string, `--eval=a,b` contributes
one string containing a comma, and a bare `--eval` requires a value.
Option-looking tokens follow picocli's option-parameter rules.

## Optional standalone process logging

Callable hosts retain their existing logging. An executable that owns its JVM
can add `ch.qos.logback:logback-classic:1.6.8` and
`org.slf4j:jul-to-slf4j:2.0.20` to its runtime and explicitly construct
`com.blackbuild.klum.cli.logging.ProcessLogging` before initializing logging
or HTTP/TLS transports. Align SLF4J with the bridge's 2.0.20 version.
The [standalone probe](../../qualification/klum-cli-consumer/src/standalone/groovy/example/echo/StandaloneProbe.groovy)
shows construction, level selection and cleanup.

The preset configures one UTF-8 stderr appender, bridges JUL, and suppresses
ambient HTTP client and JSSE wire logging for transports initialized later.
It starts at ERROR and accepts an uppercase level such as `INFO`.
Closing stops the owned context and JUL bridge, leaves the supplied stream
open, and leaves the process properties and JUL configuration in place.
It is intended for one startup per JVM. The library POM and Gradle metadata
omit the backend and bridge, and the core JAR registers no logging provider or
configurator.

## Verify the staged library

From the Engine checkout with Java 21 selected, choose a fresh repository and
read the product version from that checkout's Wrapper.

```sh
stage="$(mktemp -d)"
version="$(./gradlew --console=plain -q :printVersion)"
./gradlew "-Dmaven.repo.local=$stage" :klum-cli:publishToMavenLocal
./gradlew -p qualification/klum-cli-consumer \
    "-PklumCliRepository=$stage" "-PklumCliVersion=$version" clean check
```

The independent build resolves the finished library as an external Maven
module. Its callable check covers help, version, typed dispatch, invalid
inputs, lazy handlers and host logging ownership. It compares the loaded
KlumCLI JAR's digest with the staged artifact. Separate processes run the
application entry point and exercise the explicit logging preset with its
runtime dependencies.
