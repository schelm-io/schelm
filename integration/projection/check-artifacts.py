# SPDX-License-Identifier: Apache-2.0
"""Check the exact finished generic modules and independent fixture archives."""

import hashlib
import json
import os
from pathlib import Path
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


probe = Path(__file__).resolve().parent
engine = probe.parent.parent
maven = Path(sys.argv[1]) / "io/schelm"
version = os.environ["ORG_GRADLE_PROJECT_schelmEngineVersion"]
fixture_version = "0.1.0-SNAPSHOT"
runtime = "schelm-projection-runtime"
compiler = "schelm-projection-compiler"
child = "projection-test-child"
consumer = probe / "consumer/build/libs"
groovy = ("org.apache.groovy", "groovy")
cast = ("com.blackbuild.klum.cast", "klum-cast-compile")
projection_runtime = ("io.schelm", runtime)
ns = {"m": "http://maven.apache.org/POM/4.0.0"}


def artifact(module, extension):
    selected = fixture_version if module == child else version
    return maven / module / selected / f"{module}-{selected}{extension}"


def check_dependencies(module, api, implementation):
    pom = ET.parse(artifact(module, ".pom"))
    dependencies = {
        (entry.findtext("m:groupId", namespaces=ns), entry.findtext("m:artifactId", namespaces=ns)):
        entry.findtext("m:scope", namespaces=ns)
        for entry in pom.findall("m:dependencies/m:dependency", ns)
    }
    assert dependencies == {**dict.fromkeys(api, "compile"), **dict.fromkeys(implementation, "runtime")}, (
        module, dependencies
    )

    metadata = json.loads(artifact(module, ".module").read_text())
    variants = {entry["name"]: entry for entry in metadata["variants"]}
    for variant, expected in (("apiElements", api), ("runtimeElements", api | implementation)):
        actual = {
            (dependency["group"], dependency["module"])
            for dependency in variants[variant].get("dependencies", [])
        }
        assert actual == expected, (module, variant, actual)


def check_archive(path, member, wrap=False):
    with ZipFile(path) as jar:
        assert member in jar.namelist(), (path, member)
        assert jar.read("META-INF/LICENSE") == (engine / "LICENSE").read_bytes(), path
        assert not any(name.startswith(("com/blackbuild/klum/wrap/", "com/blackbuild/klum/cast/"))
                       for name in jar.namelist()), path
        if not wrap:
            assert not any("/compiler/" in name for name in jar.namelist()), path
            assert "META-INF/LICENSE-KLUM-WRAP" not in jar.namelist(), path
        else:
            assert jar.read("META-INF/LICENSE-KLUM-WRAP") == (notices / "LICENSE").read_bytes(), path
            assert jar.read("META-INF/KLUM-WRAP-PROVENANCE.md") == (
                notices / "PROVENANCE.md"
            ).read_bytes(), path
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path)


notices = engine / "modules/projection-compiler/third-party/klum-wrap"
check_dependencies(runtime, {groovy}, set())
check_dependencies(compiler, {cast}, {projection_runtime})
check_dependencies(child, set(), {groovy, projection_runtime})
check_archive(artifact(runtime, ".jar"), "io/schelm/projection/CanvasConstructor.class")
check_archive(artifact(runtime, "-sources.jar"), "io/schelm/projection/CanvasConstructor.java")
check_archive(artifact(compiler, ".jar"), "io/schelm/projection/compiler/WrapDelegateAdapter.class", wrap=True)
check_archive(artifact(compiler, "-sources.jar"), "io/schelm/projection/compiler/WrapDelegateAdapter.java", wrap=True)
check_archive(artifact(child, ".jar"), "childmodel/PublishedTopic.class")
check_archive(consumer / f"projection-test-consumer-{fixture_version}.jar", "example/WrapRegression.class", wrap=True)
check_archive(consumer / f"projection-test-consumer-{fixture_version}-sources.jar", "example/WrapRegression.groovy", wrap=True)

runtime_jar = artifact(runtime, ".jar")
with ZipFile(runtime_jar) as jar:
    for annotation in ("Role", "Role$Type", "Contribute"):
        assert f"io/schelm/projection/{annotation}.class" in jar.namelist(), annotation
    for annotation in ("Local", "HookSlot", "Initialize"):
        assert f"io/schelm/projection/{annotation}.class" not in jar.namelist(), annotation
