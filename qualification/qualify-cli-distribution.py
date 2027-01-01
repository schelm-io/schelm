#!/usr/bin/env python3
"""Exercise the finished Shadow archive against the independent Order/Operator Packages."""

import argparse
import base64
from contextlib import contextmanager
import hashlib
import http.server
from io import BytesIO
import json
import os
from pathlib import Path
import platform
import shutil
import signal
import ssl
import subprocess
import tarfile
from threading import Thread
import time
import zipfile

import yaml
from jsonschema import Draft202012Validator


ROOT = Path(__file__).resolve().parents[1]
JAR = "lib/schelm-cli.jar"


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def extract(archive, jar, output):
    stem = archive.name.removesuffix(".tar.gz")
    assert archive.name == stem + ".tar.gz" and stem.startswith("schelm-"), archive
    files = {"LICENSE", "bin/schelm", "bin/schelm.bat", JAR}
    with tarfile.open(archive, "r:gz") as tar:
        members = tar.getmembers()
        assert len({entry.name for entry in members}) == len(members), "duplicate archive entry"
        assert {entry.name for entry in members if entry.isfile()} == {f"{stem}/{name}" for name in files}
        assert all(entry.isfile() or entry.isdir() and entry.name in {
            stem, f"{stem}/bin", f"{stem}/lib"
        } for entry in members), "unexpected archive entry"
        assert tar.getmember(f"{stem}/bin/schelm").mode & 0o111 == 0o111
        assert tar.extractfile(f"{stem}/LICENSE").read() == (ROOT / "LICENSE").read_bytes()
    subprocess.run(["tar", "-xzf", archive, "-C", output], check=True)
    packaged_jar = output / stem / JAR
    assert sha256(packaged_jar.read_bytes()) == sha256(jar.read_bytes())
    with zipfile.ZipFile(packaged_jar) as shaded:
        assert shaded.read("META-INF/LICENSE") == (ROOT / "LICENSE").read_bytes()
        assert any(name.startswith("META-INF/third-party/") and not name.endswith("/")
                   for name in shaded.namelist())
    return output / stem, stem.removeprefix("schelm-")


