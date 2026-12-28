// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.ast.DSL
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
@CliHelp('Print messages in order.')
class EchoRequest {
    @CliHelp('Messages to print.')
    @CliSyntax(position = 0)
    List<String> messages

    @CliHelp('Append one suffix.')
    @CliSyntax(options = ['-s', '--suffix'])
    List<String> suffixes

    @CliHelp('Convert the messages to uppercase.')
    @CliSyntax(options = ['-a', '--uppercase'])
    boolean uppercase

    @CliOnly String label

    @Validate
    void validMessages() {
        assert !messages.empty && messages.every { !it.isBlank() }: 'Supply at least one message, with no blank messages'
    }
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
            String messages = request.messages.join(' ')
            if (request.uppercase) messages = messages.toUpperCase(Locale.ROOT)
            out.println(messages + request.suffixes.join(''))
        } as KlumCli.Handler
    }
}
