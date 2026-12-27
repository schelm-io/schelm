// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import com.blackbuild.klum.cli.CliHelp
import com.blackbuild.klum.cli.CliOnly
import com.blackbuild.klum.cli.CliSyntax
import com.blackbuild.klum.cli.KlumCli
import picocli.CommandLine

import java.util.function.Function
import java.util.function.Supplier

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

class EchoCli {
    static final KlumCli<EchoInvocation, EchoRequest> CLI = new KlumCli<>(
            'word-tool', 'word-tool 1', EchoInvocation, [echo: EchoRequest],
            { tree -> EchoInvocation.Create.FromStruct(tree) },
            { model -> [echo: model.echo] },
            { model -> [] })

    static void main(String[] args) {
        def out = new PrintWriter(System.out, true)
        def err = new PrintWriter(System.err, true)
        System.exit(run(args, out, err, { [:] }, EchoCli::handler))
    }

    static int run(String[] args, PrintWriter out, PrintWriter err, Supplier<Map<String, ?>> config,
                   Function<EchoRequest, KlumCli.Handler> handlers) {
        def prepared
        try {
            prepared = CLI.prepare(CLI.grammar(out, err), args, config, { bound -> })
        } catch (CommandLine.ParameterException | KlumCli.InputFailure | KlumValidationException ignored) {
            err.println('Invalid echo input; use --help')
            err.flush()
            return 2
        }
        if (prepared.present) CLI.dispatch(prepared.get(), out, err, handlers)
        return 0
    }

    static KlumCli.Handler handler(EchoRequest request) {
        return { PrintWriter out, PrintWriter err ->
            out.println(request.uppercase ? request.message.toUpperCase(Locale.ROOT) : request.message)
        } as KlumCli.Handler
    }
}