def prepare_checkout(checkout, repository):
    shutil.copytree(ROOT / "modules/cli/fixtures/order", checkout)
    for project in ("environment-model", "order-model"):
        for model in (ROOT / f"examples/gitops/{project}/models").iterdir():
            destination = checkout / "models" / model.name
            destination.parent.mkdir(exist_ok=True)
            shutil.copyfile(model, destination)
    descriptor = yaml.safe_load((checkout / "schelm.yaml").read_text())
    project = yaml.safe_load((checkout / "ops.schelm.yaml").read_text())
    products = {}
    selections = {
        "applicationPackage": (descriptor["applicationPackage"], "order-package"),
        "operatorPackage": (project["operatorProfiles"]["default"]["package"], "ops-package"),
    }
    for role, (selected, module) in selections.items():
        package = repository / "io/schelm" / module / selected["version"] / Path(selected["location"]).name
        destination = checkout / selected["location"]
        destination.parent.mkdir(exist_ok=True)
        shutil.copyfile(package, destination)
        products[role] = destination
    with zipfile.ZipFile(products["operatorPackage"]) as operator:
        descriptor = yaml.safe_load(operator.read("package.yaml"))
        root = descriptor["roots"]["environment"]
        defining_jar = root["jar"]
        expected = sha256(operator.read(defining_jar))
    with zipfile.ZipFile(products["applicationPackage"]) as application:
        application_descriptor = yaml.safe_load(application.read("package.yaml"))
        application_root = application_descriptor["roots"]["application"]
        application_jar = application_root["jar"]
        application_sha = sha256(application.read(application_jar))
        bundled_sources = {
            "10-order.render.groovy": ROOT / "examples/order/order-package/src/main/render/10-order.render.groovy",
            "OrderViews.groovy": ROOT / "examples/order/order-package/src/main/render/OrderViews.groovy",
            "SupplierRender.groovy": ROOT / "libraries/reference-supplier/src/main/render/SupplierRender.groovy",
        }
        supplier_render = ROOT / "libraries/reference-supplier/src/main/render"
        for name in application_descriptor["scripts"]["entries"]:
            if name not in bundled_sources:
                bundled_sources[name] = supplier_render / name
        for name, source in bundled_sources.items():
            assert application.read(f"render/{name}") == source.read_bytes(), name
        schema_name, = application_root["schemas"]
        with zipfile.ZipFile(BytesIO(application.read(application_jar))) as schema_jar:
            schema = schema_jar.read(f"META-INF/schelm/json-schema/{schema_name}")
    model = checkout / "models/test.environment.groovy"
    original = model.read_text()
    tracer = f"""
def loader = Thread.currentThread().contextClassLoader
def operatorType = Class.forName('{root["type"]}', false, loader)
assert operatorType.name == '{root["type"]}'
def definingJar = new File(operatorType.protectionDomain.codeSource.location.toURI())
assert definingJar.name == '{Path(defining_jar).name}'
assert java.security.MessageDigest.getInstance('SHA-256').digest(definingJar.bytes).encodeHex().toString() == '{expected}'
def applicationType = Class.forName('{application_root["type"]}', false, loader)
def applicationJar = new File(applicationType.protectionDomain.codeSource.location.toURI())
assert applicationJar.name == '{Path(application_jar).name}'
assert java.security.MessageDigest.getInstance('SHA-256').digest(applicationJar.bytes).encodeHex().toString() == '{application_sha}'
println 'archive Groovy Model: ' + System.getProperty('schelm.distribution.first', 'unset') +
        ', ' + System.getProperty('schelm.distribution.second', 'unset')
if (System.getenv('SCHELM_TEST_CANCEL') == 'true') throw new java.util.concurrent.CancellationException()
if (System.getenv('SCHELM_TEST_SIGNAL') == 'true') Thread.sleep(60_000)
"""
    model.write_text(original + tracer)
    return {path.name: sha256(path.read_bytes()) for path in products.values()}, schema_name, schema


@contextmanager
def https_repository(work, java_home, application):
    """Serve one exact archive through a scoped synthetic Basic credential."""
    tls = work / "tls"
    tls.mkdir()
    config = tls / "certificate.cnf"
    config.write_text("[req]\ndistinguished_name = dn\nprompt = no\nx509_extensions = ext\n"
                      "[dn]\nCN = localhost\n[ext]\nsubjectAltName = IP:127.0.0.1\n")
    cert, key, truststore = (tls / name for name in ("cert.pem", "key.pem", "trust.p12"))
    with (tls / "setup.log").open("wb") as log:
        subprocess.run(["openssl", "req", "-new", "-x509", "-nodes", "-newkey", "rsa:2048",
                        "-days", "1", "-config", config, "-keyout", key, "-out", cert],
                       check=True, stdout=log, stderr=log)
        subprocess.run([java_home / "bin/keytool", "-importcert", "-noprompt", "-alias", "fixture",
                        "-file", cert, "-keystore", truststore, "-storepass", "changeit"],
                       check=True, stdout=log, stderr=log)
    auth = "Basic " + base64.b64encode(b"archive-fixture:archive-fixture-pass").decode()
    requests = []
    path = f"/repo/{application.name}"
    package_bytes = application.read_bytes()

    class Peer(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            requests.append((self.path, self.headers.get("Authorization") == auth))
            if requests[-1] != (path, True):
                self.send_error(403)
                return
            self.send_response(200)
            self.send_header("Content-Length", str(len(package_bytes)))
            self.end_headers()
            self.wfile.write(package_bytes)

        def log_message(self, *_):
            pass

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Peer) as server:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        server.socket = context.wrap_socket(server.socket, server_side=True)
        thread = Thread(target=server.serve_forever)
        thread.start()
        try:
            yield f"https://127.0.0.1:{server.server_port}/repo/", truststore
            assert requests == [(path, True)], requests
        finally:
            server.shutdown()
            thread.join()


