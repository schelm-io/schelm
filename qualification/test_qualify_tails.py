"""Regression controls for the qualification supervisor, using only small child processes."""

import asyncio
import contextlib
import importlib.util
import io
import json
import os
import select
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location('qualify_tails', Path(__file__).with_name('qualify-tails.py'))
SUPERVISOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(SUPERVISOR)


def python(code, *arguments):
    return [sys.executable, '-u', '-c', code, *map(str, arguments)]


def run(evidence, operations, external):
    return asyncio.run(SUPERVISOR.run_tails(evidence, [
        ('independentOperations', operations, None),
        ('externalProducers', external, None),
    ], sequential=False, copy_elapsed=0))


def read_outcome(evidence):
    return json.loads((evidence / 'qualification-tails.json').read_text())


def interrupt_fixture(evidence, mode):
    child = python("""
import os
import signal
import sys
import time
from pathlib import Path

signal.signal(signal.SIGTERM, signal.SIG_IGN)
Path(sys.argv[1]).write_text(str(os.getpgrp()))
with open(sys.argv[2], 'wb', buffering=0) as witness:
    witness.write(b'R')
    time.sleep(20)
""", evidence / 'group', evidence / 'witness')
    if mode == 'descendant':
        # The group leader can exit while its child has a separate output stream.
        child = python("""
import subprocess
import sys

subprocess.call(sys.argv[1:], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
""", *child)
    peer = python("""
import os
import sys
import time
from pathlib import Path

Path(sys.argv[1]).write_text(str(os.getpgrp()))
time.sleep(20)
""", evidence / 'peer-group')
    successor = ('must-skip.log', python('raise AssertionError("cancelled lane continued")'))
    return run(evidence, [('operations.log', child), successor], [('external.log', peer)])


class QualificationTailTest(unittest.TestCase):
    def test_join_keeps_each_status_and_log_and_stops_only_the_failing_chain(self):
        for operations_status, external_status in ((0, 0), (17, 0), (0, 21)):
            with self.subTest(operations=operations_status, external=external_status):
                with tempfile.TemporaryDirectory() as temporary:
                    evidence = Path(temporary)
                    operations = [
                        ('operations.log', python(f'print("archive first"); raise SystemExit({operations_status})')),
                        ('operations-next.log', python('import time; time.sleep(0.15); print("archive completed")')),
                    ]
                    external = [
                        ('external.log', python(f'print("producer first"); raise SystemExit({external_status})')),
                        ('external-next.log', python('import time; time.sleep(0.15); print("producer completed")')),
                    ]
                    with io.TextIOWrapper(io.BytesIO()) as console, contextlib.redirect_stdout(console):
                        status = run(evidence, operations, external)
                    self.assertEqual(status, operations_status or external_status)
                    outcome = read_outcome(evidence)
                    self.assertEqual(outcome['lanes']['independentOperations']['status'], operations_status)
                    self.assertEqual(outcome['lanes']['externalProducers']['status'], external_status)
                    self.assertEqual((evidence / 'operations.log').read_text(), 'archive first\n')
                    self.assertEqual((evidence / 'external.log').read_text(), 'producer first\n')
                    for log, failure, expected in (
                        ('operations-next.log', operations_status, 'archive completed\n'),
                        ('external-next.log', external_status, 'producer completed\n'),
                    ):
                        if failure:
                            self.assertFalse((evidence / log).exists())
                        else:
                            self.assertEqual((evidence / log).read_text(), expected)

    def test_term_cleans_up_ignoring_group_leaders_and_detached_log_descendants(self):
        for mode, expected_status in (('leader', -signal.SIGKILL), ('descendant', -signal.SIGTERM)):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as temporary:
                evidence = Path(temporary)
                witness = evidence / 'witness'
                os.mkfifo(witness, mode=0o600)
                reader = os.open(witness, os.O_RDONLY | os.O_NONBLOCK)
                try:
                    self.check_interrupted_group(evidence, reader, mode, expected_status)
                finally:
                    os.close(reader)

    def check_interrupted_group(self, evidence, reader, mode, expected_status):
        process = subprocess.Popen(
            [sys.executable, __file__, '--interrupt-fixture', evidence, mode],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
        )
        group = evidence / 'group'
        peer_group = evidence / 'peer-group'
        try:
            self.assertTrue(select.select([reader], [], [], 10)[0], 'ignoring subprocess did not start')
            self.assertEqual(os.read(reader, 1), b'R')
            # The archive fixture has initialized, and the peer writes this before
            # sleeping. Wait for it before signalling the supervisor.
            deadline = time.monotonic() + 5
            while not peer_group.exists() and time.monotonic() < deadline:
                time.sleep(0.02)
            self.assertTrue(peer_group.exists(), 'peer subprocess did not start')
            process.send_signal(signal.SIGTERM)
            stdout, _ = process.communicate(timeout=10)
            self.assertEqual(process.returncode, 143, stdout)
            self.assertTrue(select.select([reader], [], [], 1)[0], 'a process still holds the witness pipe')
            self.assertEqual(os.read(reader, 1), b'')
            outcome = read_outcome(evidence)
            self.assertEqual(outcome['interruptedBy'], signal.SIGTERM)
            self.assertEqual(outcome['lanes']['independentOperations']['status'], expected_status)
            self.assertEqual(outcome['lanes']['externalProducers']['status'], -signal.SIGTERM)
            self.assertFalse((evidence / 'must-skip.log').exists())
        finally:
            # Reap the supervisor and clean up its child group even when a
            # cancellation regression makes the test fail.
            for group_file in (group, peer_group):
                if group_file.exists():
                    pid = group_file.read_text()
                    if pid.isdigit() and int(pid) != os.getpgrp():
                        with contextlib.suppress(ProcessLookupError):
                            os.killpg(int(pid), signal.SIGKILL)
            if process.poll() is None:
                process.kill()
            process.communicate(timeout=5)


if __name__ == '__main__':
    if len(sys.argv) > 1 and sys.argv[1] == '--interrupt-fixture':
        sys.exit(interrupt_fixture(Path(sys.argv[2]), sys.argv[3]))
    unittest.main()
