#!/usr/bin/env python3
"""Exercise the finished Shadow archive against independently published Packages."""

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
from urllib.parse import unquote, urlsplit
import zipfile

import yaml
from jsonschema import Draft202012Validator


ROOT = Path(__file__).resolve().parents[1]
JAR = "lib/schelm-cli.jar"


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def verify_pin(path, **expected):
    fields = dict(line.split("=", 1) for line in path.read_text().splitlines() if not line.startswith("#"))
    assert {name: fields[name] for name in ("format", "runtime", "lockFormat")} == {
        "format": "1", "runtime": "1", "lockFormat": "1",
    }
    assert {name: fields[name] for name in expected} == expected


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
        "operationsPackage": (project["profiles"]["default"]["package"], "ops-package"),
    }
    for role, (selected, module) in selections.items():
        package = repository / "io/schelm" / module / selected["version"] / Path(selected["location"]).name
        destination = checkout / selected["location"]
        destination.parent.mkdir(exist_ok=True)
        shutil.copyfile(package, destination)
        products[role] = destination
    with zipfile.ZipFile(products["operationsPackage"]) as operator:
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
    run("database-resolve", "resolve", relative, "-s", "test")
    index = checkout / ".schelm/resolutions.properties"
    evidence = index.read_bytes()
    run("database-prod-operator", "resolve", "--checkout", relative, "--operations", "default", "-s", "prod", "--write-lock")
    run("database-prod-application", "resolve", relative, "-s", "prod", "--write-lock")
    run("database-schemas", "schemas", relative, "-s", "test")
    schemas = checkout / "schemas/test/deployments/acme-order"
    associations = yaml.safe_load((schemas / "associations.yaml").read_text())["files"]
    resource = "io.schelm.ops.ReferencePostgres.schema.json"
    assert associations["inventory/main.database.yaml"] == resource
    assert associations["inventory/audit.database.yaml"] == resource
    operator = checkout / project["profiles"]["default"]["package"]["location"]
    with zipfile.ZipFile(operator) as archive:
        operator_descriptor = yaml.safe_load(archive.read("package.yaml"))
        fragment = operator_descriptor["roots"]["fragments"]["postgres"]
        assert fragment["type"] == "io.schelm.ops.ReferencePostgres" and fragment["schemas"] == [resource]
        with zipfile.ZipFile(BytesIO(archive.read(fragment["jar"]))) as implementation:
            assert (schemas / resource).read_bytes() == implementation.read(f"META-INF/schelm/json-schema/{resource}")
    run("database-validate", "ops", "validate", relative, "-s", "test")
    def render_endpoint(label, stage):
        result = run(label, "render", relative, "-s", stage)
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
    run("database-publish", "render", relative, "-s", "test", "-o", published)
    previous = {path.relative_to(published): path.read_bytes() for path in published.rglob("*") if path.is_file()}
    audit_file = inventory / "audit.database.yaml"
    audit_bytes = audit_file.read_bytes()
    audit_file.write_text(yaml.safe_dump({"keys": ["another.audit"], "host": "pg-audit.internal", "port": 5432}))
    try:
        rejected = run("database-mandatory-audit", "render", relative, "-s", "test", "-o", published, status=5)
        assert b"JOINT_PREPARATION" in rejected.stderr and b"auditDatabase" in rejected.stderr
        assert not rejected.stdout
        assert {path.relative_to(published): path.read_bytes() for path in published.rglob("*") if path.is_file()} == previous
        assert neighbor.read_text() == "neighbor: preserved\n"
    finally:
        audit_file.write_bytes(audit_bytes)
    assert render_endpoint("database-render-after-failure", "test") == test
    return {"packages": packages, "schemaSha256": sha256((schemas / resource).read_bytes()),
            "test": test, "prodReplacement": prod, "prodAssignment": assigned}



def qualify_checkout_schemas(source_jar, checkout, managed, independent, grouped_files, preview_files,
                             api_path, preview_path, release_path, release, maven_release, store_member):
    resources = {}

    def validator(output, associations, document, schema_name):
        assert associations[document] == schema_name
        content = (output / schema_name).read_bytes()
        with zipfile.ZipFile(source_jar) as archive:
            assert content == archive.read(f"META-INF/schelm/json-schema/{schema_name}")
        resources[schema_name] = sha256(content)
        schema = json.loads(content)
        Draft202012Validator.check_schema(schema)
        return Draft202012Validator(schema)

    def read(path):
        return yaml.safe_load((checkout / path).read_text())

    grouped_schema = "io.schelm.cli.GitOpsDescriptor.grouped.schema.json"
    independent_schema = "io.schelm.cli.GitOpsDescriptor.schema.json"
    release_schema = "io.schelm.cli.GitOpsRelease.schema.json"
    repository_path = "schelm-repo.yaml"
    project_path = "ops/project.yaml"
    grouped = validator(managed, grouped_files, api_path, grouped_schema)
    standalone = validator(independent, preview_files, preview_path, independent_schema)
    release_validator = validator(managed, grouped_files, release_path, release_schema)
    repository = validator(managed, grouped_files, repository_path, "io.schelm.cli.GitOpsRepository.schema.json")
    operations = validator(managed, grouped_files, project_path, "io.schelm.cli.OperationsProject.schema.json")

    catalog = read(repository_path)
    repository.validate(catalog)
    assert not repository.is_valid(dict(catalog, activeStage=[]))
    for allowlist, valid in ((["test"], True), ([], False), (["test", "test"], False),
                             ("test", False), ([True], False), (None, False)):
        deployments = catalog["deployments"] | {
            "records-api": dict(catalog["deployments"]["records-api"], eligibleStages=allowlist)}
        assert repository.is_valid(dict(catalog, deployments=deployments)) == valid
    project = read(project_path)
    operations.validate(project)
    assert not operations.is_valid(dict(project, profiles=[]))
    invalid_stage = dict(project["stages"]["prod"], environment=[])
    assert not operations.is_valid(dict(project, stages=project["stages"] | {"prod": invalid_stage}))

    api, preview = read(api_path), read(preview_path)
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
    return resources