def wait_for_signal(entry, args, work, env, sig):
    with (work / f"{sig.name}.stdout").open("wb") as stdout, (work / f"{sig.name}.stderr").open("wb") as stderr:
        with subprocess.Popen([entry, *args], cwd=work, env=env | {"SCHELM_TEST_SIGNAL": "true"},
                              stdout=stdout, stderr=stderr) as child:
            try:
                deadline = time.monotonic() + 30
                while b"archive Groovy Model:" not in Path(stderr.name).read_bytes():
                    assert child.poll() is None and time.monotonic() < deadline, Path(stderr.name).read_text()
                    time.sleep(0.05)
                process = subprocess.check_output(["ps", "-p", str(child.pid), "-o", "comm="], text=True)
                assert Path(process.strip()).name == "java", process
                child.send_signal(sig)
                status = child.wait(10)
                assert status in (-sig, 128 + sig), status
                assert Path(stdout.name).stat().st_size == 0
                print(f"{sig.name}: {status}; Java owns launcher PID", flush=True)
            finally:
                if child.poll() is None:
                    child.kill()


def qualify_yaml_databases(run, work, repository):
    relative = "yaml-database-publications"
    checkout = work / relative
    packages, _, _ = prepare_checkout(checkout, repository)
    deployment_path = checkout / "schelm.yaml"
    deployment = yaml.safe_load(deployment_path.read_text())
    project_path = checkout / "ops.schelm.yaml"
    project = yaml.safe_load(project_path.read_text())
    project.update(
        shared=[{"path": "inventory/main.database.yaml", "key": "pg-main"},
                {"path": "inventory/audit.database.yaml", "key": "pg-audit"}],
        stages={
            "test": {"environment": "models/test.yaml"},
            "prod": {"environment": "models/test.yaml", "fragments": [
                {"path": "inventory/prod.database.yaml", "key": "pg-main", "replaces": ["pg-main"]},
                {"path": "inventory/dedicated.database.yaml", "key": "pg-dedicated"},
            ]},
        },
    )
    project_path.write_text(yaml.safe_dump(project))
    stage = checkout / "models/test.yaml"
    platform = yaml.safe_load(stage.read_text())
    platform.pop("database")
    platform.pop("auditDatabase")
    stage.write_text(yaml.safe_dump(platform))

    inventory = checkout / "inventory"
    inventory.mkdir()
    main = {"keys": ["database", "billing.database"], "description": "Central PostgreSQL instance",
            "host": "pg-main.internal", "port": 5432}
    (inventory / "main.database.yaml").write_text(yaml.safe_dump(main))
    (inventory / "audit.database.yaml").write_text(yaml.safe_dump(
        {"keys": ["auditDatabase"], "host": "pg-audit.internal", "port": 5432}))
    (inventory / "prod.database.yaml").write_text(yaml.safe_dump(dict(main, host="pg-main.prod.internal")))
    (inventory / "dedicated.database.yaml").write_text(yaml.safe_dump(
        {"keys": ["production.dedicated"], "host": "pg-dedicated.prod.internal", "port": 6432}))
    run("database-resolve", "resolve", relative, "-e", "test")
    index = checkout / ".schelm/resolutions.properties"
    evidence = index.read_bytes()
    run("database-prod-operator", "resolve", "--checkout", relative, "--operations", "default", "-e", "prod", "--write-lock")
    run("database-prod-application", "resolve", relative, "-e", "prod", "--write-lock")
    run("database-schemas", "schemas", relative, "-e", "test")
    schemas = checkout / "schemas/test/deployments/acme-order"
    associations = yaml.safe_load((schemas / "associations.yaml").read_text())["files"]
    resource = "io.schelm.ops.ReferencePostgres.schema.json"
    assert associations["inventory/main.database.yaml"] == resource
    assert associations["inventory/audit.database.yaml"] == resource
    operator = checkout / project["operatorProfiles"]["default"]["package"]["location"]
    with zipfile.ZipFile(operator) as archive:
        operator_descriptor = yaml.safe_load(archive.read("package.yaml"))
        fragment = operator_descriptor["roots"]["fragments"]["postgres"]
        assert fragment["type"] == "io.schelm.ops.ReferencePostgres" and fragment["schemas"] == [resource]
        with zipfile.ZipFile(BytesIO(archive.read(fragment["jar"]))) as implementation:
            assert (schemas / resource).read_bytes() == implementation.read(f"META-INF/schelm/json-schema/{resource}")
    run("database-validate", "ops", "validate", relative, "-e", "test")
    def render_endpoint(label, stage):
        result = run(label, "render", relative, "-e", stage)
        config, = [item for item in yaml.safe_load_all(result.stdout) if item["kind"] == "ConfigMap"]
        return yaml.safe_load(config["data"]["application.yaml"])["order"]["database"]

    test = render_endpoint("database-render-test", "test")
    assert test == {"host": "pg-main.internal", "port": 5432}
    prod = render_endpoint("database-render-replacement", "prod")
    assert prod == {"host": "pg-main.prod.internal", "port": 5432}
    assignment = "assignments/orders-prod.yaml"
    (checkout / "assignments").mkdir()
    (checkout / assignment).write_text(yaml.safe_dump({"roles": {"database": "pg-dedicated"}}))
    policy_path = checkout / "schelm-repo.yaml"
    policy = yaml.safe_load(policy_path.read_text())
    policy["deployments"] = {deployment["deploymentId"]: {
        "descriptor": "schelm.yaml", "operationsContext": "default", "assignments": {"prod": assignment}}}
    policy["operationsProjects"] = {"default": {"project": "ops.schelm.yaml"}}
    policy_path.write_text(yaml.safe_dump(policy))
    assigned = render_endpoint("database-render-assignment", "prod")
    assert assigned == {"host": "pg-dedicated.prod.internal", "port": 6432}
    assert render_endpoint("database-render-test-replay", "test") == test
    assert index.read_bytes() == evidence
    published = work / "published-database"
    neighbor = work / "database-neighbor.yaml"
    neighbor.write_text("neighbor: preserved\n")
    run("database-publish", "render", relative, "-e", "test", "-o", published)
    previous = {path.relative_to(published): path.read_bytes() for path in published.rglob("*") if path.is_file()}
    audit_file = inventory / "audit.database.yaml"
    audit_bytes = audit_file.read_bytes()
    audit_file.write_text(yaml.safe_dump({"keys": ["another.audit"], "host": "pg-audit.internal", "port": 5432}))
    try:
        rejected = run("database-mandatory-audit", "render", relative, "-e", "test", "-o", published, status=5)
        assert b"APP_OP_PREPARATION" in rejected.stderr and b"auditDatabase" in rejected.stderr
        assert not rejected.stdout
        assert {path.relative_to(published): path.read_bytes() for path in published.rglob("*") if path.is_file()} == previous
        assert neighbor.read_text() == "neighbor: preserved\n"
    finally:
        audit_file.write_bytes(audit_bytes)
    assert render_endpoint("database-render-after-failure", "test") == test
    return {"packages": packages, "schemaSha256": sha256((schemas / resource).read_bytes()),
            "test": test, "prodReplacement": prod, "prodAssignment": assigned}



