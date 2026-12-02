"""Summarize the JUnit reports from a completed clean qualification."""
from collections import Counter
import hashlib
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


root = Path(__file__).resolve().parents[1]
manifests = Path(sys.argv[2]).resolve()
cases = []
counts = Counter()
suites = []
directories = set(Path(sys.argv[1]).read_text().splitlines())
reports = (report for directory in directories for report in Path(directory).glob("TEST-*.xml"))
for report in reports:
    suite = ET.parse(report).getroot()
    tests = suite.findall("testcase")
    path = (report.relative_to(root) if report.is_relative_to(root)
            else Path("manifests") / report.relative_to(manifests))
    if path.parts[:2] == ("modules", "cli"):
        counts["cli"] += len(tests)
    for test in tests:
        # Spock includes Groovy's generated closure object address in some row names.
        name = re.sub(r"(_closure\d+)@[0-9a-fA-F]+", r"\1@<instance>", test.attrib["name"])
        cases.append((str(path), name))
        for detail in test:
            if detail.tag in ("failure", "skipped", "error"):
                counts[detail.tag] += 1
    suites.append((float(suite.attrib["time"]), suite.attrib["name"], len(tests)))

digest = hashlib.sha256()
for path, name in sorted(cases):
    digest.update((path + "\0" + name + "\0").encode())
print(f"JUnit cases={len(cases)} cli={counts['cli']} failed={counts['failure']} "
      f"errors={counts['error']} skipped={counts['skipped']} names-sha256={digest.hexdigest()}")
for seconds, name, size in sorted(suites, reverse=True)[:8]:
    print(f"JUnit suite {name}: {size} cases in {seconds:.3f} s")