def records_product(path, role):
    with zipfile.ZipFile(path) as archive:
        descriptor = archive.read("package.yaml")
        metadata = yaml.safe_load(descriptor)
        assert (metadata["format"], metadata["runtime"]) == ("1", "1")
        assert metadata["kind"] == ("application" if role == "application" else "operations")
        root = metadata["roots"][role]
        defining_jar = archive.read(root["jar"])
        with zipfile.ZipFile(BytesIO(defining_jar)) as jar:
            schemas = {name: jar.read(f"META-INF/schelm/json-schema/{name}") for name in root.get("schemas", [])}
        if role == "application":
            assert metadata["renderer"]["script"].get("bundle", "application.yaml") == "application.yaml"
            script = ROOT / "examples/standard-applications/records/src/main/render/records.render.groovy"
            assert archive.read(f"render/{script.name}") == script.read_bytes()
        return {
            "id": metadata["id"], "version": metadata["version"],
            "archiveSha256": sha256(path.read_bytes()), "descriptorSha256": sha256(descriptor),
            "rootType": root["type"], "definingJar": root["jar"],
            "componentJars": {name: sha256(archive.read(name)) for name in archive.namelist()
                              if name.startswith("lib/") and name.endswith(".jar")},
        }, schemas


def verify_records_classes(trace, products, reader):
    expected = {}
    for product in products:
        expected.setdefault(product["rootType"], set()).add((
            Path(product["definingJar"]).name, product["componentJars"][product["definingJar"]]))
    actual = {name: set() for name in expected}
    cli_sources = set()
    for line in trace.read_text().splitlines():
        event, sep, origin = line.partition(" source: file:")
        if not sep:
            continue
        name = event.rsplit(" ", 1)[-1]
        if name in actual or name == "io.schelm.cli.SchelmCli":
            source = Path(unquote(urlsplit("file:" + origin).path)).resolve()
            if name in actual:
                actual[name].add((source.name, sha256(source.read_bytes())))
            else:
                cli_sources.add(source)
    assert cli_sources == {reader.resolve()}, cli_sources
    assert actual == expected, (actual, expected)
    return {name: [{"jar": jar, "sha256": digest} for jar, digest in sorted(sources)]
            for name, sources in actual.items()}


def records_tree(directory):
    return {path.relative_to(directory).as_posix(): path.read_bytes()
            for path in directory.rglob("*") if path.is_file()}


def assert_records_ownership(document, deployment, package, version, stage):
    expected = {"schelm.io/deployment-id": deployment, "schelm.io/managed-by": "schelm",
                "schelm.io/package": package, "schelm.io/package-version": version,
                "schelm.io/environment": stage}
    annotations = document["metadata"]["annotations"]
    actual = {key: annotations.get(key) for key in expected}
    assert actual == expected, (actual, expected)


def records_manifests(directory, stage, fallback, *, names=("records-api", "records-store"),
                      namespaces=(None, None), store_bundle="application.yaml"):
    paths = ("records-api/application.yaml", f"records-store/{store_bundle}")
    files = records_tree(directory)
    assert set(files) == set(paths), files.keys()
    assert {path.relative_to(directory).as_posix() for path in directory.rglob("*") if path.is_dir()} == {
        str(Path(path).parent) for path in paths}
    targets = {}
    for deployment, path, name, namespace in zip(("records-api", "records-store"), paths, names, namespaces):
        document, = yaml.safe_load_all(files[path])
        assert (document["apiVersion"], document["kind"]) == ("v1", "ConfigMap")
        assert document["metadata"]["name"] == name
        assert document["metadata"].get("namespace") == namespace
        assert_records_ownership(document, deployment, deployment, "0.1.0-SNAPSHOT", stage)
        assert document["data"] == {"applicationVersion": "0.1.0-SNAPSHOT", "connectorVersion": "3.2.0",
                                    "zone": f"records-{stage}"}
        targets[path] = ["", "ConfigMap", namespace or fallback, name]
    return targets, files


def assert_records_locations(diagnostics, paths, *, documents=True):
    for path in paths:
        quoted = f"artifact='{path}'".encode()
        origin = b"records.render.groovy"
        assert any(quoted in line and f"member path='{Path(path).name}'".encode() in line and origin in line
                   and (not documents or b"document=1" in line) for line in diagnostics.splitlines()), diagnostics


