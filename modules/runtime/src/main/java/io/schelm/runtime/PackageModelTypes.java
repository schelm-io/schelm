// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.runtime.KlumFactory;
import com.blackbuild.klum.ast.runtime.KlumKeyedModelObject;
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput;
import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.distribution.PreparedProduct;

import java.io.IOException;
import java.lang.annotation.AnnotationFormatError;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Map;

/** Inert checks of the original compiled roots and their generated Struct factories. */
public final class PackageModelTypes {
    private PackageModelTypes() {}

    public static void verifyPair(PreparedProduct application, PreparedProduct operator) throws IOException {
        var jars = new ArrayList<>(application.jars());
        jars.addAll(operator.jars());
        URL[] urls = new URL[jars.size()];
        for (int i = 0; i < urls.length; i++) urls[i] = jars.get(i).toURI().toURL();
        try (var loader = new URLClassLoader(urls, PackageModelTypes.class.getClassLoader())) {
            var app = Class.forName(application.descriptor().applicationType(), false, loader).asSubclass(Application.class);
            PackageRendererLoader.requireRootSource(app, application.role("applicationJar"), "applicationJar");
            structBuilder(app, loader);
            var environment = Class.forName(operator.descriptor().environmentType(), false, loader).asSubclass(Environment.class);
            PackageRendererLoader.requireRootSource(environment, operator.role("environmentJar"), "environmentJar");
            structBuilder(environment, loader);
            for (var contract : operator.descriptor().providesContracts().values()) {
                for (String type : contract.getTypes())
                    PackageRendererLoader.requireRootSource(Class.forName(type, false, loader),
                            operator.directory().resolve(contract.getJar()), "contract anchor");
            }
        } catch (ReflectiveOperationException | LinkageError | ClassCastException | AnnotationFormatError | TypeNotPresentException failure) {
            throw new IllegalArgumentException("Cannot link original Package roots, generated Struct factories or contract anchors", failure);
        }
    }

    public static Class<?> structBuilder(Class<?> type, ClassLoader loader) throws ReflectiveOperationException {
        if (type.isInterface() || Modifier.isAbstract(type.getModifiers()))
            throw new IllegalArgumentException("Expected a concrete Klum Schema: " + type.getName());
        var field = type.getField("Create");
        Class<?> factory = field.getType();
        Class<?> builder = Class.forName(type.getName() + "_DSL$Builder", false, loader);
        Class<?>[] parameters = KlumKeyedModelObject.class.isAssignableFrom(type)
                ? new Class<?>[]{String.class, Map.class, String.class} : new Class<?>[]{Map.class, String.class};
        if (builder.getAnnotation(GeneratedInput.Schema.class) == null
                || !Modifier.isStatic(field.getModifiers()) || field.getDeclaringClass() != type
                || !KlumFactory.BuilderFactoryProvider.class.isAssignableFrom(factory)
                || factory.getMethod("FromStruct", parameters).getReturnType() != type)
            throw new IllegalArgumentException("Package root requires its own generated Struct factory and Builder: " + type.getName());
        var source = type.getProtectionDomain().getCodeSource().getLocation();
        if (!source.equals(factory.getProtectionDomain().getCodeSource().getLocation())
                || !source.equals(builder.getProtectionDomain().getCodeSource().getLocation()))
            throw new IllegalArgumentException("Package root requires its own generated Struct factory and Builder: " + type.getName());
        return builder;
    }
}
