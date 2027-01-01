#!/usr/bin/env python3
"""Build once, then run independently compiled Operations products against the installed CLI."""
import argparse
from contextlib import contextmanager, ExitStack
import copy
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import mkdtemp
from zipfile import ZipFile

import yaml
from jsonschema import Draft4Validator, Draft202012Validator


ROOT = Path(__file__).resolve().parents[1]
GROUP = "example.records.qualification"
API = "records.AuditFacts"
ENDPOINT_VIEW = "records.EndpointView"
CONTRACT = "records.audit"
ORDERS_VERSION = "2.0.0-rc.1"
STOCK_ORDERS_VERSION = "3.0.0-rc.1"
STOCK_ORDERS_PATCH = "3.0.1-rc.1"
REFERENCE_OPS_VERSION = "0.1.0-SNAPSHOT"
UPGRADE_VERSION = "2.0.0-rc.1"
HEADER = "// SPDX-License-Identifier: Apache-2.0\n"
APP_SCRIPT = """import io.schelm.manifests.kubernetes.configuration.ConfigMap
import io.schelm.binding.Requires
import records.AuditFacts

@Requires('records/primary') AuditFacts primary
String applicationName = model.name
String endpoint = primary.host
render(ConfigMap) {
    metadata { name applicationName }
    data([host: endpoint])
}
"""


def digest(data):
    return hashlib.sha256(data).hexdigest()