def qualify_records_failures(invoke, checkout, stage_files, store, fallback):
    api_path = "workloads/api/application.yaml"
    store_path = "workloads/store/application.yaml"
    api_descriptor = checkout / "workloads/api/deployment.yaml"
    store_descriptor = checkout / "workloads/store/deployment.yaml"
    release_file = checkout / "releases/records.yaml"
    catalog = checkout / "schelm-repo.yaml"
    test_target, prod_target = (checkout / f"published/releases/records/{stage}" for stage in ("test", "prod"))
    paths = tuple(stage_files["test"])
    render = ("render", "--release", "records")

    @contextmanager
    def replace(path, content):
        path = checkout / path
        original = path.read_bytes() if path.exists() else None
        try:
            path.write_text(content if isinstance(content, str) else yaml.safe_dump(content))
            yield
        finally:
            if original is None:
                path.unlink()
            else:
                path.write_bytes(original)

    def reject(label, code, *expected, stage="test"):
        result = invoke(label, *render, stage=stage, status=code)
        assert not result.stdout and b"Published " not in result.stderr
        assert all(value in result.stderr for value in expected), result.stderr
        assert records_tree(test_target) == stage_files["test"]
        assert records_tree(prod_target) == stage_files["prod"]
        return result.stderr

    api_model = yaml.safe_load((checkout / api_path).read_text())
    store_model = yaml.safe_load((checkout / store_path).read_text())
    store_settings = yaml.safe_load(store_descriptor.read_text())
    duplicate = dict(store_model, serviceName="records-api")
    different_default = dict(store_settings, render={"defaultNamespace": "records-archive"})
    identity = f"group=''; kind='ConfigMap'; effective namespace='{fallback}'; name='records-api'".encode()
    with replace(store_path, duplicate):
        finding = reject("duplicate-resource", 10, b"DUPLICATE_RESOURCE", identity)
        assert_records_locations(finding, paths)
    with replace(store_path, dict(store_model, resourceNamespace="")):
        assert not invoke("empty-namespace-uses-common-default", *render).stdout
        records_manifests(test_target, "test", fallback, namespaces=(None, ""))
    assert not invoke("restore-absent-namespace", *render).stdout
    assert records_tree(test_target) == stage_files["test"]
    with replace(store_descriptor, different_default):
        with replace(store_path, dict(store_model, resourceNamespace="")):
            finding = reject("used-defaults", 10, b"CONFLICTING_DEFAULT_NAMESPACE",
                             b"Align member namespace defaults or supply explicit namespaces")
            assert_records_locations(finding, paths)
            for path, used in (("records-api/application.yaml", fallback), ("records-store/application.yaml", "records-archive")):
                assert any(f"artifact='{path}'".encode() in line and f"document=1; fallback namespace='{used}'".encode() in line
                           for line in finding.splitlines()), finding
        with replace(store_path, dict(duplicate, resourceNamespace=fallback)):
            finding = reject("explicit-overrides-default", 10, b"DUPLICATE_RESOURCE", identity)
            assert_records_locations(finding, paths)
        with replace(api_path, dict(api_model, resourceNamespace=fallback)):
            with replace(store_path, dict(duplicate, resourceNamespace="records-archive")):
                assert not invoke("distinct-explicit-namespaces", *render).stdout
                records_manifests(test_target, "test", fallback, names=("records-api", "records-api"),
                                  namespaces=(fallback, "records-archive"))
    assert not invoke("restore-default-bundles", *render).stdout
    assert records_tree(test_target) == stage_files["test"]

    with replace(store_descriptor, dict(store_settings, render={"defaultNamespace": ""})):
        finding = reject("member-required-check", 10, b"RENDERING", b"MISSING_NAMESPACE", b"member='records-store'")
        assert_records_locations(finding, ("records-store/application.yaml",))
    # Route only Store to a valid Environment whose optional platform Fact is
    # missing. The same finished Script fails when it reads that Fact.
    catalog_model = yaml.safe_load(catalog.read_text())
    store_context = "store-without-platform"
    catalog_model["operationsProjects"][store_context] = {
        "project": "ops/store-project.yaml", "profile": catalog_model["operationsProjects"]["platform"]["profile"],
    }
    catalog_model["deployments"]["records-store"]["operationsContext"] = store_context
    store_project = yaml.safe_load((checkout / "ops/project.yaml").read_text())
    store_project["stages"] = {"test": {"environment": "ops/store-test.yaml"}}
    with replace(catalog, catalog_model), replace("ops/store-project.yaml", store_project), replace("ops/store-test.yaml", {}):
        invoke("resolve-member-renderer", "resolve", "--release", "records")
        reject("member-renderer", 9, b"RENDERING", b"member='records-store'", b"renderer phase=SCRIPT", b"entry=0")
    with replace(store_path, dict(store_model, version="0.1.0-SNAPSHOT")):
        reject("member-reserved-version", 5, b"records-store", b"workloads/store/application.yaml#/version")

    # A backup is a deliberate recovery stop even when all Packages are admitted.
    backup = test_target.with_name(".test.schelm-backup")
    staging = test_target.with_name(".test.schelm-staging")
    shutil.copytree(test_target, backup)
    staging.mkdir()
    (staging / "stale").write_bytes(b"unfinished")
    with replace(store_path, "application: ["):
        reject("output-preparation", 11, b"OUTPUT_PREPARATION")
    assert not staging.exists() and records_tree(backup) == stage_files["test"]
    shutil.rmtree(backup)

    # Invalid Models make an accidental attempt to render observable. Restore each pin
    # before touching the next one so each failure exercises the real admission order.
    application_pin = checkout / "locks/prod/releases/records.lock"
    operator_pin = checkout / "locks/prod/operations/platform.lock"
    with replace(api_path, "application: ["):
        for role, pin, field, message in (
                ("operations", operator_pin, "operations.sha256=", b"Missing required Operations lock"),
                ("application", application_pin, "members.records-store.sha256=", b"Missing required release lock")):
            original = pin.read_bytes()
            pin.unlink()
            try:
                finding = reject(f"missing-{role}-pin", 6, message, stage="prod")
                assert b"APPLICATION_MODEL" not in finding
            finally:
                pin.write_bytes(original)
            lines = pin.read_text().splitlines()
            index, = (i for i, line in enumerate(lines) if line.startswith(field))
            lines[index] = field + "0" * 64
            with replace(pin, "\n".join(lines) + "\n"):
                finding = reject(f"stale-{role}-pin", 6, b"Missing locally resolved Package archive", stage="prod")
                assert b"APPLICATION_MODEL" not in finding

        cached_store = checkout / ".schelm/packages" / sha256(store.read_bytes()) / "product.zip"
        held = cached_store.with_name("records-store-held.zip")
        cached_store.rename(held)
        try:
            finding = reject("late-inadmissible-sibling", 6, b"records-store",
                             b"Missing locally resolved Package archive", stage="prod")
            assert b"APPLICATION_MODEL" not in finding
        finally:
            held.rename(cached_store)

    # Both catalog keys are valid. Rename only the deployment key in each
    # candidate and resolve normally. The second candidate starts with a
    # descriptor-only Package variant in its own cold cache.
    alias = "Records-Store"
    for bundle in ("application.yaml", "store.yaml"):
        case = checkout.with_name(f"records-alias-{bundle}")
        shutil.copytree(checkout, case, ignore=shutil.ignore_patterns(".schelm", "locks", "schemas"))
        case_selection = case / release_file.relative_to(checkout)
        changed = yaml.safe_load(case_selection.read_text())
        case_target = case / test_target.relative_to(checkout)
        previous = stage_files["test"]
        if bundle != "application.yaml":
            alternate = case / "packages/store-alternate-bundle.zip"
            with zipfile.ZipFile(store) as original, zipfile.ZipFile(alternate, "w") as derived:
                for entry in original.infolist():
                    content = original.read(entry)
                    if entry.filename == "package.yaml":
                        descriptor = yaml.safe_load(content)
                        descriptor["renderer"]["script"]["bundle"] = bundle
                        content = yaml.safe_dump(descriptor).encode()
                    derived.writestr(entry, content)
            changed["members"]["records-store"] = {"id": "records-store", "location": f"packages/{alternate.name}"}
            case_selection.write_text(yaml.safe_dump(changed))
            invoke("resolve-alternate-bundle", "resolve", "--release", "records", root=case)
            assert not invoke("publish-alternate-bundle", *render, root=case).stdout
            _, previous = records_manifests(case_target, "test", fallback, store_bundle=bundle)
        changed["members"][alias] = changed["members"].pop("records-api")
        case_selection.write_text(yaml.safe_dump(changed))
        for path in (catalog, api_descriptor):
            destination = case / path.relative_to(checkout)
            destination.write_text(destination.read_text().replace("records-api", alias))
        assert not invoke(f"resolve-aliased-{bundle}", "resolve", "--release", "records", root=case).stdout
        finding = invoke(f"aliased-{bundle}", *render, status=10, root=case)
        assert not finding.stdout and b"RELEASE_ROOT_CONFLICT" in finding.stderr
        assert b"DUPLICATE_RESOURCE" not in finding.stderr and b"Published " not in finding.stderr
        assert_records_locations(finding.stderr, (f"{alias}/application.yaml", f"records-store/{bundle}"), documents=False)
        assert records_tree(case_target) == previous


