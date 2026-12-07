// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderexec.RunKey

@Override
Set<RunKey<?>> provides() {
    Class<?> shadow
    new GroovyClassLoader(Message.classLoader).withCloseable { loader ->
        shadow = loader.parseClass('package bindingfixture.supplier; class Message {}', 'ShadowMessage.groovy')
    }
    assert shadow.name == Message.name
    assert !shadow.is(Message)
    assert !shadow.classLoader.is(Message.classLoader)
    assert RunKey.forType(shadow).name() == RunKey.forType(Message).name()
    [RunKey.forType(shadow), new RunKey<>('fixture/alternate', Message)] as Set
}

throw new AssertionError('declaration-control-body-executed')
