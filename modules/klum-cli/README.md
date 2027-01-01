# KlumCLI

KlumCLI turns trusted, compiled KlumAST Schemas into a picocli command tree.
Use it to derive options and help, bind matched values and complete one typed
invocation before creating application services. The Engine publishes the
ordinary JVM library as `io.schelm:klum-cli` at its root Takt version.
The [ScHelm application adapter](../cli/README.md#invocation-schema) uses the
same version.

## Author a command

Use Java 21, Groovy 5.1.3 and KlumAST 4.3.0-rc.2. Add the staged
`io.schelm:klum-cli:<engine-version>` library, Groovy, and the KlumAST
compiler to the Groovy compilation classpath. The complete [independent
Schema build](../../qualification/klum-cli-consumer/schema/build.gradle) and
[launcher](../../qualification/klum-cli-consumer/src/main/groovy/example/echo/EchoCli.groovy)
show the dependency setup and the application entry point.
Enable [Groovydoc capture](#author-help-in-the-schema) in the Schema producer
so the published Schema carries the authored help text.

```groovy
@DSL
class EchoInvocation {
    /** Print one message. */
    @CliCommand EchoRequest echo
}

@DSL
class EchoRequest {
    /** Message to print. */
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String message

    /** Convert the message to uppercase. */
    boolean uppercase

    @CliOnly String label
}

def cli = KlumCli.forSchema('word-tool', 'word-tool 1', EchoInvocation, EchoRequest,
        { tree -> EchoInvocation.Create.FromStruct(tree) })

def request = cli.prepare(['echo', 'hello', '--uppercase', '--label='] as String[], out, err)
if (request.present) {
    cli.dispatch(request.get(), out, err, { EchoRequest selected ->
        { PrintWriter output, PrintWriter diagnostic ->
            output.println(selected.uppercase ? selected.message.toUpperCase(Locale.ROOT) : selected.message)
            return 0
        } as KlumCli.Handler
    })
}
```

With caller-supplied writers, this prints `HELLO` to `out`.
`echo --help` prints the description and generated syntax, and
`prepare` returns empty before any Model construction.
The [documentary test](src/test/groovy/com/blackbuild/klum/cli/KlumCliSpec.groovy)
*“a compiled Echo Schema supplies generated help and a typed request”* checks
the help and typed result.

Declare a command on a direct admitted field of the invocation Schema. The
field's Struct name is the canonical command and config key. Use
`@Struct.Name` for a deliberate structural spelling. `@CliCommand(aliases = 'verify')`
adds an argv spelling for the same command, so both forms use the same
completed field and `completed.command()` value. Two fields of the same
request type can declare two independent commands. Command spellings start
with an ASCII letter and can contain ASCII letters, digits and hyphens.
Command declarations must be on the invocation type. Its inherited config
inputs, options and shared scopes are supported. Alias spellings must be unique
among command names and root Struct input names, including construction keys,
config-only operations and virtual inputs. The grammar reserves compiled
root operation spellings even when Struct later rejects a candidate signature
or selects another overload.
Inherited root options and reserved help and version options participate in
grammar collision checks.

A request can refer to its owning invocation through KlumAST `@Owner`.
`dispatch` checks cancellation before calling the application's handler factory,
passes the caller's writers to the handler, flushes them on return and returns
the handler's integer. The application owns service lifetime, exit status and
error reporting. Picocli and KlumAST exceptions can include supplied values,
so choose the diagnostics exposed to your callers.

### Dispatch a command and return status

The [finished word-tool Schema](../../qualification/klum-cli-consumer/schema/src/main/groovy/example/echo/EchoInvocation.groovy)
declares `@CliCommand(aliases = 'st') StatusRequest status`. Its status handler reads
typed global options and the shared defaults through the request's owner.
The [documentary test](src/test/groovy/com/blackbuild/klum/cli/CommandOccurrenceSpec.groovy)
“status and st share the completed occurrence and return the handler status”
executes both argv forms. The status portion of the callable uses a config
supplier returning `[defaults: [:]]`.

```groovy
def completed = cli.prepare(cli.grammar(out, err), argv as String[], config, {}).get()
int status = cli.dispatch(completed, out, err, { selected ->
    { PrintWriter stdout, PrintWriter stderr ->
        def root = selected.invocation
        stdout.println("status ${root.workspace} ${root.dryRun} [${root.label}] ${root.defaults.zone}")
        return 7
    } as KlumCli.Handler
})
```

Both `word-tool --label= status` and `word-tool st --label=` print
`status . false [] local`, leave stderr empty and return exit status 7
from the installed launcher. Run `word-tool verify --workspace=east --target=jar`
to select the `inspect` occurrence. It prints `inspect jar east false [default] local`
and writes `diagnostic inspect` to stderr. `audit` uses its own config and
its own help description even though it also holds an `InspectRequest`.

### Author help in the Schema

Write an ordinary Groovydoc comment on each command field that needs its own
description. Put shared request documentation on the type and option help on
request members. On a field, `@CliHelp` supplies intentional terminal wording.
KlumCLI uses that override first, then the field's retained prose, then the
request type's summary. Alias help uses the canonical occurrence's description.

Use a field override when the terminal needs a shorter description.

```groovy
/** Inspect one target and show contextual details for interactive users. */
@CliHelp('Inspect interactively.')
@CliCommand(aliases = 'verify')
InspectRequest inspect
```

The [documentary test](src/test/groovy/com/blackbuild/klum/cli/CommandOccurrenceSpec.groovy)
“intentional field help takes precedence over the request type and is shared
by the alias” checks the wording `Inspect interactively.` for both `inspect`
and `verify`.

Apply the published `com.blackbuild.annodocimal.groovy-plugin` at version
`1.0.2` in the Schema producer to enable Groovydoc input. The matched KlumAST
`4.3.0-rc.2` compiler dependency brings the global AnnoDocimal capture provider
onto that compilation's classpath. Where the compiler does not supply it,
add `com.blackbuild.annodocimal:anno-docimal-global-ast:1.0.2` to the Schema
compile classpath for global capture. The
[producer settings](../../qualification/klum-cli-consumer/schema/settings.gradle)
resolve the published plugin implementation from Maven Central.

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
- `@CliScope` exposes an
  owned shared bundle as a named help section and inherits its options into
  each command. Root options can appear before or after a command.
- For a typed virtual setter, supply a mapping decoder through the
  `grammar` overload. The decoder accepts the argv token and returns a Struct
  mapping or throws `IllegalArgumentException` to signal invalid input.
- The extended `prepare` overload takes a supplier of an explicit root Struct
  mapping. Supply command inputs under their canonical Struct name. KlumCLI checks
  `@CliOnly` when admitting config, then places matched argv values over that
  map before applying Schema defaults. An explicit `false` or empty string is
  supplied input. The caller chooses any config source and file format.
  Matched values record their provenance by Struct pointer, for example
  `/workspace`, `/defaults/zone` or `/inspect/target-name`.
- A Struct input rejected during admission or payload decoding, such as an unknown
  config member, produces `KlumCli.InputFailure`. Its message identifies the
  affected member when available. The original exception is available as the cause for
  deliberate diagnostics. Schema validation, factory faults and failures inside
  an invoked setter or handler retain their own exception types.
- KlumCLI completes the root once, then verifies root constraints, present
  shared scopes declared with `@CliScope`, and the selected subtree. An omitted
  optional scope has no value to verify. Use KlumAST required constraints for
  mandatory scopes. Dormant requests can retain findings on
  missing inputs. A failing constraint on a supplied direct dormant field
  or a supplied member of its `@CliScope` bundle blocks dispatch. Help, version
  and argv syntax failures bypass config, completion and handler allocation.

### Repeat options and accept variadic operands

A `List<String>` option consumes one element per occurrence. Occurrences
using any of its aliases contribute in argv order. A positional
`List<String>` starts at its declared position and consumes the remaining
operands. Make it the last positional in the command. It accepts zero or
more operands, or one or more with `@Struct.Required`.

```groovy
@DSL
class CheckRequest {
    /** Products to check. */
    @CliSyntax(position = 0)
    List<String> products

    /** Expression to evaluate. */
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

The example declares `@CliCommand CheckRequest check` in its root Schema,
as in the [documentary test](src/test/groovy/com/blackbuild/klum/cli/KlumCliSpec.groovy)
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
export ORG_GRADLE_PROJECT_schelmEngineVersion="$(./gradlew --console=plain -q :printVersion)"
./gradlew "-Dmaven.repo.local=$stage" :klum-cli:publishToMavenLocal
bash qualification/qualify-klum-cli.sh "$stage"
```

The script publishes the Schema separately, then compiles the launcher against
the finished Schema and KlumCLI Maven modules. The callable check covers
packaged help, version, typed dispatch, invalid inputs, lazy handlers and
host logging ownership. It checks the CodeSource and digest of each of the
three JARs. The script compiles the Schema in a disposable producer directory
and removes that directory before exercising the installed help. It checks
canonical and alias help, distinct occurrence descriptions, and option prose.
Separate processes also check the launcher's nonzero status and exercise the
explicit logging preset with its runtime dependencies.