def qualify_checkout_schemas(managed, independent, grouped_files, preview_files, api_path, preview_path,
                             release_path, api, preview, release, maven_release, store_member):
    def validator(output, associations, document, schema_name):
        assert associations[document] == schema_name
        schema = json.loads((output / schema_name).read_bytes())
        Draft202012Validator.check_schema(schema)
        return Draft202012Validator(schema)

    grouped_schema = "io.schelm.cli.GitOpsDescriptor.grouped.schema.json"
    independent_schema = "io.schelm.cli.GitOpsDescriptor.schema.json"
    release_schema = "io.schelm.cli.GitOpsRelease.schema.json"
    grouped = validator(managed, grouped_files, api_path, grouped_schema)
    standalone = validator(independent, preview_files, preview_path, independent_schema)
    release_validator = validator(managed, grouped_files, release_path, release_schema)

    grouped.validate(api)
    grouped.validate(dict(api, render={"defaultNamespace": "records", "inputs": "scripts"}))
    assert not grouped.is_valid(dict(api, applicationPackage=preview["applicationPackage"]))
    assert not grouped.is_valid(dict(api, applicationPackage=None))
    assert not grouped.is_valid(dict(api, repository="https://packages.example.invalid/"))
    assert not grouped.is_valid(dict(api, render={"output": "published/records"}))
    assert not grouped.is_valid(dict(api, render={"output": None}))
    standalone.validate(preview)
    standalone.validate(dict(preview, repository="https://packages.example.invalid/",
                             render={"output": "published/preview"}))
    assert not standalone.is_valid(api)

    release_validator.validate(release)
    release_validator.validate(maven_release)
    for locator in ({}, {"location": ""}, {"module": " \t\n"}, {"location": None}, {"module": 17},
                    {"location": "packages/store.zip", "module": "io.schelm:records-store-package"},
                    {"location": "packages/store.zip", "module": ""}):
        invalid = dict(release, members=release["members"] | {store_member: {"id": store_member, **locator}})
        assert not release_validator.is_valid(invalid), invalid
    return {name: sha256((directory / name).read_bytes()) for name, directory in (
        (grouped_schema, managed), (independent_schema, independent), (release_schema, managed))}


