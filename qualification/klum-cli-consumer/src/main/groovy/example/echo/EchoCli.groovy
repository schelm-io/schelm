// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import com.blackbuild.klum.cli.KlumCli
import picocli.CommandLine

import java.util.function.BiFunction
import java.util.function.Supplier

class EchoCli {
    static final KlumCli<EchoInvocation, EchoOperation> CLI = KlumCli.forSchema(
            'word-tool', 'word-tool 1', EchoInvocation, EchoOperation,
            { tree -> EchoInvocation.Create.FromStruct(tree) })

    static void main(String[] args) {
        def out = new PrintWriter(System.out, true)
        def err = new PrintWriter(System.err, true)
        System.exit(run(args, out, err,
                { [defaults: [:], inspect: ['target-name': 'jar'], audit: ['target-name': 'policy']] },
                EchoCli::handler))
    }

    static int run(String[] args, PrintWriter out, PrintWriter err, Supplier<Map<String, ?>> config,
                   BiFunction<String, EchoOperation, KlumCli.Handler> handlers) {
        def prepared
        try {
            prepared = CLI.prepare(CLI.grammar(out, err), args, config, { bound -> })
        } catch (CommandLine.ParameterException | KlumCli.InputFailure | KlumValidationException ignored) {
            err.println('Invalid word-tool input; use --help')
            err.flush()
            return 2
        }
        if (prepared.empty) return 0
        def completed = prepared.get()
        return CLI.dispatch(completed, out, err, { selected -> handlers.apply(completed.command(), selected) })
    }

    static KlumCli.Handler handler(String command, EchoOperation selected) {
        return { PrintWriter out, PrintWriter err ->
            def root = selected.invocation
            switch (command) {
                case 'echo':
                    def request = selected as EchoRequest
                    String messages = request.messages.join(' ')
                    if (request.uppercase) messages = messages.toUpperCase(Locale.ROOT)
                    out.println(messages + request.suffixes.join(''))
                    return 0
                case 'status':
                    out.println("status ${root.workspace} ${root.dryRun} [${root.label}] ${root.defaults.zone}")
                    return 7
                case 'inspect':
                case 'audit':
                    def request = selected as InspectRequest
                    out.println("$command ${request.target} ${root.workspace} ${root.dryRun} [${root.label}] ${root.defaults.zone}")
                    err.println("diagnostic $command")
                    return 0
                default:
                    throw new IllegalStateException("Missing handler for $command")
            }
        } as KlumCli.Handler
    }
}