def qualify_release_authoring(run, work, repository, java_home, archive_jar, direct_jar, thin_launcher):
    checkout = work / "records"
    shutil.copytree(ROOT / "modules/cli/fixtures/records", checkout)
    version = "0.1.0-SNAPSHOT"
    release_file = "releases/records.yaml"

    def write(path, document):
        target = checkout / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(document if isinstance(document, str) else yaml.safe_dump(document))

    def invoke(label, *args, stage="test", status=0, options=None, root=checkout, command=None):
        return run(f"records-{label}", *args, "--checkout", root, "-s", stage,
                   status=status, options=options, command=command)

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

    # Exercise a named Operations Profile independently of the Stage and context IDs.
    profile = "records-platform"
    catalog = read("schelm-repo.yaml")
    catalog["operationsProjects"]["platform"]["profile"] = profile
    write("schelm-repo.yaml", catalog)
    project = read("ops/project.yaml")
    project["profiles"][profile] = project["profiles"].pop("default")
    write("ops/project.yaml", project)

    api, store, operator = map(package, ("records-api-package", "records-store-package", "ops-package"))
    api_product, api_schemas = records_product(api, "application")
    store_product, store_schemas = records_product(store, "application")
    operator_product, operator_schemas = records_product(operator, "environment")
    products = {product["id"]: product for product in (api_product, store_product, operator_product)}
    assert api_product["definingJar"] != store_product["definingJar"]
    selection = read(release_file)
    members = selection["members"]
    api_member, store_member, preview_member = "records-api", "records-store", "records-preview"
    api_descriptor = "workloads/api/deployment.yaml"
    fallback = read(api_descriptor)["render"]["defaultNamespace"]
    assert fallback == read("workloads/store/deployment.yaml")["render"]["defaultNamespace"] == "records"
    preview_descriptor = "workloads/preview/deployment.yaml"
    service = read(model("api"))
    service_bytes = (checkout / model("api")).read_bytes()
    store_model_bytes = (checkout / model("store")).read_bytes()
    preview_model = read(model("preview"))
    write(model("store"), "unsupported: [unopened sibling model")

    help_text = b" ".join(run("records-schemas-help", "schemas", "--help").stdout.split())
    assert b"Run resolve --release first" in help_text and b"choose that member with --deployment" in help_text
    assert b"-s, --stage=<stage>" in help_text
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
    assert report["schemaVersion"] == 1
    assert report["scope"]["operationsContext"] == "platform"
    assert report["scope"]["operationsProfile"] == profile
    assert report["scope"]["release"]["selectedMember"] == api_member
    assert report["scope"]["release"]["admittedMembers"] == [api_member, store_member]
    assert report["scope"]["release"]["selection"] == release_file
    assert report["scope"]["release"]["versionPointer"] == "/version"
    assert report["scope"]["application"]["archiveSha256"] == sha256(api.read_bytes())
    assert report["scope"]["operations"]["archiveSha256"] == sha256(operator.read_bytes())
    for role in ("application", "operations"):
        assert report["scope"][role]["proof"] == {"source": "verified-local-selection", "lockPath": None}
    write(model("api"), dict(service, version=version))
    bad = invoke("authored-version", "ops", "inspect", "--deployment", api_member, "--format", "json", status=5)
    assert not bad.stdout and (model("api") + "#/version").encode() in bad.stderr
    (checkout / model("api")).write_bytes(service_bytes)
    (checkout / model("store")).write_bytes(store_model_bytes)

    def inspect_member(member, stage, proof_source):
        scope = json.loads(invoke(f"{stage}-proof-{member}", "ops", "inspect", "--deployment", member,
                                  "--format", "json", stage=stage).stdout)["scope"]
        assert scope["release"] == dict(report["scope"]["release"], selectedMember=member)
        pairs = {}
        for role, product, lock in (
                ("application", products[member], "releases/records.lock"),
                ("operations", operator_product, "operations/platform.lock")):
            fields = ("id", "version", "archiveSha256", "descriptorSha256")
            pair = scope[role]
            assert {field: pair[field] for field in fields} == {field: product[field] for field in fields}
            assert pair["proof"] == {
                "source": proof_source, "lockPath": f"locks/prod/{lock}" if stage == "prod" else None}
            pairs[role] = {field: pair[field] for field in (*fields, "proof")}
        return pairs

    proofs = {"test": {member: inspect_member(member, "test", "verified-local-selection") for member in members}}
    render = ("render", "--release", "records")
    test_target = checkout / "published/releases/records/test"
    prod_target = test_target.with_name("prod")

    def publish(stage, label, reader, command=None):
        trace = work / f"records-{label}.classes"
        java_option = f'-Xlog:class+load=info:file={trace}'
        if command is None or len(command) == 1:
            options = {"SCHELM_OPTS": f'"{java_option}"'}
        else:
            options = None
            command = [command[0], java_option, *command[1:]]
        result = invoke(label, *render, stage=stage, options=options, command=command)
        assert not result.stdout
        assert f"Rendering release 'records', stage '{stage}'".encode() in result.stderr
        assert f"Published 2 artifacts for release 'records', stage '{stage}' to".encode() in result.stderr
        assert str(checkout / f"published/releases/records/{stage}").encode() in result.stderr
        return verify_records_classes(trace, products.values(), reader)

    class_sources = {"archiveTest": publish("test", "publish-test", archive_jar)}
    test_targets, test_files = records_manifests(test_target, "test", fallback)
    quiet = invoke("publish-explicit-quiet", "-q", *render, "-o", "records/published/releases/records/test")
    assert not quiet.stdout and not quiet.stderr
    assert records_tree(test_target) == test_files
    assert not invoke("directory-only", *render, "-o", "-", status=3).stdout

    # Resolve the same finished bytes through file and Maven shortcuts on a cold Prod candidate.
    shutil.rmtree(checkout / ".schelm")
    maven_selection = dict(selection, repository=repository.as_uri() + "/", members={
        api_member: dict(members[api_member], location=api.as_uri()),
        store_member: {"id": store_member, "module": "io.schelm:records-store-package"}})
    write(release_file, maven_selection)
    release = ("resolve", "--release", "records", "--write-lock")
    missing = invoke("prod-missing-operator", *release, stage="prod", status=6)
    assert b"Missing required Operations lock" in missing.stderr
    invoke("prod-operator", "resolve", "--operations", "platform", "--write-lock", stage="prod")
    invoke("prod-release", *release, stage="prod")
    verify_pin(checkout / "locks/prod/operations/platform.lock", scope="operations",
               stage="prod", target="platform", **{"operations.profile": profile,
                                                    "operations.sha256": operator_product["archiveSha256"]})
    verify_pin(checkout / "locks/prod/releases/records.lock", scope="release", stage="prod", target="records")
    invoke("test-replay-maven-selection", "resolve", "--release", "records")
    proofs["prod"] = {member: inspect_member(member, "prod", "verified-lock") for member in members}
    class_sources["archiveProd"] = publish("prod", "publish-prod", archive_jar)
    prod_targets, prod_files = records_manifests(prod_target, "prod", fallback)
    assert records_tree(test_target) == test_files
    class_sources["directShadow"] = publish("prod", "direct-shadow-prod", direct_jar,
                                             [java_home / "bin/java", "-jar", direct_jar])
    assert records_tree(prod_target) == prod_files
    if thin_launcher:
        thin_jar, = thin_launcher.parent.parent.joinpath("lib").glob("schelm-cli-[0-9]*.jar")
        class_sources["installedThin"] = publish("prod", "installed-thin-prod", thin_jar, [thin_launcher])
        assert records_tree(prod_target) == prod_files
    invoke("prod-schemas", "schemas", "--deployment", api_member, stage="prod")
    invoke("store-schemas", "schemas", "--deployment", store_member, stage="prod")
    invoke("preview-resolve", "resolve", "--deployment", preview_member, "--write-lock")
    verify_pin(checkout / f"locks/test/deployments/{preview_member}.lock", scope="application",
               stage="test", target=preview_member, **{"application.sha256": api_product["archiveSha256"]})
    invoke("preview-schemas", "schemas", "--deployment", preview_member)
    preview_render = invoke("preview-render", "render", "--deployment", preview_member)
    preview, = yaml.safe_load_all(preview_render.stdout)
    assert preview["metadata"]["name"] == preview_member and preview["data"] == {
        "applicationVersion": version, "connectorVersion": "3.2.0", "zone": "records-test"}
    assert_records_ownership(preview, preview_member, api_member, version, "test")
    write("schelm-repo.yaml", dict(catalog, activeStage="test"))
    try:
        agreed = run("records-preview-stage-agreement", "render", "--checkout", checkout,
                     "--deployment", preview_member, "--stage", "test", "-st")
        assert agreed.stdout == preview_render.stdout
        conflict = invoke("preview-stage-conflict", "render", "--deployment", preview_member, stage="prod", status=3)
        assert not conflict.stdout and b"conflicts with activeStage" in conflict.stderr
    finally:
        write("schelm-repo.yaml", catalog)
    assert records_tree(test_target) == test_files and records_tree(prod_target) == prod_files
    managed = checkout / "schemas/prod/deployments" / api_member
    independent = checkout / "schemas/test/deployments" / preview_member
    grouped_files = yaml.safe_load((managed / "associations.yaml").read_text())["files"]
    preview_files = yaml.safe_load((independent / "associations.yaml").read_text())["files"]
    assert model("store") not in grouped_files
    assert release_file not in preview_files
    configuration_schemas = qualify_checkout_schemas(
        archive_jar, checkout, managed, independent, grouped_files, preview_files, api_descriptor,
        preview_descriptor, release_file, selection, maven_selection, store_member,
    )
    view, original = grouped_files[model("api")], preview_files[model("preview")]
    assert view.endswith(".authored-input.schema.json") and view != original
    schemas = {}
    for member, directory, originals in (
            (api_member, managed, api_schemas), (store_member, managed.with_name(store_member), store_schemas),
            (preview_member, independent, api_schemas)):
        schemas[member] = {}
        for name, original_bytes in (originals | operator_schemas).items():
            assert (directory / name).read_bytes() == original_bytes
            schemas[member][name] = sha256(original_bytes)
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
    qualify_records_failures(invoke, checkout, {"test": test_files, "prod": prod_files}, store, fallback)
    assert all(sha256(path.read_bytes()) == products[name]["archiveSha256"] for name, path in (
        (api_member, api), (store_member, store), ("reference-ops", operator)))
    shutil.rmtree(checkout / ".schelm")
    write(release_file, dict(selection, members=members | {
        store_member: dict(members[store_member], location="packages/missing.zip")}))
    reviewed = {path: sha256(path.read_bytes()) for path in managed.iterdir()}
    assert not invoke("late-missing-member", *release, stage="prod", status=4).stdout
    assert not invoke("blocked-member-schemas", "schemas", "--deployment", api_member, stage="prod", status=6).stdout
    assert all(sha256(path.read_bytes()) == digest for path, digest in reviewed.items())
    assert all(sha256((checkout / path).read_bytes()) == digest for path, digest in pins.items())
    return {"serviceAssociation": view, "originalSchemas": {name: sha256(value) for name, value in api_schemas.items()},
            "owningSchemas": schemas, "configurationSchemas": configuration_schemas,
            "pins": {str(path): digest for path, digest in pins.items()},
            "archiveSha256": {name: product["archiveSha256"] for name, product in products.items()},
            "packages": products, "stageProofs": proofs, "classSources": class_sources,
            "published": {
                stage: {path: {"identity": targets[path], "sha256": sha256(content)} for path, content in files.items()}
                for stage, targets, files in (("test", test_targets, test_files), ("prod", prod_targets, prod_files))
            }}