def qualify_release_authoring(run, work, repository, java_home):
    checkout = work / "records"
    shutil.copytree(ROOT / "modules/cli/fixtures/records", checkout)
    version = "0.1.0-SNAPSHOT"
    release_file = "releases/records.yaml"

    def write(path, document):
        target = checkout / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(document if isinstance(document, str) else yaml.safe_dump(document))

    def invoke(label, *args, stage="test", status=0, options=None):
        return run(f"records-{label}", *args, "--checkout", checkout, "-e", stage, status=status, options=options)

    def model(workload):
        return f"workloads/{workload}/application.yaml"

    def read(path):
        return yaml.safe_load((checkout / path).read_text())

    def package(name):
        archive = repository / f"io/schelm/{name}/{version}/{name}-{version}.zip"
        local = checkout / "packages" / archive.name
        local.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(archive, local)
        return local

    api, store, operator = map(package, ("records-api-package", "records-store-package", "ops-package"))
    selection = read(release_file)
    members = selection["members"]
    api_member, store_member, preview_member = "records-api", "records-store", "records-preview"
    api_descriptor = "workloads/api/deployment.yaml"
    preview_descriptor = "workloads/preview/deployment.yaml"
    service = read(model("api"))
    preview_model = read(model("preview"))
    write(model("store"), "unsupported: [unopened sibling model")

    help_text = b" ".join(run("records-schemas-help", "schemas", "--help").stdout.split())
    assert b"Run resolve --release first" in help_text and b"choose that member with --deployment" in help_text
    assert not invoke("cold-schemas", "schemas", "--deployment", api_member, status=6).stdout
    with https_repository(checkout, java_home, store) as (scope, truststore):
        write(release_file, dict(selection, members=members | {
            store_member: dict(members[store_member], location=scope + store.name)}))
        resolved = invoke("test-resolve", "resolve", "--release", "records", "--repository-auth-scope", scope,
                          "--repository-username-env", "ARCHIVE_USER", "--repository-password-env", "ARCHIVE_PASSWORD",
                          options={"ARCHIVE_USER": "archive-fixture", "ARCHIVE_PASSWORD": "archive-fixture-pass",
                                   "SCHELM_OPTS": f'-Djavax.net.ssl.trustStore="{truststore}" -Djavax.net.ssl.trustStorePassword=changeit'})
        assert b"Verified release" in resolved.stderr and not resolved.stdout
    assert not (checkout / "locks").exists()
    report = json.loads(invoke("test-inspect", "ops", "inspect", "--deployment", api_member, "--format", "json").stdout)
    assert report["scope"]["release"]["selectedMember"] == api_member
    assert report["scope"]["release"]["admittedMembers"] == [api_member, store_member]
    assert report["scope"]["release"]["selection"] == release_file
    assert report["scope"]["release"]["versionPointer"] == "/version"
    assert report["scope"]["application"]["archiveSha256"] == sha256(api.read_bytes())
    assert report["scope"]["operator"]["archiveSha256"] == sha256(operator.read_bytes())
    for role in ("application", "operator"):
        assert report["scope"][role]["proof"] == {"source": "verified-local-selection", "lockPath": None}
    write(model("api"), dict(service, version=version))
    bad = invoke("authored-version", "ops", "inspect", "--deployment", api_member, "--format", "json", status=5)
    assert not bad.stdout and (model("api") + "#/version").encode() in bad.stderr
    write(model("api"), service)

    # Resolve the same finished bytes through file and Maven shortcuts on a cold Prod candidate.
    shutil.rmtree(checkout / ".schelm")
    maven_selection = dict(selection, repository=repository.as_uri() + "/", members={
        api_member: dict(members[api_member], location=api.as_uri()),
        store_member: {"id": store_member, "module": "io.schelm:records-store-package"}})
    write(release_file, maven_selection)
    release = ("resolve", "--release", "records", "--write-lock")
    missing = invoke("prod-missing-operator", *release, stage="prod", status=6)
    assert b"Missing required Operator lock" in missing.stderr
    invoke("prod-operator", "resolve", "--operations", "platform", "--write-lock", stage="prod")
    invoke("prod-release", *release, stage="prod")
    prod = json.loads(invoke("prod-inspect", "ops", "inspect", "--deployment", api_member, "--format", "json", stage="prod").stdout)
    assert prod["scope"]["release"] == report["scope"]["release"]
    for role, lock in (("application", "releases/records.lock"), ("operator", "operations/platform.lock")):
        assert prod["scope"][role]["archiveSha256"] == report["scope"][role]["archiveSha256"]
        assert prod["scope"][role]["proof"] == {"source": "verified-lock", "lockPath": f"locks/prod/{lock}"}
    invoke("prod-schemas", "schemas", "--deployment", api_member, stage="prod")
    invoke("preview-resolve", "resolve", "--deployment", preview_member)
    invoke("preview-schemas", "schemas", "--deployment", preview_member)
    managed = checkout / "schemas/prod/deployments" / api_member
    independent = checkout / "schemas/test/deployments" / preview_member
    grouped_files = yaml.safe_load((managed / "associations.yaml").read_text())["files"]
    preview_files = yaml.safe_load((independent / "associations.yaml").read_text())["files"]
    assert model("store") not in grouped_files
    assert release_file not in preview_files
    configuration_schemas = qualify_checkout_schemas(
        managed, independent, grouped_files, preview_files, api_descriptor, preview_descriptor,
        release_file, read(api_descriptor), read(preview_descriptor), selection, maven_selection, store_member,
    )
    view, original = grouped_files[model("api")], preview_files[model("preview")]
    assert view.endswith(".authored-input.schema.json") and view != original
    schemas = {}
    with zipfile.ZipFile(api) as archive:
        root = yaml.safe_load(archive.read("package.yaml"))["roots"]["application"]
        with zipfile.ZipFile(BytesIO(archive.read(root["jar"]))) as defining_jar:
            for name in root["schemas"]:
                original_bytes = defining_jar.read(f"META-INF/schelm/json-schema/{name}")
                assert (managed / name).read_bytes() == (independent / name).read_bytes() == original_bytes
                schemas[name] = sha256(original_bytes)
    for path in (managed / view, independent / original):
        schema = json.loads(path.read_bytes())
        Draft202012Validator.check_schema(schema)
        validator = Draft202012Validator(schema)
        managed_view = path.name == view
        assert validator.is_valid(service) == managed_view
        assert validator.is_valid(preview_model) != managed_view
        payload = service if managed_view else preview_model
        assert not validator.is_valid(dict(payload, connector={}))
        for value in (version, "different", None):
            assert validator.is_valid(dict(service, version=value)) == (path.name == original and value is not None)
    pins = {path.relative_to(checkout): sha256(path.read_bytes()) for path in (checkout / "locks").rglob("*.lock")}
    pin = checkout / "locks/prod/releases/records.lock"
    for member, archive in ((api_member, api), (store_member, store)):
        assert f"members.{member}.sha256={sha256(archive.read_bytes())}" in pin.read_text()
    assert b"render --release records" in invoke("render-scope", "render", "--deployment", api_member, status=3).stderr
    shutil.rmtree(checkout / ".schelm")
    write(release_file, dict(selection, members=members | {
        store_member: dict(members[store_member], location="packages/missing.zip")}))
    reviewed = {path: sha256(path.read_bytes()) for path in managed.iterdir()}
    assert not invoke("late-missing-member", *release, stage="prod", status=4).stdout
    assert not invoke("blocked-member-schemas", "schemas", "--deployment", api_member, stage="prod", status=6).stdout
    assert all(sha256(path.read_bytes()) == digest for path, digest in reviewed.items())
    assert all(sha256((checkout / path).read_bytes()) == digest for path, digest in pins.items())
    return {"serviceAssociation": view, "originalSchemas": schemas, "configurationSchemas": configuration_schemas,
            "pins": {str(path): digest for path, digest in pins.items()},
            "archiveSha256": {name: sha256(path.read_bytes()) for name, path in {
                api_member: api, store_member: store, "reference-ops": operator}.items()}}


