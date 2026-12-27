// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.DSL
import io.schelm.api.*
import io.schelm.renderer.AppOpPreparer
import io.schelm.renderexec.RunKey
import io.schelm.renderscript.Provides
import spock.lang.Specification

class AppOpPreparationSpec extends Specification {
    def 'only declared Provides methods are invoked once after the pair completes'() {
        given:
        def application = Source.Create.With { version '1' }
        def environment = Platform.Create.With('test') {}
        def loader = getClass().classLoader

        when:
        def result = AppOpPreparation.prepare(new Preparer(), new PackageMetadata('example', [:]),
            application, environment, loader)

        then:
        result.view().application.is(application)
        result.view().environment.is(environment)
        result.view().reads == 2
        def values = result.values().values().collectEntries { [(it.key()): it.value()] }
        values.keySet() == [RunKey.forType(Environment), new RunKey('example/application', Application)] as Set
        values[RunKey.forType(Environment)].is(environment)
        values[new RunKey('example/application', Application)].is(application)
    }

    static final class Preparer implements AppOpPreparer<Source, Platform> {
        @Override Object prepare(PackageMetadata metadata, Source application, Platform environment) {
            new PreparedView(application: application, environment: environment)
        }
    }

    static final class PreparedView {
        Source application
        Platform environment
        int reads

        @Provides Environment deployment() { ++reads; environment }

        @Provides(value = 'example/application', type = Application)
        Source source() { ++reads; application }

        String unusedGetter() { throw new AssertionError('unmarked access') }
    }
}

@DSL class Source extends Application {}
@DSL class Platform extends Environment {}
