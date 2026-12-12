// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.api.Application
import io.schelm.projection.CanvasConstructor
import io.schelm.renderexec.RunKey
import io.schelm.renderscript.FromBinding
import io.schelm.renderscript.Requires
import io.schelm.targets.pinned.ConfigMap

@Requires RenderView view
assert view.class.is(RenderView)
assert view.class.classLoader.is(Message.classLoader)
assert view.class.classLoader.is(model.class.classLoader)
assert !view.class.classLoader.is(this.class.classLoader)
assert RenderView.protectionDomain.codeSource.location == Message.protectionDomain.codeSource.location
assert RenderView.protectionDomain.codeSource.location != model.class.protectionDomain.codeSource.location
def supplierJar = new File(RenderView.protectionDomain.codeSource.location.toURI())
def applicationJar = new File(model.class.protectionDomain.codeSource.location.toURI())
assert supplierJar.name == 'projection-supplier-0.1.0.jar'
assert applicationJar.name == 'projection-application-0.1.0.jar'
assert applicationJar.parentFile == supplierJar.parentFile
assert supplierJar.parentFile.parentFile.name == System.getProperty('canvas.fixture.packageDigest')
assert view.application.is(model)
@Requires(Requires.DEFAULT_NAME) Message primary
assert view.message.is(primary)
assert view.borrowed.is(view.message)
@Requires('fixture/alternate') Message alternate
assert view.alternate.is(alternate)
assert !view.message.is(view.alternate)
assert view.label == 'alternate'
assert !this.class.classLoader.getResource('io/schelm/projection/compiler/CanvasTransform.class')
assert !this.class.classLoader.getResource('20_project_render.class')
assert RunKey.forType(Map.Entry).name() == 'type-bin/6a6176612e7574696c2e4d617024456e747279'

def constructor = RenderView.getConstructor(Message, Application, Message)
assert constructor.isAnnotationPresent(CanvasConstructor)
assert constructor.parameters.every { it.namePresent }
assert constructor.parameters*.name == ['alternate', 'application', 'message']
assert constructor.parameters[0].getAnnotation(Requires).value() == 'fixture/alternate'
assert constructor.parameters[0].getAnnotation(Requires).type().is(Message)
assert constructor.parameters[1].getAnnotation(FromBinding).value() == 'model'
assert constructor.parameters[2].getAnnotation(Requires).value() == Requires.DEFAULT_NAME
assert RenderView.getDeclaredField('message').isAnnotationPresent(Deprecated)
assert !constructor.parameters[2].isAnnotationPresent(Deprecated)

render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'projected' }
    data([message: view.text])
}