def qualify_release_eligibility(run, work, repository, java_home, archive_jar):
    checkout = work / "prod-looking-export"
    shutil.copytree(ROOT / "modules/cli/fixtures/records", checkout)
    version = "0.1.0-SNAPSHOT"
    mock = "records-mock"
    base = ["records-api", "records-store"]
    full = [*base, mock]

    def read(path):
        return yaml.safe_load((checkout / path).read_text())

    def write(path, document):
        (checkout / path).write_text(yaml.safe_dump(document, sort_keys=False))

    def invoke(label, *args, stage, status=0, options=None):
        return run(f"eligibility-{label}", *args, "--checkout", checkout, "-s", stage, status=status, options=options)

    def package(name):
        artifact = f"{name}-package"
        return repository / f"io/schelm/{artifact}/{version}/{artifact}-{version}.zip"

    def inspect(stage):
        result = invoke(f"{stage}-inspect", "ops", "inspect", "--deployment", "records-api", "--format", "json", stage=stage)
        return json.loads(result.stdout)["scope"]["release"]["admittedMembers"]

    def render(stage, label, expected):
        result = invoke(label, "render", "--release", "records", stage=stage)
        assert not result.stdout
        files = records_tree(output / stage)
        assert set(files) == {f"{member}/application.yaml" for member in expected}
        for member in expected:
            config = yaml.safe_load(files[f"{member}/application.yaml"])
            assert_records_ownership(config, member, member, version, stage)
            assert config["data"]["zone"] == f"records-{stage}"
        return files

    catalog = read("schelm-repo.yaml")
    catalog["stages"].pop("test")
    catalog["deployments"][mock] = {"descriptor": "workloads/mock/deployment.yaml",
                                    "operationsContext": "platform", "eligibleStages": ["dev", "int"]}
    catalog["releases"]["records"]["members"] = full
    project = read("ops/project.yaml")
    project["stages"].pop("test")
    for stage in ("dev", "int", "approval"):
        catalog["stages"][stage] = {"production": False}
        project["stages"][stage] = {"environment": f"ops/{stage}.yaml"}
        write(f"ops/{stage}.yaml", {"platform": {"zone": f"records-{stage}"}})
    write("ops/project.yaml", project)
    write("schelm-repo.yaml", catalog)

    (checkout / "packages").mkdir()
    for name in (*base, "ops"):
        shutil.copyfile(package(name), checkout / "packages" / package(name).name)
    products = [records_product(package(name), "application")[0] for name in full]
    operator, operator_schemas = records_product(package("ops"), "environment")
    mock_product, mock_schemas = records_product(package(mock), "application")
    mock_digest = mock_product["archiveSha256"]
    selection_file = "releases/records.yaml"
    selection = read(selection_file)
    mock_model = checkout / "workloads/mock/application.yaml"
    mock_model_bytes = mock_model.read_bytes()
    output = checkout / "published/releases/records"
    resolve = ("resolve", "--release", "records", "--write-lock")
    schema = ("schemas", "--deployment", "records-api")
    release_lock = checkout / "locks/int/releases/records.lock"

    # The peer requires exactly one authenticated request, made by Int. Prod runs first with a cold cache.
    with https_repository(checkout, java_home, package(mock)) as (scope, truststore):
        selection["members"][mock] = {"id": mock, "location": scope + package(mock).name}
        write(selection_file, selection)
        mock_model.write_text("invalid: [unopened excluded Model")
        trace = work / "eligibility-prod.classes"
        invoke("prod-ops", "resolve", "--operations", "platform", "--write-lock", stage="prod")
        invoke("prod-resolve", *resolve, stage="prod")
        assert inspect("prod") == base
        invoke("prod-schema", *schema, stage="prod")
        invoke("prod-render", "render", "--release", "records", stage="prod",
               options={"SCHELM_OPTS": f'"-Xlog:class+load=info:file={trace}"'})
        prod_classes = verify_records_classes(trace, [*products[:2], operator], archive_jar)
        prod = records_tree(output / "prod")
        prod_pin = checkout / "locks/prod/releases/records.lock"
        prod_pin_bytes = prod_pin.read_bytes()
        assert set(prod) == {f"{name}/application.yaml" for name in base}
        assert mock.encode() not in prod_pin_bytes
        cache = checkout / ".schelm/packages"
        assert {path.name for path in cache.iterdir()} == {
            product["archiveSha256"] for product in [*products[:2], operator]}
        index = checkout / ".schelm/resolutions.properties"
        assert not index.exists() or mock_digest not in index.read_text()
        prod_schemas = checkout / "schemas/prod/deployments"
        assert {path.name for path in prod_schemas.iterdir()} == {"records-api"}
        assert mock.encode() not in (prod_schemas / "records-api/associations.yaml").read_bytes()
        denied = invoke("prod-excluded-mock", "schemas", "--deployment", mock, stage="prod", status=3)
        assert b"is excluded" in denied.stderr

        mock_model.write_bytes(mock_model_bytes)
        invoke("int-resolve", *resolve, "--repository-auth-scope", scope,
               "--repository-username-env", "ARCHIVE_USER", "--repository-password-env", "ARCHIVE_PASSWORD", stage="int", options={
            "ARCHIVE_USER": "archive-fixture", "ARCHIVE_PASSWORD": "archive-fixture-pass",
            "SCHELM_OPTS": f'-Djavax.net.ssl.trustStore="{truststore}" -Djavax.net.ssl.trustStorePassword=changeit',
        })

    before = inspect("int")
    assert before == sorted(full)
    prior = render("int", "int-render", full)
    previous_pin = release_lock.read_bytes()
    assert mock_digest.encode() in previous_pin
    invoke("int-api-schema", *schema, stage="int")
    invoke("int-mock-schema", "schemas", "--deployment", mock, stage="int")
    for name, original in (mock_schemas | operator_schemas).items():
        assert (checkout / "schemas/int/deployments" / mock / name).read_bytes() == original
    api_schemas = checkout / "schemas/int/deployments/records-api"
    reviewed_schemas = records_tree(api_schemas)
    cached = checkout / ".schelm/packages" / mock_digest / "product.zip"
    held = cached.with_name("held.zip")
    cached.rename(held)
    try:
        for label, args in (("schema", schema), ("inspect", ("ops", "inspect", "--deployment", "records-api"))):
            rejected = invoke(f"int-missing-sibling-{label}", *args, stage="int", status=6)
            assert not rejected.stdout and mock.encode() in rejected.stderr
        assert records_tree(api_schemas) == reviewed_schemas
    finally:
        held.rename(cached)

    shutil.copyfile(package(mock), checkout / "packages" / package(mock).name)
    selection["members"][mock]["location"] = f"packages/{package(mock).name}"
    write(selection_file, selection)
    invoke("dev-resolve", *resolve, stage="dev")
    dev = render("dev", "dev-render", full)
    invoke("approval-resolve", *resolve, stage="approval")
    approval = render("approval", "approval-render", base)

    catalog["deployments"][mock]["eligibleStages"] = ["dev"]
    write("schelm-repo.yaml", catalog)
    stale = invoke("int-stale-pin", "render", "--release", "records", stage="int", status=6)
    assert b"expected [records-api, records-store]" in stale.stderr
    store = selection["members"]["records-store"]
    store_location = store["location"]
    store["location"] = "packages/missing.zip"
    write(selection_file, selection)
    missing = invoke("int-missing-eligible", *resolve, stage="int", status=4)
    assert b"records-store" in missing.stderr
    assert release_lock.read_bytes() == previous_pin and records_tree(output / "int") == prior

    store["location"] = store_location
    write(selection_file, selection)
    invoke("int-repin", *resolve, stage="int")
    repin = release_lock.read_bytes()
    assert repin == b"".join(line for line in previous_pin.splitlines(keepends=True) if not line.startswith(b"members.records-mock."))
    store_model = "workloads/store/application.yaml"
    original = read(store_model)
    write(store_model, dict(original, serviceName="records-api"))
    failed = invoke("int-failed-render", "render", "--release", "records", stage="int", status=10)
    assert b"DUPLICATE_RESOURCE" in failed.stderr
    assert records_tree(output / "int") == prior and release_lock.read_bytes() == repin
    write(store_model, original)
    narrowed = render("int", "int-replace", base)
    assert narrowed == {path: value for path, value in prior.items() if not path.startswith(f"{mock}/")}
    assert records_tree(output / "dev") == dev and records_tree(output / "prod") == prod
    assert records_tree(output / "approval") == approval and prod_pin.read_bytes() == prod_pin_bytes
    after = inspect("int")
    assert after == base
    return {"prodMembers": base, "intMembersBefore": before, "intMembersAfter": after,
            "mockArchiveSha256": mock_digest, "prodClassSources": prod_classes,
            "intPinBefore": sha256(previous_pin), "intPinAfter": sha256(repin)}