def write_yaml(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(yaml.safe_dump(value, sort_keys=False))


def definition(kind, identity, version, root):
    return dict(kind=kind, id=identity, version=version, type=root)


def project(args, name, version, source, dependencies=(), product=None, contract_version="1.0", joint=True,
            canvas=False, retain_names=True, documentation=False, java_view=False):
    directory = args.output / "producers" / f"{name}-{version}"
    directory.mkdir(parents=True)
    (directory / "settings.gradle").write_text(f"""
pluginManagement {{
    repositories {{
        mavenLocal {{ content {{ includeGroup 'io.schelm'; includeGroup 'io.schelm.package' }} }}
        gradlePluginPortal()
    }}
}}
dependencyResolutionManagement {{
    repositories {{
        mavenLocal {{ content {{ includeGroup 'io.schelm'; includeGroup '{GROUP}' }} }}
        mavenCentral()
    }}
}}
rootProject.name = '{name}'
""")
    plugins = """
    id 'com.blackbuild.convention.groovy' version '4.3.0-rc.2'
    id 'com.blackbuild.klum-ast-schema' version '4.3.0-rc.2'
    id 'maven-publish'
"""
    if product:
        plugins += f"    id 'io.schelm.package' version '{args.engine}'\n"
    build = f"""
plugins {{{plugins}}}
group = '{GROUP}'
version = '{version}'
groovyDependencies {{ groovyVersion = '5.1.3' }}
java {{ toolchain {{ languageVersion = JavaLanguageVersion.of(21) }} }}
dependencies {{
    spock 'org.spockframework:spock-core:2.4-groovy-5.0'
    api 'io.schelm:schelm-api:{args.engine}'
"""
    for dependency in dependencies:
        build += f"    implementation '{dependency}'\n"
    if canvas:
        build += f"    compileOnly 'io.schelm:schelm-projection-runtime:{args.engine}'\n"
        build += f"    compileOnly 'io.schelm:schelm-projection-compiler:{args.engine}'\n"
    build += "}\n"
    if documentation:
        build += """
apply plugin: 'com.blackbuild.annodocimal.groovy-plugin'
"""
    if java_view:
        java = directory / "src/main/java/records/supplier"
        java.mkdir(parents=True)
        shutil.copyfile(ROOT / "qualification/fixtures/RecordsSelection.java", java / "RecordsSelection.java")
        build += """
dependencies {
    compileOnly 'com.blackbuild.annodocimal:anno-docimal-annotations:1.0.2'
    annotationProcessor 'com.blackbuild.annodocimal:anno-docimal-apt:1.0.2'
}
tasks.named('compileJava') { options.compilerArgs.add('-parameters') }
"""
    if not documentation or not retain_names:
        build += f"tasks.named('compileGroovy') {{ groovyOptions.parameters = {str(retain_names).lower()} }}\n"
    if documentation and retain_names:
        build += """
tasks.register('verifyDocumentationCapture') {
    doLast {
        def compiler = tasks.named('compileGroovy').get()
        assert pluginManager.hasPlugin('com.blackbuild.annodocimal.groovy-plugin')
        assert compiler.groovyOptions.optimizationOptions.get('groovydoc')
        assert compiler.groovyOptions.parameters
        def providers = compiler.classpath.files.findAll { it.name == 'anno-docimal-global-ast-1.0.2.jar' }
        assert providers.size() == 1
        def provider = providers.first()
        new java.util.jar.JarFile(provider).withCloseable { jar ->
            def service = jar.getJarEntry('META-INF/services/org.codehaus.groovy.transform.ASTTransformation')
            def capture = 'com.blackbuild.annodocimal.global.ast.InlineJavadocsGlobalTransformation'
            assert service != null
            def transformations = jar.getInputStream(service).withCloseable { it.getText('UTF-8').readLines() }
            assert transformations.contains(capture)
            println "Documentation capture: ${provider.name} supplies ${capture}"
        }
    }
}
"""
    (directory / "src/main/groovy").mkdir(parents=True)
    (directory / "src/main/groovy/Models.groovy").write_text(HEADER + source)
    if product:
        app = product["kind"] == "application"
        root = product["type"]
        role = "application" if app else "environment"
        contract = f"{GROUP}:records-contract:{contract_version}"
        extra_roots = product.get("fragments", {})
        root_types = [root] + [fragment["type"] for fragment in extra_roots.values()]
        catalog = product.get("catalog")
        if catalog:
            root_types.append(catalog)
        body_types = [] if app else [root] + [fragment["type"] for fragment in extra_roots.values() if fragment["keyed"]]
        quoted = lambda names: ", ".join(f"'{name}'" for name in names)
        preparation = "[mode: 'joint', type: 'records.apps.Preparer']" if joint else "[mode: 'trivial']"
        if product.get("views"):
            rows = ["[" + ", ".join(f"{key}: '{value}'" for key, value in view.items()) + "]" for view in product["views"]]
            preparation = preparation[:-1] + f", views: [{', '.join(rows)}]]"
        owner = "preparationOwner files(tasks.named('jar'))" if joint else ""
        build += f"""
dependencies {{
    bundled files(tasks.named('jar'))
    {role}Owner files(tasks.named('jar'))
}}
configurations.bundled.extendsFrom(configurations.implementation, configurations.runtimeOnly)
klumSchema.jsonSchema {{
    rootTypes.addAll({quoted(root_types)})
    {f"bodyRootTypes.addAll({quoted(body_types)})" if body_types else ""}
}}
tasks.named('jar') {{
    dependsOn tasks.named('generateKlumJsonSchema')
    from(klumSchema.jsonSchema.outputDirectory) {{ include '*.schema.json'; into 'META-INF/schelm/json-schema' }}
}}
schelmPackage {{
    artifactId = '{name}-package'
    packageVersion = '{product["version"]}'
    def schema = [kind: '{product["kind"]}', id: '{product["id"]}', roots: [{role}: [type: '{root}']]]
"""
        anchors = quoted(product.get("anchors", [API]))
        shared = f"['{CONTRACT}': [artifact: '{contract}', types: [{anchors}]]]"
        if app:
            declare_contract = product.get("declareContract", True)
            if declare_contract and contract_version is not None:
                build += f"""
    contractRequirements = {shared}
    contractCompileClasspath(configurations.compileClasspath)
"""
            elif contract_version is not None:
                build += f"    project.dependencies.add('compileOnly', '{contract}')\n"
            if catalog:
                build += f"""    schema.inputs = [catalog: [type: '{catalog}', jar: 'lib/{name}-{version}.jar', required: false]]
"""
            build += f"""
    schema.preparation = {preparation}
    schema.renderer = [script: [:]]
    schema.scripts = [directory: 'render', entries: ['records.render.groovy']]
    descriptor = schema
}}
dependencies {{
    {owner}
    compileOnly 'io.schelm:schelm-runtime:{args.engine}'
    targetLibraries 'io.schelm:schelm-manifests-kubernetes:{args.manifests}'
}}
schelmRender {{ ideGdsl = true }}
"""
            scripts = directory / "src/main/render"
            scripts.mkdir(parents=True)
            (scripts / "records.render.groovy").write_text(product.get("script", HEADER + (APP_SCRIPT if joint and declare_contract else '''
import io.schelm.manifests.kubernetes.configuration.ConfigMap
String applicationName = model.name
render(ConfigMap) { metadata { name applicationName } }
''')))
        else:
            if extra_roots:
                build += f"    schema.roots.environment.stageOverrideMembers = {product['overrides']!r}\n"
                build += "    schema.roots.fragments = [\n"
                for alias, fragment in extra_roots.items():
                    build += (f"        {alias}: [role: '{fragment['role']}', type: '{fragment['type']}', "
                              f"jar: 'lib/{name}-{version}.jar'],\n")
                build += "    ]\n"
            build += f"""
    contractExports = {shared}
    descriptor = schema
}}
"""
    (directory / "build.gradle").write_text(HEADER + build)
    gradle = [ROOT / "gradlew", "-p", directory, "--max-workers=2", f"-Dmaven.repo.local={args.repository}"]
    # On a cold cache the Java producer must resolve the public, pinned processor.
    if not java_view or args.offline:
        gradle.append("--offline")
    if not retain_names:
        run(args, f"{name}-{version}-producer-reject", *gradle, "verifyPackageAssembly", expected=1,
            contains=("requires retained input names",), render_failure=False)
        return directory / "build/distributions" / f"{name}-package-{product['version']}.zip"
    tasks = ["verifyDocumentationCapture"] if documentation else []
    tasks += ["publishToMavenLocal"]
    if product and app:
        tasks += ["generateRenderGdsl"]
    run(args, f"{name}-{version}-build", *gradle, *tasks)
    if not product:
        return args.repository.joinpath(*GROUP.split("."), name, version, f"{name}-{version}.jar")
    filename = f"{name}-package-{product['version']}.zip"
    return args.repository.joinpath(*GROUP.split("."), f"{name}-package", product["version"], filename)


def run(args, label, *command, expected=0, contains=(), render_failure=True, environment=None, cwd=None):
    working_directory = cwd or args.output
    result = subprocess.run(command, cwd=working_directory, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                            timeout=360, env=environment)
    (args.output / f"{label}.stdout").write_bytes(result.stdout)
    (args.output / f"{label}.stderr").write_bytes(result.stderr)
    with (args.output / "commands.jsonl").open("a") as log:
        log.write(json.dumps(dict(label=label, cwd=str(working_directory), command=list(map(str, command)),
                                  status=result.returncode)) + "\n")
    assert result.returncode == expected, (label, result.returncode, result.stderr.decode(errors="replace")[-2000:])
    if expected and render_failure:
        assert not result.stdout
    for token in contains:
        assert token.encode() in result.stderr, (label, token, result.stderr)
    return result.stdout


def app_source(audit, use_supplier=True):
    check = """
        def records = bindings.view(RecordsView, 'records')
        def primaryRecords = bindings.view(RecordsView, 'primaryRecords')
        assert records.is(bindings.view(RecordsView, 'records'))
        assert records.source.is(app.records)
        assert primaryRecords.source.is(app.primaryRecords)
        assert selected.facts.values().any { it.is(records.audit) }
        assert primaryRecords.audit.is(primary)
        assert records.class.is(primaryRecords.class)
        assert Checked.constructions == 1 && records.order == 1 && primaryRecords.order == 2 && RecordsView.constructions == 2
        assert new File(records.class.protectionDomain.codeSource.location.toURI()).name == 'records-supplier-2.0.jar'
        RecordsSupplier.checkArchive(records.audit)
        if (app.checkDedicatedArchive) {
            RecordsSupplier.checkArchive(bindings.require('dedicatedArchive', 'dedicatedArchive', null, AuditFacts, null))
        }
""" if audit else ""
    supplier_import = "import records.supplier.RecordsSupplier" if use_supplier else ""
    if audit:
        supplier_import += "\nimport records.supplier.RecordsSettings\nimport records.supplier.RecordsView"
    supplier_witness = f"assert RecordsSupplier.release() == '{'2.0' if audit else '1.0'}'" if use_supplier else ""
    sources = "RecordsSettings records\n    RecordsSettings primaryRecords\n    boolean checkDedicatedArchive" if audit else ""
    selection = """def checked = bindings.view(Checked)
        assert checked.is(bindings.view(Checked)) && checked.application.is(app)
        assert checked.auxiliary.is(selected.facts.unrelated)
        assert checked.class.protectionDomain.codeSource.location == app.class.protectionDomain.codeSource.location
        AuditFacts primary = checked.primary()""" if audit else (
            "AuditFacts primary = bindings.require('database', 'database', null, AuditFacts, 'orders.database')")
    constructor = """final Orders application
    final KafkaFacts auxiliary
    static int constructions
    /**
     * @param database PostgreSQL storage for completed orders.
     */
    Checked(@FromModel Orders application, @Requires('orders.database') AuditFacts database,
            @Requires('unrelated') KafkaFacts auxiliary) {
        assert !Boolean.getBoolean('schelm.qualify.noSelectedConstruction')
        constructions++
        this.application = application
        this.fact = database
        this.auxiliary = auxiliary
    }""" if audit else "Checked(AuditFacts fact) { this.fact = fact }"
    return f"""package records.apps
import com.blackbuild.klum.ast.DSL
import io.schelm.api.*
import io.schelm.renderer.JointPreparer
import io.schelm.renderer.PreparedValueProvider
import io.schelm.renderexec.PreparedValues
import io.schelm.renderexec.RunKey
import io.schelm.binding.*
import jakarta.validation.constraints.NotBlank
import records.AuditFacts
{supplier_import}

@DSL class Orders extends Application {{
    @NotBlank String name
    {sources}
}}

final class Preparer implements JointPreparer<Orders, Environment> {{
    Object prepare(PackageMetadata metadata, Orders app, Environment selected, FactBindings bindings) {{
        {selection}
        assert selected.facts.values().any {{ it.is(primary) }}
        assert primary.class.packageName == selected.class.packageName
        assert primary.class.protectionDomain.codeSource.location == selected.class.protectionDomain.codeSource.location
        assert AuditFacts.is(Class.forName(AuditFacts.name, false, Thread.currentThread().contextClassLoader))
        assert new File(AuditFacts.protectionDomain.codeSource.location.toURI()).name == 'records-contract-1.0.jar'
        {supplier_witness}
        {check}
        {"checked" if audit else "new Checked(primary)"}
    }}
}}

final class Checked implements PreparedValueProvider {{
    private final AuditFacts fact
    {constructor}

    AuditFacts primary() {{ fact }}

    @Override List<PreparedValues.Value> providedValues() {{
        [new PreparedValues.Value(new RunKey<AuditFacts>('records/primary', AuditFacts), primary(), 'primary')]
    }}
}}
"""


def ops_source(package, root, group, attribute, member, *, admission_probe=False):
    aliased = package == "a1"
    publication = "@Provides(type = AuditFacts, from = 'keys')\n" if aliased else ""
    probe_import = "import records.EndpointView\n" if admission_probe else ""
    probe_interface = " implements EndpointView" if admission_probe else ""
    if admission_probe:
        publication += """@Provides(type = EndpointView, from = 'keys')
@Provides(type = GroovyObject, from = 'keys')
@Provides(type = Object, from = 'keys')
"""
    description = """@DSL abstract class DescribedEndpoint extends AuditFacts {
    String description
}

""" if aliased else ""
    superclass = "DescribedEndpoint" if aliased else "AuditFacts"
    keys = """    List<String> keys
    boolean failDescription

    @Override
    String getDescription() {
        if (failDescription) throw new IllegalStateException('Archived description tripwire')
        super.getDescription()
    }
""" if aliased else ""
    pending = """
@DSL
@Provides(type = AuditFacts, from = 'possibleKey')
class PendingEndpoint extends AuditFacts {
    String host
    String getPossibleKey() { throw new AssertionError('Inspection invoked an unsupported publication selector') }
}
""" if aliased else ""
    pending_member = "    PendingEndpoint pending\n" if aliased else ""
    deferred = "    String deferredHandle\n    PendingEndpoint deferred\n" if aliased else ""
    deferred_entry = "if (deferred != null) entries.add(FactEntry.model(deferredHandle, deferred, ['deferred']))" if aliased else ""
    entry = (f"FactEntry.model(key, fact, ['{member}', key])" if aliased
             else f"FactEntry.named(key, fact, ['{member}', key], AuditFacts)")
    return f"""package records.ops.{package}
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import jakarta.validation.constraints.NotBlank
import io.schelm.api.*
import io.schelm.binding.Provides
import records.AuditFacts
{probe_import}
{description}{publication}@DSL class Endpoint extends {superclass}{probe_interface} {{
    @Key String inventoryKey
{keys}    @NotBlank String {attribute}
}}
{pending}

@DSL class {group} implements FactProvider {{
    Map<String, Endpoint> {member}
{deferred}

    Iterable<FactEntry> factEntries() {{
        def entries = {member}.collect {{ key, fact -> {entry} }}
        {deferred_entry}
        entries
    }}
}}

@DSL class {root} extends Environment {{
    {group} inventory
    {group} local
    KafkaFacts unrelated
{pending_member}

    protected Map<String, FactProvider> factGroups() {{ [inventory: inventory, local: local] }}
}}
"""


def contract_source(attribute):
    return f"""package records
import com.blackbuild.klum.ast.DSL
import io.schelm.api.Fact
interface EndpointView {{ String getHost() }}
@DSL abstract class AuditFacts extends Fact {{
    abstract String get{attribute.capitalize()}()
}}
"""


def build_records_supplier(args, version, contract, dependencies=(), *, canvas=True, java_view=False):
    supplier_view = f"""
@DSL class RecordsSettings {{ String publicationKey }}

@Canvas final class RecordsView {{
    @Donor @FromModel RecordsSettings source
    /** Storage selected by this Records integration. */
    @Donor @Requires(from = 'publicationKey') {contract.rsplit('.', 1)[1]} audit
    static int constructions
    @From({{ RecordsView.countView(source) }}) Integer order

    private static Integer countView(RecordsSettings source) {{
        assert source != null
        assert !Boolean.getBoolean('schelm.qualify.noSelectedConstruction')
        ++constructions
    }}
}}
""" if canvas else ""
    audit = f"""
    static void checkArchive({contract.rsplit('.', 1)[1]} fact) {{
        if (!fact.host.startsWith('archive.')) throw new IllegalArgumentException('Archive endpoint policy')
    }}
""" if canvas else ""
    return project(args, "records-supplier", version, f"""package records.supplier
import {contract}
import com.blackbuild.klum.ast.DSL
import io.schelm.binding.*
{"import io.schelm.projection.*" if canvas else ""}
final class RecordsSupplier {{
    static String release() {{ '{version}' }}
    {audit}
}}
{supplier_view}
""", dependencies, canvas=canvas, documentation=canvas, java_view=java_view)


def prepare_products(args):
    c1 = project(args, "records-contract", "1.0", contract_source("host"))
    c2 = project(args, "records-contract", "2.0", contract_source("address"))
    assert digest(c1.read_bytes()) != digest(c2.read_bytes())
    shared = [f"{GROUP}:records-contract:1.0"]
    build_records_supplier(args, "1.0", API, shared, canvas=False)
    build_records_supplier(args, "2.0", API, shared, java_view=True)

    application = {}
    order_views = [dict(type="records.apps.Checked"),
                   dict(type="records.supplier.RecordsView", mount="records", sourceMember="records"),
                   dict(type="records.supplier.RecordsView", mount="primaryRecords", sourceMember="primaryRecords"),
                   dict(type="records.supplier.RecordsSelection", mount="recordsSelection", sourceMember="primaryRecords")]
    for name, app_version, supplier in [("orders", ORDERS_VERSION, "2.0"), ("billing", "1.0", "1.0")]:
        info = definition("application", name, app_version, "records.apps.Orders")
        if name == "orders":
            info["views"] = order_views
        application[name] = project(args, name, app_version, app_source(name == "orders"),
                                    [f"{GROUP}:records-supplier:{supplier}", f"{GROUP}:records-contract:1.0"],
                                    info, documentation=name == "orders")
        with ZipFile(application[name]) as archive:
            descriptor = yaml.safe_load(archive.read("package.yaml"))
            requirement = descriptor["requiresContracts"][CONTRACT]
            assert requirement == dict(artifact=f"{GROUP}:records-contract:1.0", sha256=digest(c1.read_bytes()), types=[API])
            assert f"lib/records-supplier-{supplier}.jar" in descriptor["jars"]
            assert not any("records-contract" in name or "operator" in name for name in descriptor["jars"])
            assert archive.read("render/records.render.groovy") == (HEADER + APP_SCRIPT).encode()
            if name == "orders":
                assert descriptor["preparation"]["views"] == [
                    dict(view, jar=descriptor["preparation"]["jar"] if index == 0 else "lib/records-supplier-2.0.jar")
                    for index, view in enumerate(order_views)]
                supplier_jar = args.repository.joinpath(*GROUP.split("."), "records-supplier/2.0/records-supplier-2.0.jar")
                assert archive.read("lib/records-supplier-2.0.jar") == supplier_jar.read_bytes()
                for member in (descriptor["preparation"]["jar"], "lib/records-supplier-2.0.jar"):
                    with ZipFile(io.BytesIO(archive.read(member))) as implementation:
                        assert not any(name.endswith((".groovy", ".java")) for name in implementation.namelist())
        gdsl = list((args.output / "producers" / f"{name}-{app_version}" / "build").rglob("schelm-render.gdsl"))
        assert len(gdsl) == 1 and "def environmentType = 'io.schelm.api.Environment'" in gdsl[0].read_text()

    frozen = application["orders"].read_bytes()
    bad_metadata = dict(definition("application", "orders", ORDERS_VERSION, "records.apps.Orders"), views=order_views)
    application["no-retained-names"] = project(args, "no-retained-names", ORDERS_VERSION, app_source(True),
        [f"{GROUP}:records-supplier:2.0", f"{GROUP}:records-contract:1.0"], bad_metadata, retain_names=False, documentation=True)
    operators = {}
    for name, identity, version, root, group, member, contract_version in [
            ("a1", "standard-ops", "1.0", "StandardStage", "Databases", "databases", "1.0"),
            ("b1", "team-ops", "1.0", "TeamStage", "TeamServices", "services", "1.0"),
            ("a2", "standard-ops", UPGRADE_VERSION, "RegionStage", "RegionalServices", "regional", "1.0"),
            ("c2", "future-ops", "2.0", "FutureStage", "FutureServices", "services", "2.0")]:
        source = ops_source(name, root, group, "host" if contract_version == "1.0" else "address", member)
        qualified = f"records.ops.{name}.{root}"
        info = definition("operations", identity, version, qualified)
        package = project(args, name, version, source, [f"{GROUP}:records-contract:{contract_version}"],
                          info, contract_version)
        with ZipFile(package) as archive:
            descriptor = yaml.safe_load(archive.read("package.yaml"))
            offer = descriptor["providesContracts"][CONTRACT]
            assert archive.read(offer["jar"]) == (c1 if contract_version == "1.0" else c2).read_bytes()
            owner = descriptor["roots"]["environment"]
            assert owner["type"] == qualified
            with ZipFile(io.BytesIO(archive.read(owner["jar"]))) as implementation:
                assert f"records/ops/{name}/Endpoint.class" in implementation.namelist()
        operators[name] = (package, info, member)
    assert application["orders"].read_bytes() == frozen
    application["inventory-only"] = project(args, "inventory-only", ORDERS_VERSION, app_source(False),
                [f"{GROUP}:records-supplier:1.0", f"{GROUP}:records-contract:1.0"],
                definition("application", "orders", ORDERS_VERSION, "records.apps.Orders"), joint=False)
    unadmitted = definition("application", "orders", ORDERS_VERSION, "records.apps.Orders")
    unadmitted["declareContract"] = False
    application["unadmitted"] = project(args, "unadmitted", ORDERS_VERSION, app_source(False, use_supplier=False),
                                        product=unadmitted)
    with ZipFile(application["unadmitted"]) as archive:
        descriptor = yaml.safe_load(archive.read("package.yaml"))
        assert not descriptor.get("requiresContracts")
        assert not any("records-contract" in name for name in descriptor["jars"])
    reject_alternate_variant(args, c1)
    return application, operators, frozen


def exercise_contract_admission(args, archived, thin):
    """Run the same finished Application and Operator through both Engine layouts."""
    app_info = definition("application", "orders", ORDERS_VERSION, "records.apps.Orders")
    ops_info = definition("operations", "admission-ops", "1.0", "records.ops.a1.StandardStage")
    for product in (app_info, ops_info):
        product["anchors"] = [API, ENDPOINT_VIEW]
    contract = f"{GROUP}:records-contract:1.0"
    application_source = app_source(False, use_supplier=False).replace("import records.AuditFacts",
        "import records.AuditFacts\nimport records.EndpointView").replace("        new Checked(primary)", """
        switch (app.name) {
            case 'built-in':
                assert bindings.require('probe', 'unrelated', null, KafkaFacts, 'unrelated').is(selected.facts.unrelated)
                break
            case 'matched-interface':
                assert !Fact.isAssignableFrom(EndpointView)
                assert EndpointView.is(Class.forName(EndpointView.name, false, Thread.currentThread().contextClassLoader))
                assert EndpointView.protectionDomain.codeSource.location == AuditFacts.protectionDomain.codeSource.location
                assert bindings.require('probe', 'database', null, EndpointView, 'orders.database').is(primary)
                break
            case 'shaded-dependency':
                assert selected.factInventory(null).advertising(GroovyObject).any { it.fact().is(primary) }
                bindings.require('probe', 'database', null, GroovyObject, 'orders.database')
                break
            case 'jdk':
                assert selected.factInventory(null).advertising(Object).any { it.fact().is(primary) }
                bindings.require('probe', 'database', null, Object, 'orders.database')
                break
        }
        new Checked(primary)""")
    operator_source = ops_source("a1", "StandardStage", "Databases", "host", "databases", admission_probe=True)
    application = project(args, "admission-app", ORDERS_VERSION, application_source, [contract], app_info)
    operator = project(args, "admission-operator", "1.0", operator_source, [contract], ops_info)
    for layout, launcher in (("archived", archived), ("separate", thin)):
        checkout = checkout_for(args, f"admission-{layout}", application, (operator, ops_info, "databases"))
        write_yaml(checkout / "assignments/orders-test.yaml", {"roles": {}})
        selection = ("--deployment", "orders", "-s", "test")
        run(args, f"admission-{layout}-resolve", launcher, "resolve", "-s", "test", "--checkout", checkout, "--deployment", "orders")
        for case, rejected in [("built-in", None), ("matched-interface", None),
                               ("shaded-dependency", "groovy.lang.GroovyObject"), ("jdk", "java.lang.Object")]:
            write_yaml(checkout / "models/orders.yaml", dict(version=ORDERS_VERSION, name=case))
            label = f"admission-{layout}-{case}"
            output = checkout / "published/orders/test"
            if rejected is None:
                run(args, label, launcher, "render", "--checkout", checkout, *selection)
                assert yaml.safe_load((output / "application.yaml").read_text())["data"]["host"] == "primary.test.internal"
            else:
                before = read_tree(output)
                run(args, label, launcher, "render", "--checkout", checkout, *selection, expected=5,
                    contains=("JOINT_PREPARATION", "UNADMITTED_CONTRACT", rejected))
                assert read_tree(output) == before


def reject_alternate_variant(args, original):
    """Keep the original main artifact while the normal Gradle variants select different bytes."""
    variant_repository = args.output / "variant-maven"
    artifact_dir = variant_repository.joinpath(*GROUP.split("."), "records-contract", "1.0")
    shutil.copytree(original.parent, artifact_dir)
    alternate = artifact_dir / "alternate" / original.name
    alternate.parent.mkdir()
    shutil.copyfile(original, alternate)
    with ZipFile(alternate, "a") as jar:
        jar.writestr("META-INF/alternate-variant.txt", "compile and runtime variant")
    artifact = alternate.read_bytes()
    module = artifact_dir / "records-contract-1.0.module"
    metadata = json.loads(module.read_text())
    for variant in metadata["variants"]:
        if variant["name"] not in {"apiElements", "runtimeElements"}:
            continue
        member, = variant["files"]
        member.update(url=f"alternate/{original.name}", size=len(artifact))
        for algorithm in ("sha512", "sha256", "sha1", "md5"):
            member[algorithm] = hashlib.new(algorithm, artifact).hexdigest()
    module.write_text(json.dumps(metadata))
    probe = args.output / "producers" / "alternate-contract-selection"
    shutil.copytree(args.output / "producers" / f"orders-{ORDERS_VERSION}", probe,
                    ignore=shutil.ignore_patterns("build", ".gradle"))
    settings = probe / "settings.gradle"
    settings.write_text(settings.read_text().replace(
        "dependencyResolutionManagement {\n    repositories {",
        f"""dependencyResolutionManagement {{
    repositories {{
        maven {{ url = uri('{variant_repository.as_uri()}')
            content {{ includeModule '{GROUP}', 'records-contract' }}
        }}"""))
    build = probe / "build.gradle"
    build.write_text(build.read_text() + """
tasks.register('verifyAlternateSelected') {
    doLast {
        [configurations.compileClasspath, configurations.bundled].each { configuration ->
            def artifact = configuration.resolvedConfiguration.resolvedArtifacts.find {
                it.moduleVersion.id.name == 'records-contract'
            }
            assert artifact.file.name == 'records-contract-1.0.jar'
            new java.util.jar.JarFile(artifact.file).withCloseable {
                assert it.getEntry('META-INF/alternate-variant.txt') != null
            }
        }
    }
}
""")
    prefix = [ROOT / "gradlew", "-p", probe, "--offline", "--max-workers=2", f"-Dmaven.repo.local={args.repository}"]
    run(args, "producer-alternate-variant-confirmed", *prefix, "verifyAlternateSelected")
    run(args, "producer-alternate-variant-rejected", *prefix, "writePackageInputs", expected=1,
        contains=("differs from the original main JAR",), render_failure=False)


def install_file(checkout, artifact):
    path = checkout / "packages" / artifact.name
    path.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(artifact, path)
    return path.relative_to(checkout).as_posix()


def stage_document(stage, member, upgrade=False):
    facts = dict(primary=dict(host=f"primary.{stage}.internal"), audit=dict(host=f"archive.{stage}.internal"))
    if member == "databases":
        facts["primary"]["keys"] = ["orders.database", "billing.database"]
        facts["primary"]["description"] = "Central PostgreSQL instance"
        facts["audit"]["keys"] = ["orders.audit"]
    first = {"primary": facts.pop("primary")} if upgrade else facts
    result = dict(inventory={member: first}, unrelated=dict(clusterName="unrelated"))
    if upgrade:
        result["local"] = {member: facts}
    return result


def write_pins(args, label, cli, checkout, stage, context, *target):
    run(args, label + "-operator", cli, "resolve", "--checkout", checkout, "-s", stage,
        "--operations", context, "--write-lock")
    run(args, label + "-application", cli, "resolve", "--checkout", checkout, "-s", stage,
        *target, "--write-lock")


def checkout_for(args, name, app, operator, billing=None):
    checkout = args.output / name
    (checkout / "published").mkdir(parents=True)
    package, info, member = operator
    project = dict(profiles={"default": {"package": dict(id=info["id"], version=info["version"],
                                                                 location=install_file(checkout, package))}},
                   stages={stage: {"environment": f"stages/{stage}.yaml"} for stage in ("test", "prod")})
    first = name == "a1"
    for stage in ("test", "prod"):
        write_yaml(checkout / "stages" / f"{stage}.yaml", stage_document(stage, member, name == "a2"))
    write_yaml(checkout / "ops.schelm.yaml", project)
    policy = dict(deployments={}, operationsProjects={"platform": {"project": "ops.schelm.yaml"}},
                  stages={"test": {"production": False}, "prod": {"production": True}})
    apps = [("orders", app, ORDERS_VERSION)] + ([] if billing is None else [("billing", billing, "1.0")])
    for identity, path, version in apps:
        location = install_file(checkout, path)
        model = dict(version=version, name=identity)
        if identity == "orders":
            with ZipFile(path) as archive:
                if yaml.safe_load(archive.read("package.yaml"))["preparation"].get("views"):
                    model.update(records=dict(publicationKey="orders.audit"),
                                 primaryRecords=dict(publicationKey="orders.database" if member == "databases" else "primary"))
        write_yaml(checkout / "models" / f"{identity}.yaml", model)
        output = f"published/{identity}"
        assignments = {}
        for stage in ("test", "prod"):
            assignments[stage] = f"assignments/{identity}-{stage}.yaml"
            roles = {} if member == "databases" else {"database": "primary"}
            if identity == "orders" and member != "databases":
                roles["records.audit"] = "audit"
            write_yaml(checkout / assignments[stage], {"roles": roles})
        deployment = dict(deploymentId=identity, applicationPackage=dict(id=identity, version=version, location=location),
                          models=dict(application=f"models/{identity}.yaml"),
                          render=dict(defaultNamespace=identity, output=output))
        base = checkout if first else checkout / "deployments" / identity
        descriptor = base / "schelm.yaml"
        write_yaml(descriptor, deployment)
        policy["deployments"][identity] = dict(descriptor=str(descriptor.relative_to(checkout)),
                                               operationsContext="platform", assignments=assignments)
    write_yaml(checkout / "schelm-repo.yaml", policy)
    return checkout


def build_typed_operator(args, c1):
    owner = "records.ops.typed"
    version = "2.1.0-rc.1"
    info = definition("operations", "standard-ops", version, f"{owner}.RegionStage")
    info["fragments"] = {
        "postgres": dict(role="fact", type=f"{owner}.Endpoint", keyed=True),
        "databaseGroup": dict(role="group", type=f"{owner}.RegionalServices", keyed=False),
        "otherEndpoint": dict(role="fact", type=f"{owner}.AlternateEndpoint", keyed=False),
    }
    info["overrides"] = ["registryBasePath", "archivePolicy"]
    source = ops_source("typed", "RegionStage", "RegionalServices", "host", "regional")
    source = source.replace("@DSL class Endpoint", "@Provides(type = AuditFacts, from = 'inventoryKey')\n@DSL class Endpoint")
    source = source.replace("FactEntry.named(key, fact, ['regional', key], AuditFacts)",
                            "FactEntry.model(key, fact, ['regional', key])")
    source = source.replace("import com.blackbuild.klum.ast.DSL", """import com.blackbuild.klum.ast.*
import java.security.MessageDigest""")
    source = source.replace("    KafkaFacts unrelated", """    KafkaFacts unrelated
    @Struct.Required String siteName
    ArchivePolicy archivePolicy

    static {
        assert !Boolean.getBoolean('schelm.qualify.noOperatorInitialization')
    }

    @Struct.Ignore int completions
    @PostCreate void seedPolicyIfSelected() {
        if (Boolean.getBoolean('schelm.qualify.defaultArchivePolicy'))
            archivePolicy { databaseKey 'backup' }
    }

    @PostTree void countCompletion() { completions = completions + 1 }

    @Validate void checkStage() {
        assert completions == 1
        if (archivePolicy != null) {
            assert archivePolicy.databaseKey in local.regional.keySet()
            assert facts[archivePolicy.databaseKey].is(local.regional[archivePolicy.databaseKey])
            assert registryBasePath == 'registry.prod'
        }
        assert externalFacts != null
        assert externalFacts.facts.primary.class.is(Endpoint)
        if (Boolean.getBoolean('schelm.qualify.mixedOperations')) {
            assert externalFacts.origin('primary') == 'contributions/primary.database.yaml#/'
            assert externalFacts.replacedOrigin('primary') == 'inventory/databases.yaml#/regional/primary'
            assert externalFacts.replacementDeclaration('primary') ==
                'deployments/orders/schelm.yaml#/operationsChanges/test/fragments/0/replaces/0'
        } else {
            assert externalFacts.origin('primary').startsWith('inventory/')
        }
        assert Endpoint.protectionDomain.codeSource.location == RegionStage.protectionDomain.codeSource.location
        assert AuditFacts.is(Endpoint.superclass)
        assert hashOf(AuditFacts) == 'CONTRACT_DIGEST'
        assert hashOf(RegionStage) == System.getProperty('schelm.qualify.opsSha256')
    }

    private static String hashOf(Class<?> type) {
        def original = new File(type.protectionDomain.codeSource.location.toURI())
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(original.bytes))
    }""".replace("CONTRACT_DIGEST", digest(c1.read_bytes())))
    source += """
@DSL class ArchivePolicy {
    @Struct.Required @NotBlank String databaseKey
}

@DSL class AlternateEndpoint extends AuditFacts {
    @NotBlank String host
}
"""
    package = project(args, "typed", version, source, [f"{GROUP}:records-contract:1.0"], info)
    with ZipFile(package) as archive:
        descriptor = yaml.safe_load(archive.read("package.yaml"))
        offer = descriptor["providesContracts"][CONTRACT]
        assert archive.read(offer["jar"]) == c1.read_bytes()
        roots = descriptor["roots"]
        for alias, fragment in roots["fragments"].items():
            assert fragment["type"] == info["fragments"][alias]["type"]
            assert fragment["jar"] == roots["environment"]["jar"]
    return package, info, "regional"


def exercise_typed_files(args, cli, apps, operator, equivalent):
    checkout = checkout_for(args, "a2-files", apps["orders"], operator, apps["billing"])
    project_path = checkout / "ops.schelm.yaml"
    plan = yaml.safe_load(project_path.read_text())
    plan.update(shared=[dict(path="inventory/databases.yaml")], routes=[
        dict(fileName="databases.yaml", root="databaseGroup"), dict(suffix=".database.yaml", root="postgres")],
        stages={
            "test": dict(environment="stages/common.yaml",
                         fragments=[dict(path="inventory/test-audit.database.yaml", key="audit")]),
            "prod": dict(environment="stages/common.yaml", overlay="stages/prod.yaml", fragments=[
                dict(path="inventory/prod-main.database.yaml", key="primary", replaces=["primary"]),
                dict(path="inventory/prod-audit.database.yaml", key="audit")])})
    write_yaml(project_path, plan)
    base_path = checkout / "stages/common.yaml"
    overlay_path = checkout / "stages/prod.yaml"
    group_path = checkout / "inventory/databases.yaml"
    payload_path = checkout / "inventory/test-audit.database.yaml"
    replacement_path = checkout / "inventory/prod-main.database.yaml"
    base = dict(siteName="documents", registryBasePath="registry.test", unrelated=dict(clusterName="unrelated"),
                local={"regional": {"backup": {"host": "backup.internal"}}})
    overlay = dict(registryBasePath="registry.prod", archivePolicy={"databaseKey": "backup"})
    group = dict(regional={"primary": {"host": "primary.test.internal"}})
    payload = dict(host="archive.test.internal")
    write_yaml(base_path, base)
    write_yaml(overlay_path, overlay)
    write_yaml(group_path, group)
    write_yaml(payload_path, payload)
    write_yaml(replacement_path, dict(host="primary.prod.internal"))
    write_yaml(checkout / "inventory/prod-audit.database.yaml", dict(host="archive.prod.internal"))
    (checkout / "inventory/ignored.database.yaml").write_text("not: [valid")
    orders = ["--deployment", "orders"]
    billing = ["--deployment", "billing"]
    for stage in ("test", "prod"):
        write_pins(args, f"typed-orders-{stage}", cli, checkout, stage, "platform", *orders)
    run(args, "typed-billing-pin", cli, "resolve", "-s", "test", "--checkout", checkout, *billing, "--write-lock")
    package = operator[0]
    with ZipFile(package) as archive:
        descriptor = yaml.safe_load(archive.read("package.yaml"))
        root = descriptor["roots"]["environment"]
        operator_hash = digest(archive.read(root["jar"]))
    options = os.environ.get("SCHELM_OPTS", "")
    render_environment = dict(os.environ, SCHELM_OPTS=f"{options} -Dschelm.qualify.opsSha256={operator_hash}")
    run(args, "typed-billing-render", cli, "render", "--checkout", checkout, *billing, "-s", "test", environment=render_environment)
    neighbor = read_tree(checkout / "deployments/billing"), read_tree(checkout / "published/billing")
    run(args, "typed-schemas", cli, "schemas", "-s", "test", "--checkout", checkout, *orders,
        environment=dict(os.environ, SCHELM_OPTS=f"{options} -Dschelm.qualify.noOperatorInitialization=true"))
    schemas = checkout / "schemas/test/deployments/orders"
    prod_schemas = checkout / "schemas/prod/deployments/orders"
    run(args, "typed-prod-schemas", cli, "schemas", "--checkout", checkout, *orders, "-s", "prod",
        environment=dict(os.environ, SCHELM_OPTS=f"{options} -Dschelm.qualify.noOperatorInitialization=true"))
    test_associations = yaml.safe_load((schemas / "associations.yaml").read_text())["files"]
    prod_associations = yaml.safe_load((prod_schemas / "associations.yaml").read_text())["files"]
    associated = test_associations | prod_associations
    assert "inventory/ignored.database.yaml" not in associated
    assert associated["inventory/databases.yaml"].endswith("RegionalServices.schema.json")
    assert associated["inventory/test-audit.database.yaml"].endswith("Endpoint.builder-body.schema.json")
    assert associated["stages/common.yaml"].endswith("RegionStage.builder-body.schema.json")
    assert associated["stages/prod.yaml"].endswith("RegionStage.stage-overlay.schema.json")
    assert associated["assignments/orders-test.yaml"].endswith("FactAssignments.builder-body.schema.json")
    with ZipFile(package) as archive:
        operator_pin = digest(package.read_bytes())
        prepared = checkout / ".schelm/prepared" / operator_pin
        with ZipFile(io.BytesIO(archive.read(root["jar"]))) as implementation:
            resources = root["schemas"] + [name for fragment in descriptor["roots"]["fragments"].values()
                                            for name in fragment["schemas"]]
            for name in resources:
                assert (prod_schemas / name).read_bytes() == implementation.read(f"META-INF/schelm/json-schema/{name}")
                if not name.endswith(".stage-overlay.schema.json"):
                    assert (schemas / name).read_bytes() == implementation.read(f"META-INF/schelm/json-schema/{name}")
        hashes = {}
        for member in [root["jar"], descriptor["providesContracts"][CONTRACT]["jar"]]:
            hashes[member] = digest((prepared / member).read_bytes())
            assert hashes[member] == digest(archive.read(member))
    (args.output / "typed-archived-inputs.json").write_text(json.dumps({
        "engine": args.engine, "manifests": args.manifests,
        "cliArchiveSha256": digest(args.archive.read_bytes()),
        "applicationSha256": digest(apps["orders"].read_bytes()),
        "operatorSha256": operator_pin, "loadedOwnerMembers": hashes,
    }, indent=2) + "\n")

    def validator(path):
        exported = schemas if path in test_associations else prod_schemas
        return Draft202012Validator(json.loads((exported / associated[path]).read_text()))

    for path, model in [("inventory/databases.yaml", group), ("inventory/test-audit.database.yaml", payload),
                        ("stages/common.yaml", base), ("stages/prod.yaml", overlay)]:
        validator(path).validate(model)
    overlay_validator = validator("stages/prod.yaml")
    overlay_validator.validate({})
    for invalid in [{"archivePolicy": {}}, {"unknown": "value"}, {"externalFacts": {}}, {"name": "prod"}]:
        assert not overlay_validator.is_valid(invalid)
    assert not validator("inventory/test-audit.database.yaml").is_valid(dict(payload, inventoryKey="audit"))
    for phase, stage in [("test", "test"), ("prod", "prod"), ("replay", "test")]:
        run(args, f"typed-{phase}", cli, "render", "--checkout", checkout, *orders, "-s", stage, environment=render_environment)
        actual = (checkout / f"published/orders/{stage}/application.yaml").read_bytes()
        assert actual == equivalent[stage]
        assert (read_tree(checkout / "deployments/billing"), read_tree(checkout / "published/billing")) == neighbor
    assert f"application.sha256={digest(apps['orders'].read_bytes())}" in (
        checkout / "locks/test/deployments/orders.lock").read_text()

    exercise_workbench(args, cli, checkout, test_associations, prod_associations, render_environment)

    def failure(label, path, value, stage, status, *tokens, verb="render", environment=render_environment):
        original = path.read_bytes()
        write_yaml(path, value)
        before = read_tree(checkout)
        try:
            extra = ["-s", stage]
            run(args, "typed-reject-" + label, cli, verb, "--checkout", checkout, *orders, *extra,
                expected=status, contains=tokens, environment=environment)
            assert read_tree(checkout) == before
            if label in {"duplicate", "missing-replacement", "invalid-fragment", "unknown-overlay", "missing-reference"}:
                run(args, "workbench-reject-" + label, cli, "ops", "validate", "--checkout", checkout, *orders, "-s", stage,
                    expected=status, contains=tokens, environment=environment)
                assert read_tree(checkout) == before
        finally:
            path.write_bytes(original)

    alias_checkout = checkout / "renamed"
    alias_checkout.mkdir()
    target = alias_checkout / "payload.yaml"
    write_yaml(target, payload)
    selected_alias = checkout / "inventory/selected.database.yaml"
    selected_alias.symlink_to(target)
    changed = copy.deepcopy(plan)
    changed["stages"]["test"]["fragments"][0]["path"] = "inventory/selected.database.yaml"
    write_yaml(project_path, changed)
    try:
        run(args, "typed-schemas-logical-alias", cli, "schemas", "-s", "test", "--checkout", checkout, *orders)
        aliased = yaml.safe_load((schemas / "associations.yaml").read_text())["files"]
        assert aliased["inventory/selected.database.yaml"] == associated["inventory/test-audit.database.yaml"]
        assert "renamed/payload.yaml" not in aliased
        run(args, "typed-render-logical-alias", cli, "render", "--checkout", checkout, *orders, "-s", "test",
            environment=render_environment)
        assert (checkout / "published/orders/test/application.yaml").read_bytes() == equivalent["test"]
    finally:
        write_yaml(project_path, plan)

    changed = copy.deepcopy(plan)
    changed["routes"] = []
    failure("no-default-fallback", project_path, changed, "test", 4, "No fragment route")
    changed["routes"] = plan["routes"] + [dict(suffix=".yaml", root="databaseGroup")]
    for verb in ["render", "schemas"]:
        failure(f"ambiguous-{verb}", project_path, changed, "test", 4, "Ambiguous fragment routes",
                "fileName=databases.yaml", "suffix=.yaml", verb=verb)
    changed["routes"] = [dict(fileName="databases.yaml", root="absent")]
    failure("unknown-root", project_path, changed, "test", 4, "Unknown Operations fragment root")
    changed = copy.deepcopy(plan)
    changed["stages"]["test"]["fragments"][0]["path"] = "inventory/../inventory/test-audit.database.yaml"
    failure("traversal", project_path, changed, "test", 3, "DESCRIPTOR")
    path_alias = checkout / "inventory/alias.database.yaml"
    path_alias.symlink_to(payload_path)
    changed["stages"]["test"]["fragments"] = plan["stages"]["test"]["fragments"] + [
        dict(path="inventory/alias.database.yaml", key="alternate")]
    failure("alias", project_path, changed, "test", 4, "select the same file")
    path_alias.unlink()
    path_alias.symlink_to(args.output / "typed-archived-inputs.json")
    changed["stages"]["test"]["fragments"] = [dict(path="inventory/alias.database.yaml", key="alternate")]
    failure("symlink-escape", project_path, changed, "test", 3, "DESCRIPTOR")
    path_alias.unlink()
    changed = copy.deepcopy(plan)
    changed["stages"]["test"]["fragments"][0]["key"] = "primary"
    failure("duplicate", project_path, changed, "test", 5, "Duplicate Fact key",
            "databases.yaml#/regional/primary", "test-audit.database.yaml#/")
    changed["stages"]["test"]["fragments"][0].update(key="audit", replaces=["audit"])
    failure("missing-replacement", project_path, changed, "test", 5, "Replacement has no shared Fact")
    changed["stages"]["test"]["fragments"][0]["replaces"] = ["unused"]
    failure("unused-replacement", project_path, changed, "test", 5, "Unused replacement")
    changed = copy.deepcopy(plan)
    changed["stages"]["prod"]["fragments"][1].update(key="primary", replaces=["primary"])
    failure("repeated-replacement", project_path, changed, "prod", 5, "Repeated stage replacement")

    changed = copy.deepcopy(plan)
    changed["routes"].append(dict(suffix=".alternate.yaml", root="otherEndpoint"))
    changed["stages"]["prod"]["fragments"][0]["path"] = "inventory/wrong.alternate.yaml"
    write_yaml(checkout / "inventory/wrong.alternate.yaml", {"host": "primary.prod.internal"})
    failure("wrong-replacement-Class", project_path, changed, "prod", 5, "Replacement must have the same Class",
            "wrong.alternate.yaml#/", "databases.yaml#/regional/primary")

    failure("keyed-body-key", payload_path, dict(payload, inventoryKey="other"), "test", 5, "Root key comes from")
    failure("invalid-fragment", payload_path, dict(host=""), "test", 5, "ENVIRONMENT_MODEL", "host")
    duplicate_inline = dict(siteName="documents", registryBasePath="registry.test",
                            local={"regional": {"primary": {"host": "shadow.internal"}}})
    failure("inline-shadow", base_path, duplicate_inline, "test", 5, "Duplicate Fact key",
            "databases.yaml#/regional/primary", "common.yaml#/local/regional/primary")
    duplicate_inline["local"]["regional"]["backup"] = {"host": "backup.internal"}
    failure("inline-shadow-during-validation", base_path, duplicate_inline, "prod", 5, "Duplicate Fact key",
            "prod-main.database.yaml#/", "common.yaml#/local/regional/primary")
    failure("reserved-base", base_path, dict(base, externalFacts={}), "test", 5, "Reserved Environment LINK")
    failure("reserved-overlay", overlay_path, dict(overlay, externalFacts={}), "prod", 5, "externalFacts")
    failure("unknown-overlay", overlay_path, dict(overlay, unexpected=True), "prod", 5, "unexpected")
    failure("child-overlap", base_path, dict(base, archivePolicy={"databaseKey": "backup"}), "prod", 5,
            "Owned child also occurs", "common.yaml", "prod.yaml")
    failure("builder-child-overlap", overlay_path, overlay, "prod", 5,
            "Owned child is already present", "common.yaml", "prod.yaml",
            environment=dict(render_environment, SCHELM_OPTS=render_environment["SCHELM_OPTS"]
                             + " -Dschelm.qualify.defaultArchivePolicy=true"))
    failure("missing-reference", overlay_path, dict(overlay, archivePolicy={"databaseKey": "missing"}), "prod", 5,
            "ENVIRONMENT_MODEL")

    deployment_path = checkout / "deployments/orders/schelm.yaml"
    deployment = yaml.safe_load(deployment_path.read_text())
    (checkout / "inventory-alias").symlink_to(checkout / "inventory", target_is_directory=True)
    for i, output in enumerate(["inventory", "inventory-alias", "deployments/billing", "published/orders/../billing"]):
        failure(f"output-overlap-{i}", deployment_path, dict(deployment, render=dict(defaultNamespace="orders", output=output)),
                "test", 3, "OUTPUT_PROTECTION")


    def negative_fragment_declaration(label, change, reject_resolve=False, schema=False, overlay=False):
        candidate = checkout_for(args, f"typed-{label}", apps["orders"], operator)
        staged = candidate / "packages" / package.name
        altered = copy.deepcopy(descriptor)
        change(altered["roots"])
        with ZipFile(package) as original, ZipFile(staged, "w") as archive:
            for entry in original.infolist():
                content = yaml.safe_dump(altered, sort_keys=False).encode() if entry.filename == "package.yaml" else original.read(entry)
                archive.writestr(entry, content)
        selection = ["--deployment", "orders"]
        run(args, f"typed-{label}-resolve", cli, "resolve", "-s", "test", "--checkout", candidate, *selection,
            expected=6 if reject_resolve else 0, contains=("RESOLUTION",) if reject_resolve else ())
        if reject_resolve:
            assert not (candidate / "locks/test/deployments/orders.lock").exists()
            assert not (candidate / ".schelm/resolutions.properties").exists()
            return
        if overlay:
            candidate_plan = candidate / "ops.schelm.yaml"
            config = yaml.safe_load(candidate_plan.read_text())
            config["stages"]["test"]["overlay"] = "stages/wrong-overlay.yaml"
            write_yaml(candidate / "stages/wrong-overlay.yaml", {})
            write_yaml(candidate_plan, config)
        if schema:
            run(args, f"typed-{label}-schemas", cli, "schemas", "-s", "test", "--checkout", candidate, *selection, expected=6)
        run(args, f"typed-{label}-render", cli, "render", "--checkout", candidate, *selection, "-s", "test",
            expected=6, contains=("PACKAGE_LOADING",))
        if label == "wrong-fragment-Class":
            candidate_plan = candidate / "ops.schelm.yaml"
            config = yaml.safe_load(candidate_plan.read_text())
            config["stages"]["test"]["fragments"] = [dict(path="wrong.database.yaml", key="wrong")]
            write_yaml(candidate_plan, config)
            (candidate / "wrong.database.yaml").write_text("deliberately: [unreadable")
            run(args, "workbench-role-schemas", cli, "ops", "schemas", "-s", "test", "--checkout", candidate, *selection)
            generated = candidate / "ops-schemas/test/deployments/orders"
            assert yaml.safe_load((generated / "associations.yaml").read_text())["files"]["wrong.database.yaml"].endswith(
                "Endpoint.builder-body.schema.json")
            before = read_tree(candidate)
            run(args, "workbench-role-validate", cli, "ops", "validate", "--checkout", candidate, *selection, "-s", "test",
                expected=6, contains=("PACKAGE_LOADING",))
            assert read_tree(candidate) == before


    negative_fragment_declaration("wrong-fragment-Class", lambda roots: roots["fragments"]["postgres"].update(role="group"))
    negative_fragment_declaration("wrong-fragment-owner", lambda roots: roots["fragments"]["postgres"].update(
        jar=descriptor["providesContracts"][CONTRACT]["jar"]), reject_resolve=True)
    negative_fragment_declaration("missing-fragment-schema", lambda roots: roots["fragments"]["postgres"]["schemas"].append(
        "records.ops.typed.Endpoint.extra.schema.json"), schema=True)
    negative_fragment_declaration("unsupported-overlay-member", lambda roots: roots["environment"].update(
        stageOverrideMembers=["local", "registryBasePath", "archivePolicy"]), schema=True, overlay=True)
    exercise_mixed_custom_operator(args, cli, checkout, render_environment)


def exercise_mixed_custom_operator(args, cli, control, render_environment):
    checkout = args.output / "mixed-custom-operator"
    shutil.copytree(control, checkout, ignore=shutil.ignore_patterns("inventory-alias", "schemas", "ops-schemas"))
    policy_path = checkout / "schelm-repo.yaml"
    policy = yaml.safe_load(policy_path.read_text())
    policy["operationsProjects"]["platform"]["sourceRoot"] = "inventory"
    policy["applicationOperations"] = {"platform": {"orders": {stage: dict(sourceRoot="contributions", replacements=True)
                                                               for stage in ("test", "prod")}}}
    write_yaml(policy_path, policy)
    project_path = checkout / "ops.schelm.yaml"
    project_model = yaml.safe_load(project_path.read_text())
    shutil.move(checkout / "stages", checkout / "inventory/stages")
    for selected in project_model["stages"].values():
        for field in ("environment", "overlay"):
            if field in selected:
                selected[field] = "inventory/" + selected[field]
    project_model["routes"].append(dict(suffix=".alternate.yaml", root="otherEndpoint"))
    write_yaml(project_path, project_model)
    path = checkout / "deployments/orders/schelm.yaml"
    descriptor = yaml.safe_load(path.read_text())
    replacement = dict(path="contributions/primary.database.yaml", key="primary", replaces=["primary"])
    descriptor["operationsChanges"] = {stage: dict(fragments=[copy.deepcopy(replacement)]) for stage in ("test", "prod")}
    write_yaml(path, descriptor)
    write_yaml(checkout / replacement["path"], dict(host="primary.mixed.internal"))
    orders = ["--checkout", checkout, "--deployment", "orders"]
    environment = dict(render_environment, SCHELM_OPTS=render_environment["SCHELM_OPTS"] + " -Dschelm.qualify.mixedOperations=true")
    run(args, "mixed-custom-origin", cli, "render", *orders, "-s", "test", environment=environment)
    published = checkout / "published/orders"
    manifest = yaml.safe_load((published / "test/application.yaml").read_text())
    assert manifest["data"]["host"] == "primary.mixed.internal"
    prior = read_tree(published)
    run(args, "mixed-custom-competing", cli, "resolve", *orders, "-s", "prod", expected=3,
        contains=("primary is reserved by an Operations stage replacement",))
    for file, status, tokens in [
            ("contributions/wrong.alternate.yaml", 5, ("Replacement must have the same Class", "inventory/databases.yaml#/regional/primary")),
            ("contributions/databases.yaml", 4, ("single Fact root", "databaseGroup"))]:
        descriptor["operationsChanges"]["test"]["fragments"][0]["path"] = file
        write_yaml(checkout / file, dict(host="wrong.internal"))
        write_yaml(path, descriptor)
        if status == 4:
            pin = checkout / "locks/test/deployments/orders.lock"
            original = pin.read_bytes()
            pin.unlink()
            try:
                run(args, "mixed-custom-group-pin", cli, "resolve", *orders, "-s", "test", "--write-lock",
                    expected=status, contains=tokens)
                assert not pin.exists()
            finally:
                pin.write_bytes(original)
        run(args, "mixed-custom-" + Path(file).stem, cli, "render", *orders, "-s", "test", expected=status,
            contains=tokens, environment=environment)
        assert read_tree(published) == prior


def exercise_workbench(args, cli, control, test_associations, prod_associations, environment):
    checkout = args.output / "workbench"
    shutil.copytree(control, checkout, symlinks=True)
    orders = ["--deployment", "orders"]
    descriptor_path = checkout / "deployments/orders/schelm.yaml"
    app_pin = checkout / "locks/test/deployments/orders.lock"
    lock_path = checkout / "locks/test/operations/platform.lock"
    descriptor = yaml.safe_load(descriptor_path.read_text())
    policy_path = checkout / "schelm-repo.yaml"
    policy = yaml.safe_load(policy_path.read_text())
    registered = policy["deployments"]["orders"]
    project_path = checkout / policy["operationsProjects"][registered["operationsContext"]]["project"]
    project = yaml.safe_load(project_path.read_text())
    # The frozen Application preparer would reject this role assignment. A renderer override is
    # also deliberately unusable. Both stay outside the Operations-only invocation.
    assignments = checkout / registered["assignments"]["test"]
    good_assignment = assignments.read_bytes()
    write_yaml(assignments, {"roles": {"database": "absent", "records.audit": "audit"}})
    run(args, "workbench-preparer-control", cli, "render", "--checkout", checkout, *orders, "-s", "test", expected=5,
        contains=("JOINT_PREPARATION",), environment=environment)
    assignments.write_bytes(good_assignment)
    descriptor["render"]["inputs"] = "render-trap"
    write_yaml(descriptor_path, descriptor)
    scripts = checkout / "render-trap"
    scripts.mkdir()
    (scripts / "records.render.groovy").write_text(
        "System.err.println('WORKBENCH_RENDER_TRAP')\nthrow new IllegalStateException('renderer trap')\n")
    run(args, "workbench-render-trap-control", cli, "render", "--checkout", checkout, *orders, "-s", "test", expected=9,
        contains=("RENDERING", "WORKBENCH_RENDER_TRAP"), environment=environment)
    write_yaml(assignments, {"roles": {"database": "absent", "records.audit": "audit"}})
    (checkout / descriptor["models"]["application"]).unlink()
    (checkout / descriptor["applicationPackage"]["location"]).unlink()
    app_hash = next(line.split("=", 1)[1] for line in app_pin.read_text().splitlines()
                    if line.startswith("application.sha256="))
    for directory in ("packages", "prepared"):
        shutil.rmtree(checkout / ".schelm" / directory / app_hash)
    run(args, "workbench-pair-cache-missing", cli, "render", "--checkout", checkout, *orders, "-s", "test", expected=6,
        contains=("LOCK",), environment=environment)

    for name in (".vscode/settings.json", ".idea/jsonSchemas.xml"):
        file = checkout / name
        file.parent.mkdir()
        file.write_text("authored-settings")
    before = read_tree(checkout)
    for stage in ("test", "prod"):
        result = yaml.safe_load(run(args, "workbench-validate-" + stage, cli, "ops", "validate", "--checkout", checkout, *orders,
                                    "-s", stage, environment=environment))
        assert result == dict(validated="operations", stage=stage, operationsProfile="default",
                              factKeys=["audit", "backup", "primary", "unrelated"])
        assert read_tree(checkout) == before

    def reject(label, action, options, status, *tokens):
        saved = read_tree(checkout)
        run(args, "workbench-" + label, cli, "ops", action, "--checkout", checkout, *orders, *options, expected=status,
            contains=tokens, environment=environment)
        assert read_tree(checkout) == saved

    reject("unknown-stage", "validate", ["-s", "unknown"], 3, "DESCRIPTOR")
    lock = lock_path.read_bytes()
    lock_path.unlink()
    reject("missing-lock", "validate", ["-s", "test"], 6, "LOCK")
    lock_path.write_bytes(lock.replace(b"operations.profile=default", b"operations.profile=wrong"))
    reject("wrong-lock", "validate", ["-s", "test"], 6, "LOCK")
    lock_path.write_bytes(lock)
    for path, replacement, stage in [("stages/prod.yaml", b"archivePolicy: {}\n", "prod"),
                                     ("inventory/test-audit.database.yaml", b"host: [broken\n", "test")]:
        file = checkout / path
        original = file.read_bytes()
        file.write_bytes(replacement)
        reject("invalid-" + file.stem, "validate", ["-s", stage], 5, "ENVIRONMENT_MODEL")
        file.write_bytes(original)

    authoring = dict(environment, SCHELM_OPTS=environment["SCHELM_OPTS"] + " -Dschelm.qualify.noOperatorInitialization=true")
    generated = checkout / "ops-schemas/test/deployments/orders"
    generated.mkdir(parents=True, exist_ok=True)
    (generated / "marker.txt").write_text("unrelated directory")
    reject("unowned-schema-dir", "schemas", ["-s", "test"], 3, "already in use")
    shutil.rmtree(generated)
    staging = generated.with_name(".orders.schelm-staging")
    staging.mkdir()
    (staging / "marker.txt").write_text("unrelated staging directory")
    reject("unowned-schema-staging", "schemas", ["-s", "test"], 3, "already in use")
    shutil.rmtree(staging)
    run(args, "workbench-schemas", cli, "ops", "schemas", "-s", "test", "--checkout", checkout, *orders, environment=authoring)
    assert {key: value for key, value in read_tree(checkout).items() if not key.is_relative_to(
        generated.relative_to(checkout))} == before
    files = yaml.safe_load((generated / "associations.yaml").read_text())["files"]
    project_schema = files["ops.schelm.yaml"]
    assert project_schema == "io.schelm.cli.OperationsProject.schema.json"
    schema = json.loads((generated / project_schema).read_text())
    Draft202012Validator.check_schema(schema)
    Draft202012Validator(schema).validate(yaml.safe_load((checkout / "ops.schelm.yaml").read_text()))
    assert all(files[path] == schema for path, schema in test_associations.items()
               if path.startswith(("inventory/", "stages/")))
    for name in files.values():
        assert (generated / name).is_file()
    before = read_tree(checkout)
    run(args, "workbench-schemas-replay", cli, "ops", "schemas", "-s", "test", "--checkout", checkout, *orders, environment=authoring)
    for language in ("vscode", "intellij"):
        outputs = [run(args, f"workbench-{language}-{index}", cli, "ops", "ide", "-s", "test", "--checkout", checkout, *orders,
                       "--editor", language, environment=authoring) for index in (1, 2)]
        assert outputs[0] == outputs[1]
        assert str(checkout).encode() not in outputs[0]
        if language == "vscode":
            mappings = [block.splitlines() for block in outputs[0].decode().strip().split("\n\n")[1:]]
            assert {entry[0].removeprefix("File: "): (checkout / entry[0].removeprefix("File: ")).parent.joinpath(
                entry[1].removeprefix("# yaml-language-server: $schema=")).resolve()
                    for entry in mappings} == {path: generated / schema for path, schema in files.items()}
        else:
            assert all(f"File: {path}".encode() in outputs[0] for path in files)
    assert read_tree(checkout) == before

    for stage, name, field in [("test", "stages/common.yaml", "siteName"),
                               ("test", "inventory/databases.yaml", "regional"),
                               ("test", "inventory/test-audit.database.yaml", "host"),
                               ("prod", "stages/prod.yaml", "archivePolicy")]:
        file = checkout / name
        original = file.read_bytes()
        file.unlink()
        run(args, "workbench-template-" + file.stem, cli, "ops", "template", "--checkout", checkout, *orders,
            "-s", stage, "--file", name, environment=authoring)
        template = file.read_text()
        assert yaml.safe_load(template) == {}
        assert f'# "{field}":' in template and (files if stage == "test" else prod_associations)[name] in template
        assert 'inventoryKey' not in template
        reject("template-collision-" + file.stem, "template", ["-s", stage, "--file", name], 3, "already exists")
        file.write_bytes(original)
    assert read_tree(checkout) == before
    reject("template-unlisted", "template", ["-s", "test", "--file", "inventory/ignored.database.yaml"], 4,
           "selected by the stage plan")
    reject("template-traversal", "template", ["-s", "test", "--file", "stages/../stages/common.yaml"], 4)
    conflicted = "stages/dual-role.yaml"
    changed = copy.deepcopy(project)
    changed["stages"]["test"]["environment"] = conflicted
    changed["stages"]["prod"]["overlay"] = conflicted
    write_yaml(project_path, changed)
    reject("template-cross-stage-conflict", "template", ["-s", "test"], 4, "Conflicting authoring schemas")
    assert not (checkout / conflicted).exists()
    (checkout / conflicted).write_bytes((checkout / "stages/common.yaml").read_bytes())
    # Validation still checks just the selected Test stage.
    run(args, "workbench-validate-stage-in-conflicting-project", cli, "ops", "validate", "--checkout", checkout, *orders,
        "-s", "test", environment=environment)
    (checkout / conflicted).unlink()

    stage_alias = checkout / "stage-alias"
    stage_alias.symlink_to(checkout / "stages", target_is_directory=True)
    changed["stages"]["prod"]["overlay"] = "stage-alias/dual-role.yaml"
    write_yaml(project_path, changed)
    reject("template-cross-stage-alias", "template", ["-s", "test"], 4, "Conflicting authoring schemas")
    assert not (checkout / conflicted).exists()

    changed["stages"]["prod"]["overlay"] = "stages/Dual-Role.yaml"
    write_yaml(project_path, changed)
    reject("template-cross-stage-case-alias", "template", ["-s", "test"], 4, "Conflicting authoring schemas")
    assert not (checkout / conflicted).exists()

    alias_target = checkout / "protected-alias-target"
    alias_target.mkdir()
    (alias_target / "marker.txt").write_text("prior output")
    (checkout / "published/billing/.test.schelm-staging").symlink_to(alias_target, target_is_directory=True)
    blocked = {
        "sibling": "deployments/billing/new.yaml",
        "neighbor-output": "published/billing/test/new.yaml",
        "alias": "stage-alias/new.yaml",
        "ops-staging": "ops-schemas/test/deployments/.orders.schelm-staging/new.yaml",
        "schema-backup": "schemas/test/deployments/.orders.schelm-backup/new.yaml",
        "render-staging": "published/orders/.test.schelm-staging/new.yaml",
        "neighbor-backup": "published/billing/.test.schelm-backup/new.yaml",
        "neighbor-staging-alias": "protected-alias-target/new.yaml",
    }
    for label, destination in blocked.items():
        changed = copy.deepcopy(project)
        changed["stages"]["test"]["environment"] = destination
        write_yaml(project_path, changed)
        reject("template-" + label, "template", ["-s", "test"], 3, "OUTPUT_PROTECTION")
        assert not (checkout / destination).exists()
    write_yaml(project_path, project)
    conventional = copy.deepcopy(project)
    conventional.update(shared=[], routes=[], stages={
        "test": {"environment": "environments/test.yaml"},
        "prod": {"environment": "environments/prod.yaml"},
    })
    write_yaml(project_path, conventional)
    editor = run(args, "workbench-explicit-environment-editor", cli, "ops", "ide", "--checkout", checkout, *orders,
                 "-s", "test", "--editor", "vscode", environment=authoring)
    assert b"File: environments/test.yaml" in editor and b"environments/prod.yaml" not in editor
    assert b"$schema=../ops-schemas/test/deployments/orders/records.ops.typed.RegionStage.builder-body.schema.json" in editor
    conventional["stages"]["prod"]["fragments"] = [dict(path="environments/test.yaml", key="audit")]
    conventional["routes"] = [dict(fileName="test.yaml", root="postgres")]
    write_yaml(project_path, conventional)
    reject("template-conflicts-with-other-stage", "template",
           ["-s", "prod", "--file", "environments/test.yaml"], 4, "Conflicting authoring schemas")
    assert not (checkout / "environments/test.yaml").exists()
    (args.output / "workbench-qualification.json").write_text(json.dumps({
        "engine": args.engine, "manifests": args.manifests,
        "archiveSha256": digest(args.archive.read_bytes()), "unavailableApplicationSha256": app_hash,
        "operatorOnlyStages": ["test", "prod"],
    }, indent=2) + "\n")


def read_tree(directory):
    return {entry.relative_to(directory): entry.read_bytes() for entry in directory.rglob("*") if entry.is_file()}


def inspect_deployment(args, label, cli, checkout, *selection, expected=0, contains=(),
                       text=False, repeat=False, cold=False, environment=None):
    command = (cli, "-q", "ops", "inspect", "--checkout", checkout, *selection)
    status = {0: "satisfied", 13: "incomplete", 14: "partial"}.get(expected)

    def snapshot():
        return {path: content for path, content in read_tree(checkout).items()
                if not cold or not path.is_relative_to(".schelm/prepared")}

    before = snapshot()
    payload = run(args, label, *command, "--format", "json", expected=expected, contains=contains,
                  render_failure=status is None, environment=environment)
    assert snapshot() == before, label
    if status is None:
        return
    assert (args.output / f"{label}.stderr").read_bytes() == b"", label
    report = json.loads(payload)
    assert report["schemaVersion"] == 1
    assert report["declaredSelection"]["status"] == status, report["declaredSelection"]
    assert all(report[phase] == "unassessed" for phase in ("jointPreparation", "imperativeDemand", "rendering"))
    if text:
        human = run(args, label + "-text", *command, expected=expected, render_failure=False, environment=environment)
        assert f"Declared scope  {status}".encode() in human, human
        assert b"Joint preparation and checks  unassessed" in human, human
        assert (args.output / f"{label}-text.stderr").read_bytes() == b"", label
    if repeat:
        repeated = run(args, label + "-repeat", *command, "--format", "json", expected=expected,
                       render_failure=False, environment=environment)
        assert repeated == payload
        assert (args.output / f"{label}-repeat.stderr").read_bytes() == b"", label
    assert snapshot() == before, label
    return report


def verify_inspected_package(report, role, package, lock=None):
    with ZipFile(package) as archive:
        raw_descriptor = archive.read("package.yaml")
        descriptor = yaml.safe_load(raw_descriptor)
    admitted = report["scope"][role]
    assert admitted["id"] == descriptor["id"] and admitted["version"] == descriptor["version"]
    assert admitted["archiveSha256"] == digest(package.read_bytes())
    assert admitted["descriptorSha256"] == digest(raw_descriptor)
    proof = "verified-lock" if lock else "verified-local-selection"
    assert admitted["proof"] == dict(source=proof, lockPath=lock), admitted


def verify_inspected_member(archive, member, type_name):
    jar = archive.read(member["path"])
    assert member["sha256"] == digest(jar), member
    with ZipFile(io.BytesIO(jar)) as contents:
        assert type_name.replace(".", "/") + ".class" in contents.namelist(), type_name


def bindings_by_role(report):
    return {entry["role"]: entry for entry in report["bindings"]}


def verify_stock_inspection(report, application, operator, app_lock, ops_lock):
    verify_inspected_package(report, "application", application, app_lock)
    verify_inspected_package(report, "operations", operator, ops_lock)
    occurrences = {row["id"]: row for row in report["occurrences"]}
    sources = {row["occurrence"]: row for row in report["sources"]}
    assert len(occurrences) == len(sources) == 2
    with ZipFile(application) as archive:
        views = {row["mount"]: row for row in yaml.safe_load(archive.read("package.yaml"))["preparation"]["views"]}
        for role, binding in bindings_by_role(report).items():
            occurrence = occurrences[binding["occurrence"]]
            source = sources[occurrence["id"]]
            mount = role.removesuffix(".audit")
            view = views[mount]
            member = occurrence["viewJar"]
            assert (occurrence["mount"], occurrence["sourceMember"]) == (mount, view["sourceMember"])
            assert member["path"] == view["jar"]
            verify_inspected_member(archive, member, view["type"])
            verify_inspected_member(archive, occurrence["sourceType"]["member"], "records.supplier.RecordsSettings")
            assert source["type"] == occurrence["sourceType"]
            assert source["constructionPath"] == binding["constructionPath"]
            assert source["constructionPath"].endswith("/" + view["sourceMember"])
            assert binding["declaration"] == dict(owner=view["type"], member="audit", argument=1,
                                                   jarSha256=member["sha256"])
            assert source["declaration"] == dict(binding["declaration"], member="source", argument=0)
    with ZipFile(operator) as archive:
        for original in report["inventory"]["originals"]:
            concrete = original["concreteType"]
            assert concrete["name"] == "io.schelm.ops.ReferencePostgres"
            verify_inspected_member(archive, concrete["member"], concrete["name"])


def exercise_documented_inspection(args, cli, checkout, application, operator):
    """Run the mixed-proof commands shown in modules/cli/README.md from the Stock Records checkout."""
    run(args, "stock-guide-operator", cli, "resolve", "--operations", "platform", "-s", "test", "--write-lock",
        cwd=checkout)
    run(args, "stock-guide-application", cli, "resolve", "--deployment", "orders", "-s", "test", cwd=checkout)
    before = read_tree(checkout)
    human = run(args, "stock-guide-text", cli, "ops", "inspect", "./schelm.yaml", "-s", "test", cwd=checkout).decode()
    description = " · “Storage selected by this Records integration.”"
    for line in [
        "Declared scope  satisfied · 2/2 mounted roles · 2/2 Model inputs · 0 unverified assignments",
        "  satisfied  primaryRecords.audit  io.schelm.api.PostgresFacts",
        "    models/orders.yaml · primaryRecords.publicationKey = orders.database → pg-main" + description,
        "  satisfied  records.audit  io.schelm.api.PostgresFacts",
        "    models/orders.yaml · records.publicationKey = orders.audit → pg-archive" + description,
        "Joint preparation and checks  unassessed",
        "Imperative demand  unassessed",
        "Rendering  unassessed",
    ]:
        assert line in human.splitlines()
    machine = run(args, "stock-guide-json", cli, "ops", "inspect", "--deployment", "orders",
                  "-s", "test", "--format", "json", cwd=checkout)
    report = json.loads(machine)
    assert report["declaredSelection"]["status"] == "satisfied"
    verify_stock_inspection(report, application, operator, None, "locks/test/operations/platform.lock")
    assert read_tree(checkout) == before


def exercise_stock_inspection(args, cli, checkout, application, operator, archive_path):
    """Witness the Stock Records journey, CLI automation outcomes and independent delivery requirement check.

    See docs/adopter-journey/database-publications.md#inspect-and-render-the-selected-stage,
    modules/cli/README.md#inspect-a-deployments-declared-operations and
    docs/adopter-journey/independent-delivery.md#5-meet-a-new-application-requirement-locally.
    """
    app_lock = "locks/test/deployments/orders.lock"
    ops_lock = "locks/test/operations/platform.lock"
    model_path = checkout / "models/orders.yaml"
    archive_fact = archive_path.read_bytes()
    model = model_path.read_bytes()

    def inspect(label, stage="test", **options):
        return inspect_deployment(args, "stock-inspect-" + label, cli, checkout, "-s", stage, **options)

    def assignments(report):
        return {role: row["resolution"]["handle"] for role, row in bindings_by_role(report).items()}

    satisfied = inspect("test", text=True, repeat=True)
    verify_stock_inspection(satisfied, application, operator, app_lock, ops_lock)
    assert assignments(satisfied) == {"records.audit": "pg-archive", "primaryRecords.audit": "pg-main"}
    assert len(satisfied["inventory"]["originals"]) == 2
    assert sum(len(row["aliases"]) for row in satisfied["inventory"]["originals"]) == 3
    assert bindings_by_role(satisfied)["records.audit"]["resolution"]["publicationOrigin"] == "inventory/archive.database.yaml#/"
    traps = [
        ("noSelectedConstruction", 5, "JOINT_PREPARATION", "noSelectedConstruction"),
        ("noImperativePreparation", 5, "JOINT_PREPARATION", "Archived imperative preparer tripwire"),
        ("noRendererExecution", 9, "RENDER", "Archived renderer tripwire"),
    ]
    options = os.environ.get("SCHELM_OPTS", "")
    armed = " ".join(f"-Dschelm.qualify.{property_name}=true" for property_name, *_ in traps)
    armed_report = inspect("all-execution-traps-armed", environment=dict(os.environ, SCHELM_OPTS=f"{options} {armed}"))
    assert armed_report == satisfied
    before = read_tree(checkout)
    for property_name, code, phase, message in traps:
        environment = dict(os.environ, SCHELM_OPTS=f"{options} -Dschelm.qualify.{property_name}=true")
        run(args, "stock-render-trap-" + property_name, cli, "render", "--checkout", checkout, "-s", "test",
            "--stacktrace", expected=code, contains=(phase, message), environment=environment)
        assert read_tree(checkout) == before
    for role, pin, other in [("application", app_lock, ops_lock), ("operations", ops_lock, app_lock)]:
        path = checkout / pin
        original = path.read_bytes()
        path.unlink()
        try:
            if role == "operations":
                run(args, "stock-inspect-optional-operator-resolve", cli, "resolve", "--checkout", checkout,
                    "--operations", "platform", "-s", "test")
            optional = inspect("optional-" + role)
            verify_inspected_package(optional, role, application if role == "application" else operator)
            verify_inspected_package(optional, "operations" if role == "application" else "application",
                                     operator if role == "application" else application, other)
        finally:
            path.write_bytes(original)

    prod = inspect("prod", "prod")
    prod_locks = ("locks/prod/deployments/orders.lock", "locks/prod/operations/platform.lock")
    verify_stock_inspection(prod, application, operator, *prod_locks)
    primary = bindings_by_role(prod)["primaryRecords.audit"]
    assert assignments(prod) == {"records.audit": "pg-archive", "primaryRecords.audit": "pg-dedicated"}
    assert primary["assignment"] == dict(handle="pg-dedicated", origin="assignments/orders-prod.yaml",
                                         member="/roles/primaryRecords.audit")
    assert primary["resolution"]["matchedKey"] is None
    replaced = next(row for row in prod["inventory"]["originals"] if row["handle"] == "pg-main")
    assert replaced["origin"] == "inventory/primary-prod.database.yaml#/"
    assert replaced["replacedOrigin"] == "inventory/primary.database.yaml#/"
    assert replaced["replacementDeclaration"] == "ops.schelm.yaml#/stages/prod/fragments/0/replaces/0"
    for role, pin in zip(("application", "operations"), prod_locks):
        path = checkout / pin
        original = path.read_bytes()
        path.unlink()
        try:
            inspect("missing-" + role + "-pin", "prod", expected=6, contains=("LOCK", Path(pin).name))
        finally:
            path.write_bytes(original)
    app_pin = checkout / prod_locks[0]
    original_pin = app_pin.read_bytes()
    try:
        sha = digest(application.read_bytes()).encode()
        assert sha in original_pin
        app_pin.write_bytes(original_pin.replace(sha, b"0" * 64))
        inspect("changed-pin", "prod", expected=6, contains=("LOCK", "Missing locally resolved Package archive"))
    finally:
        app_pin.write_bytes(original_pin)

    try:
        absent = yaml.safe_load(model)
        del absent["primaryRecords"]
        write_yaml(model_path, absent)
        partial = inspect("pending-source", expected=14, text=True, repeat=True)
        assert partial["intrinsicOperations"]["inventory"] == "complete"
        assert {role: row["status"] for role, row in bindings_by_role(partial).items()} == {
            "records.audit": "satisfied", "primaryRecords.audit": "pending"}
        assert partial["declaredSelection"]["sourceInputs"] == dict(satisfied=1, pending=1)
        assert b"pending  primaryRecords.audit" in (args.output / "stock-inspect-pending-source-text.stdout").read_bytes()
        write_yaml(archive_path, dict(yaml.safe_load(archive_fact), keys=["another.audit"]))
        blocked = inspect("known-blocker-with-pending", expected=13)
        assert bindings_by_role(blocked)["records.audit"]["status"] == "missing"
        assert bindings_by_role(blocked)["primaryRecords.audit"]["status"] == "pending"
        model_path.write_bytes(model)
        missing = inspect("missing", expected=13, text=True, repeat=True)
        assert bindings_by_role(missing)["primaryRecords.audit"]["resolution"]["handle"] == "pg-main"
        assert bindings_by_role(missing)["records.audit"]["status"] == "missing"
        assert any(row["handle"] == "pg-archive" for row in missing["inventory"]["originals"])
        assert b"missing  records.audit" in (args.output / "stock-inspect-missing-text.stdout").read_bytes()
        write_yaml(archive_path, dict(yaml.safe_load(archive_fact), keys=["orders.database"]))
        conflict = inspect("conflicting", expected=13)
        assert [row["status"] for row in conflict["bindings"]] == ["conflicting", "missing"]
        duplicate, = conflict["inventory"]["conflicts"]
        assert duplicate["effective"] and duplicate["key"] == "orders.database"
        assert {duplicate["firstOrigin"], duplicate["secondOrigin"]} == {
            "inventory/primary.database.yaml#/", "inventory/archive.database.yaml#/"}
        run(args, "stock-inspect-conflict-validate", cli, "ops", "validate", "--checkout", checkout,
            "-s", "test", expected=5, contains=("orders.database",))
        write_yaml(archive_path, dict(yaml.safe_load(archive_fact), host="blocked.test.internal"))
        inspect("declared-satisfied-before-joint-rejection")
        before = read_tree(checkout)
        run(args, "stock-inspect-joint-rejection", cli, "render", "--checkout", checkout, "-s", "test",
            "--stacktrace", expected=5, contains=("JOINT_PREPARATION", "Archive endpoint policy"))
        assert read_tree(checkout) == before
    finally:
        archive_path.write_bytes(archive_fact)
        model_path.write_bytes(model)

    cold_checkout = args.output / "stock-inspect-cold"
    shutil.copytree(checkout, cold_checkout)
    prepared = cold_checkout / ".schelm/prepared"
    shutil.rmtree(prepared)
    cold = inspect_deployment(args, "stock-inspect-cold", cli, cold_checkout, "-s", "test", cold=True)
    assert cold == satisfied
    assert {path.name for path in prepared.iterdir()} == {
        digest(application.read_bytes()), digest(operator.read_bytes())}
    cached_app = cold_checkout / ".schelm/packages" / digest(application.read_bytes()) / "product.zip"
    cached_app.unlink()
    inspect_deployment(args, "stock-inspect-missing-cached-application", cli, cold_checkout,
                       "-s", "test", expected=6, contains=("LOCK", "Missing locally resolved Package archive"))
    run(args, "stock-validate-only-operator-cached", cli, "ops", "validate", "--checkout", cold_checkout,
        "--operations", "platform", "-s", "test")


def exercise_inspected_origins(args, cli, checkout):
    scratch = args.output / "stock-inspect-deep-origins"
    shutil.copytree(checkout, scratch)
    operators = scratch / "ops.schelm.yaml"
    policy_path = scratch / "schelm-repo.yaml"
    settings = yaml.safe_load(operators.read_text())
    policy = yaml.safe_load(policy_path.read_text())
    prefix = "/".join([("long-component-" + str(i)) * 8 for i in range(5)])
    for row in settings["shared"]:
        old_path = scratch / row["path"]
        row["path"] = f"{prefix}/{old_path.name}"
        destination = scratch / row["path"]
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(old_path, destination)
    assignments = policy["deployments"]["orders"]["assignments"]
    old_assignment = scratch / assignments["prod"]
    assignments["prod"] = f"{prefix}/{old_assignment.name}"
    shutil.copyfile(old_assignment, scratch / assignments["prod"])
    write_yaml(operators, settings)
    write_yaml(policy_path, policy)

    report = inspect_deployment(args, "stock-inspect-deep-origins", cli, scratch, "-s", "prod", repeat=True)
    assert report["scope"]["stage"] == "prod"
    originals = {row["handle"]: row for row in report["inventory"]["originals"]}
    archive = originals["pg-archive"]
    roles = bindings_by_role(report)
    expected_archive = f"{prefix}/archive.database.yaml#/"
    expected_replaced = f"{prefix}/primary.database.yaml#/"
    assert len(expected_archive) > 512 and len(assignments["prod"]) > 512
    for origin, expected in [
        (archive["origin"], expected_archive),
        (archive["aliases"][0]["origin"], expected_archive),
        (roles["records.audit"]["resolution"]["publicationOrigin"], expected_archive),
        (originals["pg-main"]["replacedOrigin"], expected_replaced),
        (roles["primaryRecords.audit"]["assignment"]["origin"], assignments["prod"]),
    ]:
        assert origin in (expected, None), (origin, expected)
    assert originals["pg-main"]["replacementDeclaration"] == "ops.schelm.yaml#/stages/prod/fragments/0/replaces/0"


def exercise_inspected_catalog(args, cli, checkout):
    descriptor = checkout / "schelm.yaml"
    original = descriptor.read_bytes()
    catalog = checkout / "models/catalog.yaml"
    config = yaml.safe_load(original)
    config["models"]["inputs"] = {"catalog": "models/catalog.yaml"}
    write_yaml(descriptor, config)
    selection = ("-s", "test")
    try:
        for key, handle, host in [("billing.database", "pg-main", "primary.test.internal"),
                                  ("orders.audit", "pg-archive", "archive.test.internal")]:
            write_yaml(catalog, {"publicationKey": key})
            evidence = inspect_deployment(args, "stock-catalog-" + handle, cli, checkout, *selection)
            primary = bindings_by_role(evidence)["primaryRecords.audit"]
            assert primary["evaluatedKey"] == key and primary["resolution"]["handle"] == handle
            run(args, "stock-catalog-render-" + handle, cli, "render", "--checkout", checkout, *selection)
            manifest = yaml.safe_load((checkout / "published/orders/test/application.yaml").read_text())
            assert manifest["data"]["primaryHost"] == host

        catalog.unlink()
        inspect_deployment(args, "stock-catalog-missing", cli, checkout, *selection,
                           expected=4, contains=("DATA_INPUTS",))
        catalog.mkdir()
        inspect_deployment(args, "stock-catalog-not-file", cli, checkout, *selection,
                           expected=4, contains=("DATA_INPUTS",))
        catalog.rmdir()
        write_yaml(catalog, {"publicationKey": ""})
        inspect_deployment(args, "stock-catalog-invalid", cli, checkout, *selection,
                           expected=5, contains=("DATA_INPUTS", "publicationKey"))
    finally:
        descriptor.write_bytes(original)
        if catalog.is_dir():
            catalog.rmdir()
        else:
            catalog.unlink(missing_ok=True)
    run(args, "stock-catalog-original-render", cli, "render", "--checkout", checkout, *selection)


def reject_inspected_catalog_contract(args, cli, checkout, application):
    scratch = args.output / "stock-inspect-wrong-catalog"
    shutil.copytree(checkout, scratch, ignore=shutil.ignore_patterns(".schelm", "locks"))
    altered = scratch / "packages" / application.name
    with ZipFile(application) as original, ZipFile(altered, "w") as archive:
        descriptor = yaml.safe_load(original.read("package.yaml"))
        wrong_type = descriptor["roots"]["application"]["type"]
        descriptor["inputs"]["catalog"].update(type=wrong_type, schemas=[wrong_type + ".schema.json"])
        for entry in original.infolist():
            content = yaml.safe_dump(descriptor).encode() if entry.filename == "package.yaml" else original.read(entry)
            archive.writestr(entry, content)
    run(args, "stock-wrong-catalog-resolve", cli, "resolve", "--checkout", scratch, "-s", "test")
    inspect_deployment(args, "stock-wrong-catalog-inspect", cli, scratch, "-s", "test", "--stacktrace",
                       expected=6, contains=("PACKAGE_LOADING", "same-named direct LINK"))


def exercise_inspected_inventory(args, cli, checkout, operator):
    stage = checkout / "stages/test.yaml"
    assignment = checkout / "assignments/orders-test.yaml"
    original_stage = stage.read_bytes()
    original_assignment = assignment.read_bytes()
    target = ("-s", "test")
    common = "pg-" + "x" * 512
    available = common + "-available "
    deferred = common + "-deferred\t\u200b"
    try:
        environment = yaml.safe_load(original_stage)
        inventory = environment["inventory"]
        primary = inventory["databases"]["primary"]
        primary["failDescription"] = True
        write_yaml(stage, environment)
        warning = inspect_deployment(args, "a1-inspect-description-warning", cli, checkout, *target)
        assert any(row["code"] == "description-unavailable" for row in warning["problems"])
        original = next(row for row in warning["inventory"]["originals"] if row["handle"] == "primary")
        assert original["description"] is None

        inventory["databases"][available] = inventory["databases"].pop("primary")
        inventory.update(deferredHandle=deferred, deferred={"host": "unknown.test.internal"})
        write_yaml(stage, environment)
        write_yaml(assignment, {"roles": {"database": available, "dedicatedArchive": deferred}})
        result = inspect_deployment(args, "a1-inspect-exact-handles", cli, checkout, *target,
                                    expected=14, repeat=True)
        originals = {row["handle"]: row for row in result["inventory"]["originals"]}
        assert available in originals and deferred in originals
        selected = bindings_by_role(result)["database"]
        assert selected["resolution"]["handle"] == selected["assignment"]["handle"] == available
        assert selected["assignment"] == dict(handle=available, origin="assignments/orders-test.yaml", member="/roles/database")
        expected_origin = f"stages/test.yaml#/inventory/databases/{available}"
        assert originals[available]["origin"] in (expected_origin, None)
        assert {alias["key"] for alias in originals[available]["aliases"]} == {"orders.database", "billing.database"}
        contract = selected["contract"]
        assert contract["name"] == API
        with ZipFile(operator) as archive:
            verify_inspected_member(archive, contract["member"], API)
        assert result["intrinsicOperations"] == dict(mode="inspection", models="completed", inventory="pending")
        unresolved = next(row for row in result["inventory"]["pending"] if row["handle"] == deferred)
        assert unresolved["key"] is None and unresolved["origin"] == "stages/test.yaml#/inventory/deferred"
        assert originals[unresolved["handle"]]["concreteType"]["name"] == "records.ops.a1.PendingEndpoint"
        unverified, = result["unverifiedAssignments"]
        assert unverified["role"] == "dedicatedArchive" and unverified["assignment"]["handle"] == deferred
        encoded = (args.output / "a1-inspect-exact-handles.stdout").read_bytes()
        assert b"\\t\\u200b" in encoded.lower()
        run(args, "a1-inspect-unknown-publication-validate", cli, "ops", "validate", "--checkout", checkout,
            *target, expected=5, contains=("FACT_INVENTORY", "selector getter failed", "PendingEndpoint via getPossibleKey"))

        write_yaml(assignment, {"roles": {"database": deferred}})
        result = inspect_deployment(args, "a1-inspect-pending-target", cli, checkout, *target, expected=14)
        waiting = bindings_by_role(result)["database"]
        assert waiting["status"] == "pending" and waiting["resolution"] is None
        assert waiting["assignment"]["handle"] == deferred
    finally:
        stage.write_bytes(original_stage)
        assignment.write_bytes(original_assignment)


def exercise_inspection_model_failures(args, cli, checkout):
    cases = [
        ("application-missing", "models/orders.yaml", None, 4, "MODEL_SOURCES"),
        ("application-invalid", "models/orders.yaml", b"name: ''\n", 5, "APPLICATION_MODEL"),
        ("environment-invalid", "stages/common.yaml", b"unknown: 42\n", 5, "ENVIRONMENT_MODEL"),
    ]
    for label, relative, changed, status, phase in cases:
        source = checkout / relative
        original = source.read_bytes()
        try:
            if changed is None:
                source.unlink()
            else:
                source.write_bytes(changed)
            inspect_deployment(args, "stock-inspect-" + label, cli, checkout, "-s", "test",
                               expected=status, contains=(phase,))
        finally:
            source.write_bytes(original)


def inspect_preparation(args, checkout, stock_checkout):
    consumer = args.output / "preparation-completeness"
    source = consumer / "src/test/groovy"
    source.mkdir(parents=True)
    shutil.copyfile(ROOT / "qualification/fixtures/PreparationCompletenessDocumentaryTest.groovy",
                    source / "PreparationCompletenessDocumentaryTest.groovy")
    (consumer / "settings.gradle").write_text("""
pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement {
    repositories {
        mavenLocal { content { includeGroup 'io.schelm' } }
        mavenCentral()
    }
}
rootProject.name = 'finished-preparation-completeness'
""")
    (consumer / "build.gradle").write_text(f"""
plugins {{
    id 'groovy'
    id 'com.blackbuild.convention.groovy' version '4.3.0-rc.2'
}}
groovyDependencies {{ groovyVersion = '5.1.3' }}
java {{ toolchain {{ languageVersion = JavaLanguageVersion.of(21) }} }}
dependencies {{
    spock 'org.spockframework:spock-core:2.4-groovy-5.0'
    testImplementation 'io.schelm:schelm-runtime:{args.engine}'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}}
tasks.named('test') {{
    systemProperty 'schelm.checkout', providers.gradleProperty('finishedCheckout').get()
    systemProperty 'schelm.ordersVersion', '{ORDERS_VERSION}'
    systemProperty 'schelm.stockCheckout', providers.gradleProperty('stockCheckout').get()
    systemProperty 'schelm.stockOrdersVersion', '{STOCK_ORDERS_VERSION}'
}}
""")
    run(args, "selected-preparation-documentary", ROOT / "gradlew", "-p", consumer, "--offline", "--max-workers=2",
        f"-Dmaven.repo.local={args.repository}", f"-PfinishedCheckout={checkout}", f"-PstockCheckout={stock_checkout}", "check")


@contextmanager
def without_producer_sources(args):
    sources = sorted((args.output / "producers").glob("*/src"))
    assert sources, "Expected generated producer sources before documentary qualification"
    temporary = Path(mkdtemp(prefix="producer-sources-", dir=args.output))
    try:
        with ExitStack() as restore:
            for source in sources:
                parked = temporary / source.parent.name
                source.rename(parked)
                restore.callback(parked.rename, source)
            for source in sources:
                assert not source.exists(), f"Producer sources still present: {source}"
            print(f"Inspect finished Packages with {len(sources)} producer source directories unavailable", flush=True)
            yield
    finally:
        # Leave any sources that could not be restored available for recovery.
        if not any(temporary.iterdir()):
            temporary.rmdir()


def exercise_stock_records(args, cli):
    """Execute the Stock Records example in modules/cli/README.md#inspect-a-deployments-declared-operations."""
    supplier = build_records_supplier(args, "3.0", "io.schelm.api.PostgresFacts")
    views = [dict(type="records.supplier.RecordsView", mount=member, sourceMember=member)
             for member in ("records", "primaryRecords")]
    product = dict(definition("application", "orders", STOCK_ORDERS_VERSION, "records.apps.Orders"), views=views,
                   catalog="records.apps.RecordsCatalog",
                   script=(ROOT / "qualification/fixtures/stock-records.render.groovy").read_text())
    source = (ROOT / "qualification/fixtures/StockOrders.groovy").read_text().removeprefix(HEADER)
    application = project(args, "orders", STOCK_ORDERS_VERSION, source,
                          [f"{GROUP}:records-supplier:3.0"], product, contract_version=None)
    operator = args.repository / "io/schelm/ops-package" / REFERENCE_OPS_VERSION / f"ops-package-{REFERENCE_OPS_VERSION}.zip"
    with ZipFile(application) as archive:
        descriptor = yaml.safe_load(archive.read("package.yaml"))
        member = f"lib/{supplier.name}"
        assert descriptor["preparation"]["views"] == [dict(view, jar=member) for view in views]
        assert not descriptor.get("requiresContracts")
        assert archive.read(member) == supplier.read_bytes()
        assert archive.read("render/records.render.groovy").decode() == product["script"]

    checkout = args.output / "stock-records"
    (checkout / "published").mkdir(parents=True)
    fragments = [{"path": f"inventory/{name}.database.yaml", "key": handle}
                 for name, handle in [("primary", "pg-main"), ("archive", "pg-archive")]]
    project_model = dict(
        profiles={"default": {"package": dict(id="reference-ops", version=REFERENCE_OPS_VERSION,
                                                      location=install_file(checkout, operator))}},
        shared=fragments,
        stages={
            "test": {"environment": "stages/common.yaml"},
            "prod": {"environment": "stages/common.yaml", "fragments": [
                {"path": "inventory/primary-prod.database.yaml", "key": "pg-main", "replaces": ["pg-main"]},
                {"path": "inventory/dedicated.database.yaml", "key": "pg-dedicated"},
            ]},
        },
    )
    write_yaml(checkout / "ops.schelm.yaml", project_model)
    write_yaml(checkout / "stages/common.yaml", {})
    deployment_path = checkout / "schelm.yaml"
    deployment = dict(
        deploymentId="orders",
        applicationPackage=dict(id="orders", version=STOCK_ORDERS_VERSION, location=install_file(checkout, application)),
        models=dict(application="models/orders.yaml"), render=dict(defaultNamespace="orders", output="published/orders"),
    )
    write_yaml(deployment_path, deployment)
    policy_path = checkout / "schelm-repo.yaml"
    policy = dict(stages={"test": {"production": False}, "prod": {"production": True}},
                  deployments={"orders": dict(descriptor="schelm.yaml", operationsContext="platform")},
                  operationsProjects={"platform": {"project": "ops.schelm.yaml"}})
    write_yaml(policy_path, policy)
    write_yaml(checkout / "models/orders.yaml", dict(version=STOCK_ORDERS_VERSION, name="orders",
               records={"publicationKey": "orders.audit"}, primaryRecords={"publicationKey": "orders.database"}))
    for name, keys, description, host in [
            ("primary", ["orders.database", "billing.database"], "Storage for current orders.", "primary.test.internal"),
            ("archive", ["orders.audit"], "Long-term order records.", "archive.test.internal"),
            ("primary-prod", ["orders.database"], "Production storage for current orders.", "primary.prod.internal"),
            ("dedicated", ["production.dedicated"], "Dedicated production endpoint.", "dedicated.prod.internal"),
    ]:
        write_yaml(checkout / f"inventory/{name}.database.yaml", dict(keys=keys, description=description, host=host, port=5432))

    with without_producer_sources(args):
        exercise_documented_inspection(args, cli, checkout, application, operator)
    run(args, "stock-records-test-application", cli, "resolve", "--checkout", checkout, "-s", "test",
        "--deployment", "orders", "--write-lock")
    run(args, "stock-records-prod-operator", cli, "resolve", "--operations", "platform",
        "-s", "prod", "--write-lock", cwd=checkout)
    run(args, "stock-records-prod-application", cli, "resolve", "--deployment", "orders",
        "-s", "prod", "--write-lock", cwd=checkout)
    app_pin = checkout / "locks/test/deployments/orders.lock"
    lock = app_pin.read_bytes()
    run(args, "stock-records-schemas", cli, "schemas", "-s", "test", "--checkout", checkout)
    associations = yaml.safe_load((checkout / "schemas/test/deployments/orders/associations.yaml").read_text())["files"]
    assert all(associations[row["path"]] == "io.schelm.ops.ReferencePostgres.schema.json" for row in fragments)

    def render(label, stage, primary):
        run(args, label, cli, "render", "--checkout", checkout, "-s", stage)
        manifest = yaml.safe_load((checkout / f"published/orders/{stage}/application.yaml").read_text())
        assert manifest["kind"] == "ConfigMap" and manifest["metadata"]["name"] == "orders"
        assert manifest["data"] == dict(archiveHost="archive.test.internal", primaryHost=primary)

    report = yaml.safe_load(run(args, "stock-records-validate", cli, "ops", "validate", "--checkout", checkout, "-s", "test"))
    assert set(report["factKeys"]) == {"pg-main", "pg-archive"}
    render("stock-records-test", "test", "primary.test.internal")
    render("stock-records-replacement", "prod", "primary.prod.internal")
    assignment = "assignments/orders-prod.yaml"
    policy["deployments"]["orders"]["assignments"] = {"prod": assignment}
    write_yaml(policy_path, policy)
    write_yaml(checkout / assignment, {"roles": {"primaryRecords.audit": "pg-dedicated"}})
    render("stock-records-assignment", "prod", "dedicated.prod.internal")
    render("stock-records-replay", "test", "primary.test.internal")
    assert app_pin.read_bytes() == lock
    archive_path = checkout / fragments[1]["path"]
    with without_producer_sources(args):
        exercise_stock_inspection(args, cli, checkout, application, operator, archive_path)
        exercise_inspected_origins(args, cli, checkout)
        exercise_inspected_catalog(args, cli, checkout)
        reject_inspected_catalog_contract(args, cli, checkout, application)
        exercise_inspection_model_failures(args, cli, checkout)
    original = archive_path.read_bytes()
    try:
        write_yaml(archive_path, dict(yaml.safe_load(original), keys=["another.audit"]))
        run(args, "stock-records-valid-with-missing-requirement", cli, "ops", "validate", "--checkout", checkout, "-s", "test")
        before = read_tree(checkout)
        run(args, "stock-records-missing-publication", cli, "render", "--checkout", checkout, "-s", "test", expected=5,
            contains=("JOINT_PREPARATION", "records.audit", "MISSING"))
        assert read_tree(checkout) == before
    finally:
        archive_path.write_bytes(original)
    exercise_database_cutover(args, cli, application, operator)
    patch = project(args, "orders", STOCK_ORDERS_PATCH, source, [f"{GROUP}:records-supplier:3.0"],
                    dict(product, version=STOCK_ORDERS_PATCH), contract_version=None)
    exercise_stage_branches(args, cli, application, patch, operator)
    return checkout


def exercise_database_cutover(args, cli, application, operator):
    """Execute docs/adopter-journey/database-publications.md#move-one-deployment-to-a-new-database."""
    checkout = args.output / "database-cutover"
    context = "platform"
    deployments = {}
    project_model = dict(
        profiles={"default": {"package": dict(id="reference-ops", version=REFERENCE_OPS_VERSION,
                                                      location=operator.as_uri())}},
        stages={
            "test": {"environment": "ops/platform/test.yaml"},
            "prod": {"environment": "ops/platform/prod.yaml", "fragments": [
                dict(path="ops/platform/databases/primary-prod.database.yaml", key="pg-main", replaces=["pg-main"]),
            ]},
        },
        shared=[
            dict(path="ops/platform/databases/primary.database.yaml", key="pg-main"),
            dict(path="ops/platform/databases/new.database.yaml", key="pg-new"),
            dict(path="ops/platform/databases/archive.database.yaml", key="pg-archive"),
        ],
    )
    write_yaml(checkout / "ops/platform/project.yaml", project_model)
    write_yaml(checkout / "ops/platform/test.yaml", {})
    write_yaml(checkout / "ops/platform/prod.yaml", {})
    for name, key, host in [
            ("primary", "platform.database", "primary.test.internal"),
            ("primary-prod", "platform.database", "primary.prod.internal"),
            ("new", "platform.database.next", "new.test.internal"),
            ("archive", "orders.audit", "archive.test.internal"),
    ]:
        write_yaml(checkout / f"ops/platform/databases/{name}.database.yaml",
                   dict(keys=[key], host=host, port=5432))
    for name in ("orders", "billing"):
        descriptor = f"workloads/{name}/deployment.yaml"
        model = f"workloads/{name}/application.yaml"
        deployments[name] = dict(descriptor=descriptor, operationsContext=context)
        write_yaml(checkout / descriptor, dict(
            deploymentId=name, applicationPackage=dict(id="orders", version=STOCK_ORDERS_VERSION,
                                                        location=application.as_uri()),
            models=dict(application=model), render=dict(defaultNamespace=name, output=f"published/{name}")))
        write_yaml(checkout / model, dict(name=name, version=STOCK_ORDERS_VERSION,
                                          records={"publicationKey": "orders.audit"},
                                          primaryRecords={"publicationKey": "platform.database"}))
    policy_path = checkout / "schelm-repo.yaml"
    policy = dict(deployments=deployments, operationsProjects={context: {"project": "ops/platform/project.yaml"}},
                  stages={"test": {"production": False}, "prod": {"production": True}})
    write_yaml(policy_path, policy)

    def invoke(label, *command, target, stage="test"):
        return run(args, f"database-cutover-{stage}-{label}", cli, *command, "--checkout", checkout, "-s", stage, *target)

    def render(phase, deployment, expected_host, *, stage="test"):
        invoke(f"{phase}-{deployment}", "render", target=("--deployment", deployment), stage=stage)
        manifest_path = checkout / f"published/{deployment}/{stage}/application.yaml"
        manifest = yaml.safe_load(manifest_path.read_text())
        assert manifest["metadata"]["name"] == deployment
        assert manifest["data"] == dict(archiveHost="archive.test.internal", primaryHost=expected_host), (
            phase, deployment, stage, manifest["data"])
        return manifest_path.read_bytes()

    invoke("resolve-operations", "resolve", target=("--operations", context))
    inventory = yaml.safe_load(invoke("validate-operations", "ops", "validate", target=("--operations", context)))
    assert set(inventory["factKeys"]) == {"pg-main", "pg-new", "pg-archive"}
    for deployment in deployments:
        invoke(f"resolve-{deployment}", "resolve", target=("--deployment", deployment))
    render("before", "orders", "primary.test.internal")
    billing_before = render("before", "billing", "primary.test.internal")

    write_pins(args, "database-cutover-prod", cli, checkout, "prod", context, "--deployment", "orders")
    invoke("billing-pin", "resolve", "--write-lock", target=("--deployment", "billing"), stage="prod")
    inventory = yaml.safe_load(invoke("validate-operations", "ops", "validate",
                                      target=("--operations", context), stage="prod"))
    assert inventory["stage"] == "prod" and set(inventory["factKeys"]) == {"pg-main", "pg-new", "pg-archive"}
    prod_locks = checkout / "locks/prod"
    reviewed_pins = read_tree(prod_locks)
    assert set(reviewed_pins) == {Path(path) for path in (
        "operations/platform.lock", "deployments/orders.lock", "deployments/billing.lock")}
    prod_before = {deployment: render("before", deployment, "primary.prod.internal", stage="prod")
                   for deployment in deployments}

    assignment = "assignments/orders-test.yaml"
    deployments["orders"]["assignments"] = {"test": assignment}
    write_yaml(policy_path, policy)
    write_yaml(checkout / assignment, {"roles": {"primaryRecords.audit": "pg-new"}})
    render("after", "orders", "new.test.internal")
    assert render("after", "billing", "primary.test.internal") == billing_before
    for deployment, before in prod_before.items():
        assert render("after", deployment, "primary.prod.internal", stage="prod") == before
    assert read_tree(prod_locks) == reviewed_pins


def verify_resolve_proof(stderr, role, identity, expected_digest, expected_proof):
    prefix = f"INFO Verified {role} "
    lines = [line.removeprefix(prefix) for line in stderr.splitlines() if line.startswith(prefix)]
    assert len(lines) == 1, (role, identity, lines)
    actual_identity, digest_separator, evidence = lines[0].partition(" SHA-256 ")
    actual_digest, proof_separator, proof = evidence.partition(" (")
    assert (digest_separator and actual_identity == identity and actual_digest == expected_digest
            and proof_separator and proof == f"{expected_proof})"), (
        role, identity, expected_digest, expected_proof, lines[0])
    return dict(identity=actual_identity, sha256=actual_digest, proof=proof.removesuffix(")"))


def exercise_stage_branches(args, cli, application, patch, operator):
    """Execute docs/contracts/independent-operations.md#promoting-one-application-patch-through-stage-branches."""
    checkout = args.output / "stage-checkout"
    checkout.mkdir()
    app_descriptor = "workloads/orders/deployment.yaml"
    app_model = "workloads/orders/application.yaml"
    policy_path = checkout / "schelm-repo.yaml"
    out = checkout / "published/orders"
    stage_branches = {"dev": "verify-candidate", "approval": "acceptance-line", "prod": "release-line"}
    repo = dict(deployments={"orders": dict(descriptor=app_descriptor, operationsContext="shared", assignments={})},
                operationsProjects={"shared": {"project": "ops/shared/project.yaml"}},
                stages={stage: {"production": stage == "prod"} for stage in stage_branches})
    project_model = dict(profiles={"default": {"package": dict(id="reference-ops", version=REFERENCE_OPS_VERSION,
                                                                       location=operator.as_uri())}},
                         routes=[dict(suffix=".database.yaml", root="postgres")],
                         shared=[dict(path="ops/shared/archive.database.yaml", key="pg-archive")],
                         stages={})
    write_yaml(checkout / "ops/shared/archive.database.yaml", dict(keys=["orders.audit"], host="archive.internal", port=5432))
    for stage in stage_branches:
        environment = f"ops/shared/{stage}/environment.yaml"
        database = f"ops/shared/{stage}/primary.database.yaml"
        assignment = f"ops/shared/{stage}/assignments.yaml"
        alternate = f"ops/shared/{stage}/preferred.database.yaml"
        project_model["stages"][stage] = dict(environment=environment, fragments=[
            dict(path=database, key=f"pg-{stage}"), dict(path=alternate, key=f"preferred-{stage}")])
        repo["deployments"]["orders"]["assignments"][stage] = assignment
        write_yaml(checkout / environment, {})
        write_yaml(checkout / database, dict(keys=["orders.database"], host=f"default.{stage}.internal", port=5432))
        write_yaml(checkout / alternate, dict(keys=[f"orders.{stage}"], host=f"primary.{stage}.internal", port=5432))
        write_yaml(checkout / assignment, {"roles": {"primaryRecords.audit": f"preferred-{stage}"}})
    write_yaml(checkout / "ops/shared/project.yaml", project_model)
    write_yaml(policy_path, repo)
    (checkout / ".gitignore").write_text("/.schelm/\n/published/\n/schemas/\n/ops-schemas/\n")
    release_source = args.output / patch.name
    shutil.copyfile(patch, release_source)
    archive_digest = digest(patch.read_bytes())
    operator_digest = digest(operator.read_bytes())
    with ZipFile(patch) as archive:
        assert yaml.safe_load(archive.read("package.yaml"))["version"] == STOCK_ORDERS_PATCH

    def select_archive(version, source):
        write_yaml(checkout / app_descriptor, dict(
            deploymentId="orders", applicationPackage=dict(id="orders", version=version, location=source.as_uri()),
            models=dict(application=app_model), render=dict(defaultNamespace="orders", output="published/orders")))
        write_yaml(checkout / app_model, dict(name="orders", version=version,
                                            records={"publicationKey": "orders.audit"},
                                            primaryRecords={"publicationKey": "orders.database"}))

    def git(label, *command):
        return run(args, "stage-git-" + label, "git", "-C", checkout, *command).decode().strip()

    def invoke(label, *command, stage=None, **options):
        return run(args, "stage-" + label, cli, *command, "--checkout", checkout, "--deployment", "orders",
                   *(("-s", stage) if stage else ()), **options)

    def render(label, output_stage, version, **options):
        invoke(label, "render", **options)
        manifest = yaml.safe_load((out / output_stage / "application.yaml").read_text())
        assert manifest["metadata"]["annotations"]["schelm.io/package-version"] == version
        assert manifest["data"] == dict(archiveHost="archive.internal", primaryHost=f"primary.{output_stage}.internal")
        return manifest["data"]["primaryHost"]

    select_archive(STOCK_ORDERS_VERSION, application)
    git("init", "init", "-b", "common")
    git("user", "config", "user.name", "ScHelm qualification")
    git("email", "config", "user.email", "qualification@example.invalid")
    git("signing", "config", "commit.gpgsign", "false")
    git("common-add", "add", ".")
    git("common-commit", "commit", "-m", "Register stage-owned Operations and Orders")
    for stage, branch in stage_branches.items():
        git(stage + "-branch", "switch", "-c", branch, "common")
        write_yaml(policy_path, dict(repo, activeStage=stage))
        database = checkout / f"ops/shared/{stage}/primary.database.yaml"
        editor_schema = f"../../../ops-schemas/{stage}/deployments/orders/io.schelm.ops.ReferencePostgres.schema.json"
        database.write_text(f"# yaml-language-server: $schema={editor_schema}\n" + database.read_text())
        git(stage + "-policy", "commit", "-am", f"Select {stage} in the repository policy")
    write_pins(args, "stage-old-production", cli, checkout, "prod", "shared", "--deployment", "orders")
    render("old-production", "prod", STOCK_ORDERS_VERSION, stage="prod")
    git("old-pins-add", "add", "locks/prod")
    git("old-pins", "commit", "-m", "Pin current production archives")
    git("topic", "switch", "-c", "promote/orders-patch", "common")
    select_archive(STOCK_ORDERS_PATCH, release_source)
    git("patch", "commit", "-am", "Select the finished Orders patch")
    assert set(git("topic-files", "diff", "--name-only", "common").splitlines()) == {app_descriptor, app_model}
    promoted = {name: git(f"topic-{Path(name).stem}", "rev-parse", f"HEAD:{name}") for name in (app_descriptor, app_model)}
    receipts = {}
    for stage, branch in stage_branches.items():
        git(f"{stage}-switch", "switch", branch)
        if stage == "prod":
            branch = "candidate/orders-production"
            git("production-candidate", "switch", "-c", branch)
        git(f"{stage}-merge", "merge", "--no-ff", "--no-edit", "promote/orders-patch")
        blobs = {name: git(f"{stage}-{Path(name).stem}", "rev-parse", f"HEAD:{name}") for name in promoted}
        assert blobs == promoted
        assert not git(f"{stage}-policy-diff", "diff", "HEAD^1", "HEAD", "--", "schelm-repo.yaml", "ops")
        if stage == "prod":
            app_lock = checkout / "locks/prod/deployments/orders.lock"
            ops_lock = checkout / "locks/prod/operations/shared.lock"
            previous, old_app_pin, operator_pin = read_tree(out), app_lock.read_bytes(), ops_lock.read_bytes()
            invoke("production-stale-resolve", "resolve", stage=stage, expected=6, contains=("RESOLUTION", "application.version"))
            invoke("production-stale-render", "render", stage=stage, expected=6, contains=("LOCK", "application.version"))
            inspect_deployment(args, "stage-production-stale-inspect", cli, checkout,
                               "--deployment", "orders", "-s", stage, expected=6,
                               contains=("LOCK", "application.version"))
            app_lock.unlink()
            invoke("production-missing-pin", "render", stage=stage, expected=6, contains=("LOCK", "orders.lock"))
            assert read_tree(out) == previous
            app_lock.write_bytes(old_app_pin)
            invoke("production-update-pin", "resolve", "--write-lock", stage=stage)
            assert ops_lock.read_bytes() == operator_pin
            assert f"application.sha256={archive_digest}" in app_lock.read_text()
            assert git("production-pin-diff", "diff", "--name-only") == "locks/prod/deployments/orders.lock"
            proofs = {"application": "lock locks/prod/deployments/orders.lock",
                      "operations": "lock locks/prod/operations/shared.lock"}
        else:
            invoke(stage + "-wrong-assertion", "resolve", stage="prod", expected=3, contains=("conflicts with activeStage",))
            inspect_deployment(args, "stage-" + stage + "-wrong-inspection-stage", cli, checkout,
                               "--deployment", "orders", "-s", "prod", expected=3, contains=("conflicts with activeStage",))
            assert not (checkout / "locks" / stage).exists()
            proofs = dict(application="local selection", operations="local selection")
        # Record what the successful ordinary resolve actually admitted, before using it.
        resolve_label = stage + "-resolve"
        invoke(resolve_label, "resolve", stage=stage)
        stderr_path = args.output / f"stage-{resolve_label}.stderr"
        stderr = stderr_path.read_text()
        lock_policy = "required" if stage == "prod" else "optional"
        assert f"Verified Package products for stage {stage} ({lock_policy} locks)" in stderr
        admitted = {
            "application": verify_resolve_proof(stderr, "application", f"orders:{STOCK_ORDERS_PATCH}",
                                                archive_digest, proofs["application"]),
            "operations": verify_resolve_proof(stderr, "operations", f"reference-ops:{REFERENCE_OPS_VERSION}",
                                             operator_digest, proofs["operations"]),
        }
        if stage == "prod":
            git("production-pin-commit", "commit", "-am", "Review Orders patch Application pin")
        else:
            assert not (checkout / "locks" / stage).exists()
        if stage in ("dev", "prod"):
            validated = yaml.safe_load(invoke(stage + "-validate", "ops", "validate", stage=stage))
            assert validated["stage"] == stage and f"preferred-{stage}" in validated["factKeys"]
        invoke(stage + "-ops-schemas", "ops", "schemas", stage=stage)
        invoke(stage + "-schemas", "schemas", stage=stage)
        editor = invoke(stage + "-editor", "ops", "ide", "--editor", "vscode", stage=stage).decode()
        database = checkout / f"ops/shared/{stage}/primary.database.yaml"
        modeline = database.read_text().splitlines()[0]
        assert f"File: {database.relative_to(checkout)}\n{modeline}\n" in editor
        assert (database.parent / modeline.split("$schema=", 1)[1]).resolve().is_file()
        schema_path = checkout / f"schemas/{stage}/deployments/orders/associations.yaml"
        associations = yaml.safe_load(schema_path.read_text())["files"]
        assert (schema_path.parent / associations[app_model]).is_file()
        # Replay against the admitted cache while the patch source is unavailable.
        parked = release_source.with_suffix(".offline")
        release_source.rename(parked)
        try:
            report = inspect_deployment(args, "stage-" + stage + "-inspect", cli, checkout,
                                        "--deployment", "orders", "-s", stage)
            assert report["scope"]["stage"] == stage and report["scope"]["lockMode"] == lock_policy
            assert report["scope"]["application"]["modelFile"] == app_model
            assert report["scope"]["operations"]["environmentFile"] == f"ops/shared/{stage}/environment.yaml"
            for role, product in [("application", parked), ("operations", operator)]:
                lock = proofs[role].removeprefix("lock ") if stage == "prod" else None
                verify_inspected_package(report, role, product, lock)
            chosen = bindings_by_role(report)["primaryRecords.audit"]
            assert chosen["resolution"]["handle"] == f"preferred-{stage}"
            assert chosen["assignment"] == dict(handle=f"preferred-{stage}",
                origin=f"ops/shared/{stage}/assignments.yaml", member="/roles/primaryRecords.audit")
            endpoint = render(stage + "-cache-replay", stage, STOCK_ORDERS_PATCH, stage=stage)
            assert render(stage + "-implicit-stage", stage, STOCK_ORDERS_PATCH) == endpoint
        finally:
            parked.rename(release_source)
        cached = checkout / ".schelm/packages" / archive_digest / "product.zip"
        assert digest(cached.read_bytes()) == digest(release_source.read_bytes()) == archive_digest
        receipts[stage] = dict(branch=branch, commit=git(stage + "-head", "rev-parse", "HEAD"), blobs=blobs,
                               resolveStderr=stderr_path.name, lockPolicy=lock_policy, admitted=admitted, endpoint=endpoint)
        if stage == "prod":
            assert ops_lock.read_bytes() == operator_pin
            receipts[stage]["operatorPinSha256"] = digest(operator_pin)
    production_branch = stage_branches["prod"]
    git("production-release-switch", "switch", production_branch)
    git("production-release-advance", "merge", "--ff-only", receipts["prod"]["branch"])
    release_head = git("production-release-head", "rev-parse", "HEAD")
    assert release_head == receipts["prod"]["commit"]
    assert ops_lock.read_bytes() == operator_pin
    (args.output / "stage-promotion.json").write_text(json.dumps(dict(
        application=f"{GROUP}:orders-package:{STOCK_ORDERS_PATCH}", archiveSha256=archive_digest,
        blobs=promoted, stages=receipts, production=dict(branch=production_branch, commit=release_head)),
        indent=2) + "\n")
    exercise_mixed_stock(args, cli, checkout)


def exercise_mixed_stock(args, cli, control):
    """Witness docs/adopter-journey/gitops-repositories.md#central-operations-with-bounded-application-inputs."""
    checkout = args.output / "mixed-operations"
    shutil.copytree(control, checkout, ignore=shutil.ignore_patterns(".git", ".schelm", "locks", "published", "schemas", "ops-schemas"))
    policy_path = checkout / "schelm-repo.yaml"
    policy = yaml.safe_load(policy_path.read_text())
    policy["activeStage"] = "dev"
    policy["operationsProjects"]["platform"] = policy["operationsProjects"].pop("shared")
    policy["deployments"]["orders"]["operationsContext"] = "platform"
    del policy["deployments"]["orders"]["assignments"]["dev"]
    grant_root = "workloads/orders/ops-inputs"
    grant = dict(sourceRoot=grant_root, additions=True, replacements=True, assignments=True, replaceHandles=["pg-archive"])
    policy["applicationOperations"] = {"platform": {"orders": {"dev": grant}}}
    write_yaml(policy_path, policy)
    deployment_path = checkout / "workloads/orders/deployment.yaml"
    deployment = yaml.safe_load(deployment_path.read_text())
    file = f"{grant_root}/dedicated.database.yaml"
    write_yaml(checkout / file, dict(keys=["orders.dedicated"], host="dedicated.dev.internal", port=5432))
    changes = dict(fragments=[dict(path=file, key="orders-dedicated")])
    deployment["operationsChanges"] = {"dev": changes}
    write_yaml(deployment_path, deployment)

    def invoke(label, *command, target=("--deployment", "orders"), **options):
        return run(args, "mixed-" + label, cli, *command, "--checkout", checkout, *target, **options)

    sentinel = "UNADMITTED-GRANT-KEY"
    for label, claims, member, expected in [
            ("context", {sentinel: {}}, "applicationOperations[1]", "registered Operations context"),
            ("deployment", {"platform": {sentinel: {}}}, "applicationOperations.platform[1]", "registered deployment"),
            ("stage", {"platform": {"orders": {sentinel: grant}}}, "applicationOperations.platform.orders[1]", "configured repository stage")]:
        write_yaml(policy_path, dict(policy, applicationOperations=claims))
        invoke("unknown-" + label, "resolve", expected=3, contains=(member, expected))
        assert sentinel not in (args.output / f"mixed-unknown-{label}.stderr").read_text()
        assert not (checkout / ".schelm").exists()
    write_yaml(policy_path, policy)

    invoke("new-addition", "resolve")
    report = yaml.safe_load(invoke("new-addition-validate", "ops", "validate"))
    assert "orders-dedicated" in report["factKeys"]

    replacement = f"{grant_root}/faster-archive.database.yaml"
    assignments = f"{grant_root}/assignments.yaml"
    write_yaml(checkout / replacement, dict(keys=["orders.audit"], host="archive.fast.dev.internal", port=5432))
    write_yaml(checkout / assignments, {"roles": {"primaryRecords.audit": "orders-dedicated"}})
    changes["fragments"].append(dict(path=replacement, key="pg-archive", replaces=["pg-archive"]))
    changes["assignments"] = assignments
    write_yaml(deployment_path, deployment)
    selected = inspect_deployment(args, "mixed-inspect", cli, checkout, "--deployment", "orders", "-s", "dev")
    rows = bindings_by_role(selected)
    assert rows["records.audit"]["resolution"]["publicationOrigin"] == replacement + "#/"
    assert rows["primaryRecords.audit"]["assignment"] == dict(
        handle="orders-dedicated", origin=assignments, member="/roles/primaryRecords.audit")
    assert rows["primaryRecords.audit"]["resolution"]["handle"] == "orders-dedicated"
    archive = next(row for row in selected["inventory"]["originals"] if row["handle"] == "pg-archive")
    assert archive["replacementDeclaration"] == "workloads/orders/deployment.yaml#/operationsChanges/dev/fragments/1/replaces/0"
    invoke("render", "render")
    rendered = yaml.safe_load((checkout / "published/orders/dev/application.yaml").read_text())
    assert rendered["data"] == dict(archiveHost="archive.fast.dev.internal", primaryHost="dedicated.dev.internal")
    run(args, "mixed-standalone-resolve", cli, "resolve", "--checkout", checkout, "--operations", "platform")
    standalone = yaml.safe_load(invoke("standalone-validate", "ops", "validate", "-s", "dev",
                                      target=("--operations", "platform")))
    assert "orders-dedicated" not in standalone["factKeys"] and "pg-archive" in standalone["factKeys"]
    invoke("schemas", "ops", "schemas")
    output = checkout / "ops-schemas/dev/deployments/orders"
    files = yaml.safe_load((output / "associations.yaml").read_text())["files"]
    assert files[file] == files[replacement] == "io.schelm.ops.ReferencePostgres.schema.json"
    assert files[assignments] == "io.schelm.api.FactAssignments.builder-body.schema.json"
    payload = checkout / file
    authored = payload.read_bytes()
    payload.unlink()
    try:
        before = read_tree(checkout)
        invoke("template", "ops", "template", "--file", file)
        after = read_tree(checkout)
        relative = Path(file)
        assert after.keys() == before.keys() | {relative}
        assert {path: content for path, content in after.items() if path != relative} == before
        assert files[file] in payload.read_text()

        editor = invoke("ide", "ops", "ide", "--editor", "vscode").decode().splitlines()
        modeline = editor[editor.index(f"File: {file}") + 1]
        prefix = "# yaml-language-server: $schema="
        assert modeline.startswith(prefix)
        schema = (payload.parent / modeline.removeprefix(prefix)).resolve()
        assert schema == (output / files[file]).resolve()
        assert schema.is_file()
        assert read_tree(checkout) == after
    finally:
        payload.write_bytes(authored)

    validator = Draft202012Validator(json.loads((output / files["schelm-repo.yaml"]).read_text()))
    validator.validate(policy)
    assert not validator.is_valid(policy | {
        "applicationOperations": {"platform": {"orders": {"dev": dict(grant, additions="yes")}}},
    })
    Draft202012Validator(json.loads((output / files["workloads/orders/deployment.yaml"]).read_text())).validate(deployment)

    def denied(label, changed, *tokens):
        write_yaml(policy_path, changed)
        before = read_tree(checkout)
        invoke(label, "resolve", expected=3, contains=tokens)
        assert read_tree(checkout) == before
        inspect_deployment(args, "mixed-inspect-" + label, cli, checkout, "--deployment", "orders",
                           expected=3, contains=tokens)

    restricted = copy.deepcopy(policy)
    restricted_grant = restricted["applicationOperations"]["platform"]["orders"]["dev"]
    del restricted_grant["replaceHandles"]
    restricted_grant["replacements"] = False
    denied("replacement-denied", restricted, "replacement of pg-archive denied", "/operationsChanges/dev/fragments/1/replaces")
    restricted_grant["replacements"] = True
    restricted_grant["assignments"] = False
    denied("assignment-denied", restricted, "assignment denied", "/operationsChanges/dev/assignments")
    moved = copy.deepcopy(policy)
    moved["operationsProjects"]["alternate"] = dict(moved["operationsProjects"]["platform"])
    moved["deployments"]["orders"]["operationsContext"] = "alternate"
    denied("context-denied", moved, "addition of orders-dedicated denied", "applicationOperations.alternate.orders.dev")
    write_yaml(policy_path, policy)
    invalid = copy.deepcopy(deployment)
    invalid["operationsChanges"]["dev"]["fragments"][0]["path"] = "../invalid.database.yaml"
    write_yaml(deployment_path, invalid)
    invoke("standalone-schema-publication", "ops", "schemas", target=("--operations", "platform"))
    standalone_output = checkout / "ops-schemas/dev/operations/platform/associations.yaml"
    standalone_files = yaml.safe_load(standalone_output.read_text())["files"]
    assert "ops/shared/archive.database.yaml" in standalone_files
    assert not {file, replacement, assignments}.intersection(standalone_files)
    invoke("standalone-pin-write", "resolve", "--write-lock", target=("--operations", "platform"))
    write_yaml(deployment_path, deployment)

    metadata_package = project(args, "tenant-metadata", "1.0", """package records.apps
import com.blackbuild.klum.ast.DSL
import io.schelm.api.Application
@DSL class Tenant extends Application { String name }
""", product=dict(definition("application", "tenant-metadata", "1.0", "records.apps.Tenant"), script=HEADER + """
import io.schelm.manifests.kubernetes.configuration.ConfigMap
String tenant = model.name
render(ConfigMap) { metadata { name tenant } }
"""), contract_version=None, joint=False)
    policy["deployments"]["tenant"] = dict(descriptor="workloads/tenant/deployment.yaml", operationsContext="platform")
    write_yaml(policy_path, policy)
    write_yaml(checkout / "workloads/tenant/deployment.yaml", dict(
        deploymentId="tenant", applicationPackage=dict(id="tenant-metadata", version="1.0", location=metadata_package.as_uri()),
        models=dict(application="workloads/tenant/application.yaml"), render=dict(defaultNamespace="orders", output="published/tenant")))
    write_yaml(checkout / "workloads/tenant/application.yaml", dict(name="orders", version="1.0"))
    prior = read_tree(checkout / "published/orders")
    invoke("tenant-resolve", "resolve", target=("--deployment", "tenant"))
    invoke("tenant-render", "render", target=("--deployment", "tenant"))
    tenant = inspect_deployment(args, "mixed-inspect-tenant", cli, checkout, "--deployment", "tenant")
    assert tenant["scope"]["deploymentId"] == "tenant"
    assert tenant["bindings"] == tenant["occurrences"] == tenant["sources"] == []
    assert "orders-dedicated" not in {row["handle"] for row in tenant["inventory"]["originals"]}
    assert "orders-dedicated" in {row["handle"] for row in selected["inventory"]["originals"]}
    manifest = yaml.safe_load((checkout / "published/tenant/dev/application.yaml").read_text())
    assert manifest["kind"] == "ConfigMap" and manifest["metadata"]["name"] == "orders"
    assert read_tree(checkout / "published/orders") == prior


def exercise(args, cli, apps, operators, frozen):
    equivalent = {}
    for name in ("a1", "b1", "a2"):
        checkout = checkout_for(args, name, apps["orders"], operators[name], apps["billing"] if name != "a1" else None)
        selection = [] if name == "a1" else ["--deployment", "orders"]
        for stage in ("test", "prod"):
            write_pins(args, name + "-pin-" + stage, cli, checkout, stage, "platform", *selection)
        run(args, name + "-schemas", cli, "schemas", "-s", "test", "--checkout", checkout, *selection)
        for phase, stage in [("test", "test"), ("prod", "prod"), ("replay-test", "test")]:
            run(args, name + "-render-" + phase, cli, "render", "--checkout", checkout, *selection, "-s", stage)
            rendered = (checkout / f"published/orders/{stage}/application.yaml").read_bytes()
            (args.output / f"{name}-{phase}.yaml").write_bytes(rendered)
            if stage in equivalent:
                assert equivalent[stage] == rendered
            equivalent[stage] = rendered

        if name == "a1":
            with without_producer_sources(args):
                exercise_inspected_inventory(args, cli, checkout, operators[name][0])

        if selection:
            billing = ["--deployment", "billing"]
            run(args, name + "-billing-resolve", cli, "resolve", "-s", "test", "--checkout", checkout, *billing, "--write-lock")
            if name == "a2":
                # docs/adopter-journey/independent-delivery.md#4-upgrade-a-shared-operations-package
                for deployment, expected in [("orders", 0), ("billing", 14)]:
                    selected = inspect_deployment(args, f"upgrade-inspect-{deployment}", cli, checkout,
                                                  "--deployment", deployment, "-s", "test",
                                                  expected=expected, text=True)
                    assert selected["scope"]["deploymentId"] == deployment
                    verify_inspected_package(selected, "application", apps[deployment],
                                             f"locks/test/deployments/{deployment}.lock")
                    verify_inspected_package(selected, "operations", operators[name][0], "locks/test/operations/platform.lock")
                    if deployment == "billing":
                        assert [row["role"] for row in selected["unverifiedAssignments"]] == ["database"]
            run(args, name + "-billing-render", cli, "render", "--checkout", checkout, *billing, "-s", "test")
            orders_lock = (checkout / "locks/test/deployments/orders.lock").read_text()
            billing_lock = (checkout / "locks/test/deployments/billing.lock").read_text()
            assert f"application.sha256={digest(frozen)}" in orders_lock
            assert f"application.sha256={digest(apps['billing'].read_bytes())}" in billing_lock
            assert "operations.sha256" not in orders_lock + billing_lock
            shared_pin = checkout / "locks/test/operations/platform.lock"
            shared_bytes = shared_pin.read_bytes()
            assert f"operations.sha256={digest(operators[name][0].read_bytes())}" in shared_pin.read_text()
        if name == "b1":
            exercise_imperative_assignment(args, cli, checkout, *selection)
            neighbor = checkout / "published/billing/test"
            orders = checkout / "published/orders/test"
            for output in (orders, neighbor):
                (output / "marker").write_text("retain previous output\n")
            alias = checkout / "publication-alias"
            alias.symlink_to(neighbor.parent, target_is_directory=True)
            before = read_tree(checkout)
            exercise_selected_failures(args, cli, checkout, *selection)
            assert read_tree(checkout) == before
            for i, destination in enumerate([alias / "test", checkout / "deployments/billing",
                                             checkout / "stages", checkout / "published/orders/../billing"]):
                run(args, f"neighbor-protection-{i}", cli, "render", "--checkout", checkout, *selection, "-s", "test", "-o",
                    destination, expected=3, contains=("OUTPUT_PROTECTION",))
                assert read_tree(checkout) == before
            run(args, "neighborhood-orders-update", cli, "render", "--checkout", checkout, *selection, "-s", "prod")
            assert read_tree(neighbor) == {key.relative_to("published/billing/test"): value for key, value in before.items()
                                          if key.is_relative_to("published/billing/test")}
            assert (checkout / "locks/test/deployments/billing.lock").read_bytes() == before[Path("locks/test/deployments/billing.lock")]
            undeclared = args.output / "unowned-output"
            run(args, "billing-undeclared-output", cli, "render", "--checkout", checkout, *billing, "-s", "test", "-o",
                undeclared, expected=3, contains=("OUTPUT_PROTECTION",))
            assert not undeclared.exists()
            shared = checkout / "ops.schelm.yaml"
            deployment = checkout / "deployments/orders/schelm.yaml"
            original = yaml.safe_load(deployment.read_text())
            app_pin = checkout / "locks/test/deployments/orders.lock"
            original_lock = app_pin.read_bytes()
            package, info, member = operators["a2"]
            project = yaml.safe_load(shared.read_text())
            project["profiles"]["same-release"] = {
                "package": dict(project["profiles"]["default"]["package"])}
            write_yaml(shared, project)
            policy_path = checkout / "schelm-repo.yaml"
            policy = yaml.safe_load(policy_path.read_text())
            policy["operationsProjects"]["platform"]["profile"] = "same-release"
            write_yaml(policy_path, policy)
            run(args, "orders-same-release-profile-mismatch", cli, "render", "--checkout", checkout, *selection, "-s", "test",
                expected=6, contains=("LOCK",))
            assert app_pin.read_bytes() == original_lock and shared_pin.read_bytes() == shared_bytes
            policy["operationsProjects"]["platform"].pop("profile")
            policy["stages"]["test"]["lock"] = "required"
            project["profiles"]["candidate"] = {"package": {
                "id": info["id"], "version": info["version"], "location": install_file(checkout, package)}}
            for stage in ("test", "prod"):
                project["stages"][stage]["environment"] = f"candidate/{stage}.yaml"
                write_yaml(checkout / "candidate" / f"{stage}.yaml", stage_document(stage, member, True))
            write_yaml(checkout / "candidate.schelm.yaml", project)
            policy["operationsProjects"]["candidate"] = dict(project="candidate.schelm.yaml", profile="candidate")
            policy["deployments"]["orders"]["operationsContext"] = "candidate"
            write_yaml(policy_path, policy)
            run(args, "orders-changed-profile-lock", cli, "render", "--checkout", checkout, *selection, "-s", "test",
                expected=6, contains=("LOCK",))
            run(args, "orders-changed-profile-resolve", cli, "resolve", "-s", "test", "--checkout", checkout, *selection,
                expected=6, contains=("RESOLUTION",))
            assert app_pin.read_bytes() == original_lock and shared_pin.read_bytes() == shared_bytes
            policy["operationsProjects"]["candidate"]["project"] = "../outside.schelm.yaml"
            write_yaml(policy_path, policy)
            run(args, "project-reference-escape", cli, "resolve", "-s", "test", "--checkout", checkout, *selection,
                expected=3, contains=("DESCRIPTOR",))
            policy["operationsProjects"]["candidate"] = dict(project="candidate.schelm.yaml", profile="candidate")
            policy["deployments"]["orders"]["operationsContext"] = "candidate"
            write_yaml(policy_path, policy)
            run(args, "orders-candidate-operator-pin", cli, "resolve", "-s", "test", "--checkout", checkout,
                "--operations", "candidate", "--write-lock")
            run(args, "orders-upgrade-resolve", cli, "resolve", "-s", "test", "--checkout", checkout, *selection)
            run(args, "orders-upgrade-render", cli, "render", "--checkout", checkout, *selection, "-s", "test")
            assert (orders / "application.yaml").read_bytes() == equivalent["test"]
            assert app_pin.read_bytes() == original_lock and shared_pin.read_bytes() == shared_bytes
            selected = yaml.safe_load(deployment.read_text())
            write_yaml(deployment, dict(selected, render=dict(defaultNamespace="orders", output="stages")))
            preserved = read_tree(checkout)
            run(args, "orders-candidate-protects-billing-stage", cli, "render", "--checkout", checkout, *selection, "-s", "test",
                expected=3, contains=("OUTPUT_PROTECTION",))
            assert read_tree(checkout) == preserved
            write_yaml(deployment, selected)
            replay = checkout / "deployments/billing/replay"
            run(args, "billing-original-lock-replay", cli, "render", "--checkout", checkout, *billing, "-s", "test",
                "-o", replay)
            assert (checkout / "locks/test/deployments/billing.lock").read_bytes() == before[Path("locks/test/deployments/billing.lock")]
            assert (replay / "application.yaml").read_bytes() == before[Path("published/billing/test/application.yaml")]

        if name == "a1":
            published = checkout / "published/orders/test"
            (published / "marker").write_text("keep\n")
            before = read_tree(published)
            assignment = checkout / "assignments/orders-test.yaml"
            source = checkout / "stages/test.yaml"
            model_path = checkout / "models/orders.yaml"
            original = yaml.safe_load(source.read_text())
            valid_application = model_path.read_bytes()
            for label, roles, document, advice in [
                    ("missing", {"database": "primary"}, original, "records.audit"),
                    ("wrong", {"database": "primary", "records.audit": "unrelated"}, original, "WRONG_TYPE"),
                    ("pair-rule", {"database": "primary", "records.audit": "primary"}, original, "JOINT_PREPARATION"),
                    ("duplicates", {"database": "primary", "records.audit": "audit"},
                     dict(original, local={"databases": {"primary": {"host": "other.test", "keys": ["other"]}}}), "Duplicate Fact key")]:
                write_yaml(assignment, {"roles": roles})
                write_yaml(source, document)
                if label == "missing":
                    invalid_model = yaml.safe_load(valid_application)
                    invalid_model["records"]["publicationKey"] = "missing.audit"
                    write_yaml(model_path, invalid_model)
                origins = ("#/inventory/databases/primary", "#/local/databases/primary") if label == "duplicates" else ()
                run(args, f"rejected-{label}", cli, "render", "--checkout", checkout, "-s", "test", expected=5,
                    contains=(advice, *origins))
                assert read_tree(published) == before
                model_path.write_bytes(valid_application)
            write_yaml(source, original)
            write_yaml(assignment, {"roles": {"database": "primary", "records.audit": "audit"}})
            invalid_environment = copy.deepcopy(original)
            invalid_environment["inventory"]["databases"]["primary"]["host"] = ""
            write_yaml(source, invalid_environment)
            run(args, "a1-invalid-intrinsic-environment", cli, "render", "--checkout", checkout, "-s", "test",
                expected=5, contains=("ENVIRONMENT_MODEL",))
            assert read_tree(published) == before
            write_yaml(source, original)
            write_yaml(model_path, {"version": ORDERS_VERSION, "name": ""})
            run(args, "a1-invalid-intrinsic-application", cli, "render", "--checkout", checkout, "-s", "test",
                expected=5, contains=("APPLICATION_MODEL",))
            assert read_tree(published) == before
            model_path.write_bytes(valid_application)
            for file in (checkout / "packages").iterdir():
                file.unlink()
            run(args, "a1-exact-cache-replay", cli, "render", "--checkout", checkout, "-s", "test")
            assert (published / "application.yaml").read_bytes() == equivalent["test"]
            archive = checkout / ".schelm/packages" / digest(frozen) / "product.zip"
            archive.unlink()
            (published / "marker").write_text("retain previous output\n")
            before = read_tree(published)
            run(args, "a1-missing-pinned-cache", cli, "render", "--checkout", checkout, "-s", "test",
                expected=6, contains=("LOCK",))
            assert read_tree(published) == before
            archive.write_bytes(frozen + b"changed")
            run(args, "a1-changed-pinned-cache", cli, "render", "--checkout", checkout, "-s", "test",
                expected=6, contains=("Checksum mismatch",))
            assert read_tree(published) == before
            archive.write_bytes(frozen)

    rejected = checkout_for(args, "contract-2", apps["orders"], operators["c2"])
    run(args, "contract-2-no-lock", cli, "resolve", "-s", "test", "--checkout", rejected, "--deployment", "orders", expected=6, contains=("RESOLUTION",))
    assert not (rejected / "locks/test/deployments/orders.lock").exists()
    assert not (rejected / ".schelm/resolutions.properties").exists()
    old = checkout_for(args, "billing-a1", apps["orders"], operators["a1"], apps["billing"])
    run(args, "a1-billing-resolve", cli, "resolve", "-s", "test", "--checkout", old, "--deployment", "billing")
    run(args, "a1-billing-render", cli, "render", "--checkout", old, "--deployment", "billing", "-s", "test")
    assert (old / "published/billing/test/application.yaml").read_bytes() == (
        args.output / "a2/published/billing/test/application.yaml").read_bytes()
    assert apps["orders"].read_bytes() == frozen
    verify_selected_admission(args, cli, apps, operators["a1"])
    unadmitted = checkout_for(args, "unadmitted-contract", apps["unadmitted"], operators["b1"])
    run(args, "unadmitted-contract-resolve", cli, "resolve", "-s", "test", "--checkout", unadmitted, "--deployment", "orders")
    run(args, "unadmitted-contract-render", cli, "render", "--checkout", unadmitted, "--deployment", "orders", "-s", "test",
        expected=5, contains=("JOINT_PREPARATION", "UNADMITTED_CONTRACT", API))
    assert not list((unadmitted / "published").rglob("*.yaml"))
    zero = checkout_for(args, "zero-consumers", apps["inventory-only"], operators["b1"])
    policy_path = zero / "schelm-repo.yaml"
    config = yaml.safe_load(policy_path.read_text())
    config["deployments"]["orders"].pop("assignments")
    write_yaml(policy_path, config)
    run(args, "zero-consumers-resolve", cli, "resolve", "-s", "test", "--checkout", zero, "--deployment", "orders")
    run(args, "zero-consumers-valid", cli, "render", "--checkout", zero, "--deployment", "orders", "-s", "test")
    target = ("--deployment", "orders", "-s", "test")
    complete = inspect_deployment(args, "zero-consumers-inspect", cli, zero, *target)
    verify_inspected_package(complete, "application", apps["inventory-only"])
    verify_inspected_package(complete, "operations", operators["b1"][0])
    assert complete["occurrences"] == complete["sources"] == complete["bindings"] == []
    assert complete["intrinsicOperations"]["inventory"] == "complete"
    prior = read_tree(zero / "published/orders")
    config["deployments"]["orders"]["assignments"] = {"test": "assignments/orders-test.yaml"}
    write_yaml(policy_path, config)
    blocked = inspect_deployment(args, "zero-consumers-inspect-assignment", cli, zero, *target, expected=13)
    assert [row["code"] for row in blocked["problems"]] == ["trivial-assignments"]
    authored = yaml.safe_load((zero / "assignments/orders-test.yaml").read_text())["roles"]
    assert {row["role"]: row["assignment"]["handle"] for row in blocked["unverifiedAssignments"]} == authored
    run(args, "zero-consumers-reject-assignment", cli, "render", "--checkout", zero, "--deployment", "orders", "-s", "test",
        "--stacktrace", expected=5, contains=("JOINT_PREPARATION", "cannot consume Fact assignments"))
    assert read_tree(zero / "published/orders") == prior
    config["deployments"]["orders"].pop("assignments")
    write_yaml(policy_path, config)
    write_yaml(zero / "stages/test.yaml", dict(stage_document("test", "services"),
        local={"services": {"primary": {"host": "other.test"}}}))
    run(args, "zero-consumers-eager-duplicates", cli, "render", "--checkout", zero, "--deployment", "orders", "-s", "test",
        expected=5, contains=("FACT_INVENTORY", "Duplicate Fact key", "#/inventory/services/primary", "#/local/services/primary"))
    assert read_tree(zero / "published/orders") == prior
    verify_config_map(equivalent)
    verify_promotion(args, cli, apps["orders"], operators["a2"], equivalent["test"])


def exercise_selected_failures(args, cli, checkout, *selection):
    model = checkout / "models/orders.yaml"
    assignment = checkout / "assignments/orders-test.yaml"
    originals = {path: path.read_bytes() for path in (model, assignment)}
    options = os.environ.get("SCHELM_OPTS", "")
    forbidden = dict(os.environ, SCHELM_OPTS=options + " -Dschelm.qualify.noSelectedConstruction=true")

    def rejected(label, tokens, environment=None, extra=()):
        before = read_tree(checkout)
        run(args, label, cli, "render", "--checkout", checkout, *selection, "-s", "test", *extra, expected=5,
            contains=("JOINT_PREPARATION", *tokens), environment=environment)
        assert read_tree(checkout) == before

    try:
        absent = yaml.safe_load(originals[model])
        del absent["records"]
        write_yaml(model, absent)
        rejected("selected-source-missing", ("Preparation source", "records", "completed Model is missing"), forbidden)
        model.write_bytes(originals[model])

        write_yaml(assignment, {"roles": {"database": "primary", "records.audit": "unrelated"}})
        rejected("selected-contract-mismatch", ("records.audit", "WRONG_TYPE"), forbidden)
        write_yaml(assignment, {"roles": {"database": "primary", "records.audit": "primary"}})
        rejected("selected-joint-check", ("Archive endpoint policy",), extra=("--stacktrace",))
    finally:
        for path, content in originals.items():
            path.write_bytes(content)


def exercise_imperative_assignment(args, cli, checkout, *selection):
    model = checkout / "models/orders.yaml"
    assignment = checkout / "assignments/orders-test.yaml"
    authored_model = model.read_bytes()
    authored_assignment = assignment.read_bytes()
    roles = dict(yaml.safe_load(authored_assignment)["roles"], dedicatedArchive="audit")
    try:
        write_yaml(model, dict(yaml.safe_load(authored_model), checkDedicatedArchive=True))
        write_yaml(assignment, {"roles": roles})
        report = inspect_deployment(args, "selected-inspect-imperative-assignment", cli, checkout,
                                    *selection, "-s", "test", expected=14)
        assert all(row["status"] == "satisfied" for row in report["bindings"])
        unverified, = report["unverifiedAssignments"]
        assert unverified["role"] == "dedicatedArchive"
        assert unverified["assignment"] == dict(handle="audit", origin="assignments/orders-test.yaml",
                                                member="/roles/dedicatedArchive")
        published = read_tree(checkout / "published")
        run(args, "selected-imperative-assignment", cli, "render", "--checkout", checkout, *selection, "-s", "test")
        assert read_tree(checkout / "published") == published

        roles["recrods.audit"] = "audit"
        write_yaml(assignment, {"roles": roles})
        unknown = inspect_deployment(args, "selected-inspect-unclaimed-assignment", cli, checkout,
                                     *selection, "-s", "test", expected=14)
        assert {row["role"] for row in unknown["unverifiedAssignments"]} == {"dedicatedArchive", "recrods.audit"}
        before = read_tree(checkout)
        run(args, "selected-unclaimed-assignment", cli, "render", "--checkout", checkout, *selection, "-s", "test", expected=5,
            contains=("JOINT_PREPARATION", "UNKNOWN_ROLE", "recrods.audit", "/roles/recrods.audit"))
        assert read_tree(checkout) == before
    finally:
        model.write_bytes(authored_model)
        assignment.write_bytes(authored_assignment)


def verify_selected_admission(args, cli, apps, operator):
    checkout = checkout_for(args, "selected-no-names", apps["no-retained-names"], operator)
    selection = ("--deployment", "orders")
    run(args, "selected-no-names-resolve", cli, "resolve", "-s", "test", "--checkout", checkout, *selection)
    run(args, "selected-no-names-render", cli, "render", "--checkout", checkout, *selection, "-s", "test", expected=6,
        contains=("PACKAGE_LOADING", "requires retained input names"))
    wrong = checkout_for(args, "selected-wrong-owner", apps["orders"], operator)
    package = wrong / "packages" / apps["orders"].name
    with ZipFile(io.BytesIO(package.read_bytes())) as original, ZipFile(package, "w") as archive:
        descriptor = yaml.safe_load(original.read("package.yaml"))
        descriptor["preparation"]["views"][1]["jar"] = descriptor["preparation"]["jar"]
        for entry in original.infolist():
            content = yaml.safe_dump(descriptor).encode() if entry.filename == "package.yaml" else original.read(entry)
            archive.writestr(entry, content)
    run(args, "selected-wrong-owner-resolve", cli, "resolve", "-s", "test", "--checkout", wrong, *selection, "--stacktrace", expected=6,
        contains=("Missing preparation view in its declared defining JAR",))


def verify_config_map(equivalent):
    definitions = Path(os.environ["SCHELM_MANIFESTS_DIR"]) / "libraries/kubernetes/definitions"
    pin, = json.loads((definitions / "sources.json").read_text())
    original = (definitions / pin["file"]).read_bytes()
    assert digest(original) == pin["sha256"]
    validator = Draft4Validator({"$ref": "#/definitions/io.k8s.api.core.v1.ConfigMap",
                                 "definitions": json.loads(original)["definitions"]})
    documents = {stage: yaml.safe_load(output) for stage, output in equivalent.items()}
    for stage, document in documents.items():
        validator.validate(document)
        assert document["apiVersion"] == "v1" and document["kind"] == "ConfigMap"
        assert document["data"]["host"] == f"primary.{stage}.internal"
        assert document["metadata"]["annotations"]["schelm.io/environment"] == stage
    test, prod = documents["test"], documents["prod"]
    test["data"]["host"] = "primary.prod.internal"
    test["metadata"]["annotations"]["schelm.io/environment"] = "prod"
    assert test == prod


def verify_promotion(args, cli, application, operator, expected):
    final = "2.0.0"
    promoted = []
    for role, source in [("application", application), ("operations", operator[0])]:
        target = args.output / f"promoted-{role}.zip"
        original_digest = digest(source.read_bytes())
        run(args, f"promote-exact-{role}", cli, "promote", source, "--to-version", final, "-o", target)
        assert digest(source.read_bytes()) == original_digest
        with ZipFile(source) as before, ZipFile(target) as after:
            files = {entry.filename for entry in before.infolist() if not entry.is_dir()}
            assert files == {entry.filename for entry in after.infolist() if not entry.is_dir()}
            for name in files - {"package.yaml", "metadata/sbom.cdx.json"}:
                assert before.read(name) == after.read(name)
            original = yaml.safe_load(before.read("package.yaml"))
            candidate = yaml.safe_load(after.read("package.yaml"))
            assert candidate == dict(original, version=final)
            old_bom = json.loads(before.read("metadata/sbom.cdx.json"))
            new_bom = json.loads(after.read("metadata/sbom.cdx.json"))
            old_subject = old_bom["metadata"]["component"]
            new_subject = new_bom["metadata"]["component"]
            assert new_subject["version"] == final
            assert new_subject["purl"] == old_subject["purl"].replace("@" + original["version"], "@" + final)
            new_subject.update(version=old_subject["version"], purl=old_subject["purl"])
            assert new_bom == old_bom
        promoted.append(target)
    checkout = checkout_for(args, "promoted-pair", promoted[0],
                            (promoted[1], dict(operator[1], version=final), operator[2]))
    descriptor = checkout / "deployments/orders/schelm.yaml"
    config = yaml.safe_load(descriptor.read_text())
    config["applicationPackage"]["version"] = final
    write_yaml(descriptor, config)
    run(args, "resolve-promoted-contract-pair", cli, "resolve", "-s", "test", "--checkout", checkout, "--deployment", "orders")
    run(args, "render-promoted-contract-pair", cli, "render", "--checkout", checkout, "--deployment", "orders", "-s", "test")
    output = (checkout / "published/orders/test/application.yaml").read_bytes()
    assert output == expected.replace(
        f'schelm.io/package-version: "{ORDERS_VERSION}"'.encode(),
        f'schelm.io/package-version: "{final}"'.encode())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("repository", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("engine")
    parser.add_argument("manifests")
    parser.add_argument("--thin-cli", type=Path, help="Also test Operations admission with the separate-JAR CLI")
    parser.add_argument("--offline", action="store_true", help="Reuse a cached Java documentation processor")
    parser.add_argument("--typed-files-from", type=Path,
                        help="Replay only the typed-files layer against a retained parent control checkout")
    args = parser.parse_args()
    args.archive = args.archive.resolve()
    args.repository = args.repository.resolve()
    args.output = args.output.resolve()
    args.output.mkdir()
    # The companion archive qualification checks extraction membership and exact launcher bytes.
    subprocess.run(["tar", "-xzf", args.archive, "-C", args.output], check=True)
    launcher = args.output / args.archive.name.removesuffix(".tar.gz") / "bin/schelm"
    c1 = args.repository.joinpath(*GROUP.split("."), "records-contract/1.0/records-contract-1.0.jar")
    if args.typed_files_from is None:
        apps, operators, frozen = prepare_products(args)
        if args.thin_cli is not None:
            exercise_contract_admission(args, launcher, args.thin_cli.resolve())
        exercise(args, launcher, apps, operators, frozen)
        stock_checkout = exercise_stock_records(args, launcher)
        with without_producer_sources(args):
            inspect_preparation(args, args.output / "a1", stock_checkout)
        equivalent = {stage: (args.output / f"a1-{stage}.yaml").read_bytes() for stage in ("test", "prod")}
    else:
        control = args.typed_files_from.resolve()
        apps = {"orders": control / f"a2/packages/orders-package-{ORDERS_VERSION}.zip",
                "billing": control / "a2/packages/billing-package-1.0.zip"}
        equivalent = {stage: (control / f"a1-{stage}.yaml").read_bytes() for stage in ("test", "prod")}
        with ZipFile(apps["orders"]) as archive:
            descriptor = yaml.safe_load(archive.read("package.yaml"))
            assert descriptor["requiresContracts"][CONTRACT]["sha256"] == digest(c1.read_bytes())
    operator = build_typed_operator(args, c1)
    exercise_typed_files(args, launcher, apps, operator, equivalent)
    print("Independent Operations qualification passed for archived CLI and unchanged Orders package")


if __name__ == "__main__":
    main()