def qualify(archive, jar, repository, output):
    output.mkdir()
    installation, version = extract(archive, jar, output)
    java_home = Path(os.environ["JAVA_HOME"])
    env = {key: value for key, value in os.environ.items() if key not in {
        "JAVA_OPTS", "SCHELM_OPTS", "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS",
        "SCHELM_VERBOSITY", "SCHELM_TEST_CANCEL", "SCHELM_TEST_SIGNAL"
    }}
    java = subprocess.run([java_home / "bin/java", "-version"], env=env, capture_output=True,
                          text=True, check=True).stderr
    assert 'version "21' in java, java
    work = output / "invocation"
    work.mkdir()
    entry = installation / "bin/schelm"

    def run(label, *args, status=0, options=None):
        result = subprocess.run([entry, *args], cwd=work, env=env | (options or {}),
                                capture_output=True, timeout=60)
        (work / f"{label}.stdout").write_bytes(result.stdout)
        (work / f"{label}.stderr").write_bytes(result.stderr)
        assert result.returncode == status, (label, result.returncode, result.stderr.decode(errors="replace"))
        print(f"{label}: {result.returncode}", flush=True)
        return result

    help_result = run("help", "--help")
    assert b"Usage: schelm" in help_result.stdout and not help_result.stderr
    version_result = run("version", "--version")
    assert version.encode() in version_result.stdout and not version_result.stderr
    assert not run("usage", "--unknown", status=2).stdout
    assert b"JAVA_HOME" in run("invalid-java-home", "--version", status=1,
                               options={"JAVA_HOME": str(work / "missing Java")}).stderr
    assert run("path-java", "--version", options={"JAVA_HOME": "",
               "PATH": f"{java_home}/bin{os.pathsep}{env['PATH']}"}).stdout == version_result.stdout
    assert b"Picked up JDK_JAVA_OPTIONS" in run("jdk-options", "--version",
        options={"JDK_JAVA_OPTIONS": "-Dschelm.distribution.startup=true"}).stderr

    installation = installation.rename(output / "relocated Ü 'install'")
    links = output / "user bin"
    links.mkdir()
    (links / "schelm").symlink_to(Path("..") / installation.name / "bin/schelm")
    entry = "schelm"
    env["PATH"] = f"{links}{os.pathsep}{env['PATH']}"
    relative = "-répo 'one' $data"
    checkout = work / relative
    packages, schema_name, application_schema = prepare_checkout(checkout, repository)
    render = ("render", "-e", "test", "--", relative)
    assert not run("cold-render", *render, status=6).stdout
    config = checkout / "schelm.yaml"
    application = next((checkout / "packages").glob("order-package-*.zip"))
    with https_repository(work, java_home, application) as (scope, truststore):
        config.write_text(config.read_text().replace(f"packages/{application.name}", scope + application.name))
        resolved = run("cold-resolve", "resolve", "-e", "test", "--repository-auth-scope", scope,
                       "--repository-username-env", "ARCHIVE_USER", "--repository-password-env", "ARCHIVE_PASSWORD",
                       "--", relative, options={
                           "ARCHIVE_USER": "archive-fixture",
                           "ARCHIVE_PASSWORD": "archive-fixture-pass",
                           "SCHELM_OPTS": (
                               f'-Djavax.net.ssl.trustStore="{truststore}" '
                               "-Djavax.net.ssl.trustStorePassword=changeit"
                           ),
                       })
        assert not resolved.stdout and b"archive-fixture-pass" not in resolved.stderr
    index = checkout / ".schelm/resolutions.properties"
    evidence = index.read_bytes()
    (checkout / "packages").rename(work / "unavailable sources")
    result = run("offline-render", *render, options={
        "JAVA_OPTS": '-Dschelm.distribution.first="java opts"',
        "SCHELM_OPTS": '-Dschelm.distribution.second="schelm opts"'
    })
    documents = list(yaml.safe_load_all(result.stdout))
    assert {document["kind"] for document in documents} == {"ConfigMap", "KafkaTopic", "KafkaUser"}
    config = next(document for document in documents if document["kind"] == "ConfigMap")
    application_config = yaml.safe_load(config["data"]["application.yaml"])
    assert application_config["order"]["environment"] == "test"
    assert b"archive Groovy Model: java opts, schelm opts" in result.stderr
    assert b"archive Groovy Model" not in result.stdout
    direct = subprocess.run([java_home / "bin/java", "-jar", jar, *render], cwd=work, env=env,
                            capture_output=True, timeout=60, check=True)
    assert direct.stdout == result.stdout
    target = "rendered Ü 'output'"
    assert not run("directory-render", "render", "-e", "test", "-o", target, "--", relative).stdout
    destination = work / target
    published = {p.relative_to(destination): p.read_bytes() for p in destination.rglob("*") if p.is_file()}
    assert any(path.suffix == ".yaml" for path in published)

    application_model = checkout / "models/application.acme-order-application.yaml"
    original_model = application_model.read_bytes()
    invalid_model = yaml.safe_load(original_model)
    invalid_model["messaging"] = {"resultTopic": {"pattern": "PREFIX"}}
    try:
        application_model.write_text(yaml.safe_dump(invalid_model))
        invalid = run("invalid-topic-provisioning", "render", "-e", "test", "-o", target, "--", relative, status=5)
        assert not invalid.stdout
        assert b"Cannot complete APPLICATION_MODEL" in invalid.stderr
        assert b"resultTopic" in invalid.stderr and b"ERROR: validation finding" in invalid.stderr
        assert {p.relative_to(destination): p.read_bytes() for p in destination.rglob("*") if p.is_file()} == published
    finally:
        application_model.write_bytes(original_model)

    assert not run("offline-schemas", "schemas", "-e", "test", "--", relative).stdout
    assert (checkout / "schemas/test/deployments/acme-order" / schema_name).read_bytes() == application_schema
    assert index.read_bytes() == evidence and not (checkout / "locks").exists()
    assert not run("cooperative-cancellation", *render, status=12,
                   options={"SCHELM_TEST_CANCEL": "true"}).stdout
    for sig in (signal.SIGINT, signal.SIGTERM):
        wait_for_signal(entry, render, work, env, sig)
    databases = qualify_yaml_databases(run, work, repository)
    release_authoring = qualify_release_authoring(run, work, repository, java_home)
    evidence = {
        "databasePublications": databases,
        "releaseAuthoring": release_authoring,
        "platform": platform.platform(), "java": java.strip(), "version": version,
        "archive": {"name": archive.name, "sha256": sha256(archive.read_bytes())},
        "containedJar": {"path": JAR, "sha256": sha256(jar.read_bytes())},
        "packages": packages, "stdoutYamlSha256": sha256(result.stdout),
    }
    (output / "archive-binding.json").write_text(json.dumps(evidence, indent=2) + "\n")
    print(json.dumps(evidence, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("archive", "jar", "repository", "output"):
        parser.add_argument(name, type=lambda value: Path(value).resolve())
    args = parser.parse_args()
    qualify(args.archive, args.jar, args.repository, args.output)