def qualify(archive, jar, repository, output, thin_launcher=None):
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

    def run(label, *args, status=0, options=None, command=None):
        result = subprocess.run([*(command or [entry]), *args], cwd=work, env=env | (options or {}),
                                capture_output=True, timeout=60)
        (work / f"{label}.stdout").write_bytes(result.stdout)
        (work / f"{label}.stderr").write_bytes(result.stderr)
        assert result.returncode == status, (label, result.returncode, result.stderr.decode(errors="replace"))
        print(f"{label}: {result.returncode}", flush=True)
        return result

    help_result = run("help", "--help")
    assert b"Usage: schelm" in help_result.stdout and not help_result.stderr
    render_help = run("render-stage-help", "render", "--help").stdout
    assert b"-s, --stage=<stage>" in render_help and b"-st, --stacktrace" in render_help
    promote_help = run("promote-help", "promote", "--help").stdout
    assert b"--to-version" in promote_help and b"--stage" not in promote_help
    promotion = ("promote", "missing.zip", "--to-version", "1.0.0", "-o", "promoted.zip")
    missing = run("promote-missing-source", *promotion, status=4)
    assert not missing.stdout and b"Cannot read promotion source" in missing.stderr
    for selector in ("-s", "--stage"):
        invalid = run(f"promote-stage-{selector.lstrip('-')}", *promotion, selector, "dev", status=2)
        assert not invalid.stdout and b"Invalid command arguments" in invalid.stderr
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
    render = ("render", "-s", "test", "--", relative)
    assert not run("cold-render", *render, status=6).stdout
    config = checkout / "schelm.yaml"
    application = next((checkout / "packages").glob("order-package-*.zip"))
    with https_repository(work, java_home, application) as (scope, truststore):
        config.write_text(config.read_text().replace(f"packages/{application.name}", scope + application.name))
        resolved = run("cold-resolve", "resolve", "-s", "test", "--repository-auth-scope", scope,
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
    assert not run("directory-render", "render", "-s", "test", "-o", target, "--", relative).stdout
    destination = work / target
    published = {p.relative_to(destination): p.read_bytes() for p in destination.rglob("*") if p.is_file()}
    assert any(path.suffix == ".yaml" for path in published)

    application_model = checkout / "models/application.acme-order-application.yaml"
    original_model = application_model.read_bytes()
    invalid_model = yaml.safe_load(original_model)
    invalid_model["messaging"] = {"resultTopic": {"pattern": "PREFIX"}}
    try:
        application_model.write_text(yaml.safe_dump(invalid_model))
        invalid = run("invalid-topic-provisioning", "render", "-s", "test", "-o", target, "--", relative, status=5)
        assert not invalid.stdout
        assert b"Cannot complete APPLICATION_MODEL" in invalid.stderr
        assert b"resultTopic" in invalid.stderr and b"ERROR: validation finding" in invalid.stderr
        assert {p.relative_to(destination): p.read_bytes() for p in destination.rglob("*") if p.is_file()} == published
    finally:
        application_model.write_bytes(original_model)

    assert not run("offline-schemas", "schemas", "-s", "test", "--", relative).stdout
    assert (checkout / "schemas/test/deployments/acme-order" / schema_name).read_bytes() == application_schema
    assert index.read_bytes() == evidence and not (checkout / "locks").exists()
    assert not run("cooperative-cancellation", *render, status=12,
                   options={"SCHELM_TEST_CANCEL": "true"}).stdout
    for sig in (signal.SIGINT, signal.SIGTERM):
        wait_for_signal(entry, render, work, env, sig)
    databases = qualify_yaml_databases(run, work, repository)
    release_authoring = qualify_release_authoring(run, work, repository, java_home, installation / JAR, jar, thin_launcher)
    release_eligibility = qualify_release_eligibility(run, work, repository, java_home, installation / JAR)
    evidence = {
        "databasePublications": databases,
        "releaseAuthoring": release_authoring,
        "releaseEligibility": release_eligibility,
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
    parser.add_argument("--thin-launcher", type=lambda value: Path(value).resolve())
    args = parser.parse_args()
    qualify(args.archive, args.jar, args.repository, args.output, args.thin_launcher)
