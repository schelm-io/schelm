"""POSIX test harness for the final Java executable; no production terminal/session feature."""
import errno
import hashlib
import http.server
import json
import os
from pathlib import Path
import pty
import select
import shutil
import signal
import subprocess
import sys
import threading
import time

java, jar, fixtures, area = sys.argv[1:]
area = Path(area)
area.mkdir(parents=True, exist_ok=True)
env = {k: v for k, v in os.environ.items() if not k.startswith('SCHELM_')}
command = [java, '-jar', jar]
results = []


def terminate_harness(signum, frame):
    # Let the active phase's finally stop its Java child if the outer test watchdog fires.
    raise SystemExit('process harness terminated')


signal.signal(signal.SIGTERM, terminate_harness)


def checkout(name):
    target = area / name
    source = Path(fixtures) / 'order'
    target.mkdir()
    for part in ['schelm-repo.yaml', 'schelm.yaml', 'ops.schelm.yaml', 'models', 'packages']:
        if (source / part).is_dir():
            shutil.copytree(source / part, target / part)
        else:
            shutil.copyfile(source / part, target / part)
    return target


def digest(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in root.rglob('*') if p.is_file()}


def run(args):
    return subprocess.run(command + list(map(str, args)), cwd=area, env=env,
                          stdin=subprocess.DEVNULL, capture_output=True, timeout=35)


def stop_at_signal(args, ready, sig, name):
    out = area / (name + '.out')
    err = area / (name + '.err')
    with out.open('wb') as stdout, err.open('wb') as stderr:
        process = subprocess.Popen(command + list(map(str, args)), cwd=area, env=env,
                                   stdin=subprocess.DEVNULL, stdout=stdout, stderr=stderr)
        try:
            deadline = time.monotonic() + 25
            while not ready():
                assert process.poll() is None, err.read_text()
                assert time.monotonic() < deadline, 'work never reached controlled phase'
                time.sleep(0.02)
            process.send_signal(sig)
            code = process.wait(timeout=10)
            # These are observed JVM/POSIX signal statuses, not new ScHelm exit constants.
            assert code == 128 + sig, (name, code, err.read_text())
            assert out.read_bytes() == b'', name
            results.append({'case': name, 'osStatus': code})
        finally:
            if process.poll() is None:
                process.kill()
                process.wait(timeout=5)


# Incomplete actual HTTP transfer: send headers and initial bytes, then stall.
started = threading.Event()
finish = threading.Event()


class Stall(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Length', '1048576')
        self.end_headers()
        self.wfile.write(b'PK' + b'\0' * 30)
        self.wfile.flush()
        started.set()
        finish.wait(35)

    def log_message(self, *args):
        pass


server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Stall)
server.daemon_threads = True
thread = threading.Thread(target=server.serve_forever, daemon=True)
thread.start()
try:
    target = checkout('retrieval signal')
    descriptor = target / 'schelm.yaml'
    descriptor.write_text(descriptor.read_text().replace(
        'location: packages/order-package-0.1.0-SNAPSHOT.zip',
        f'location: http://127.0.0.1:{server.server_port}/stalled'))
    before = digest(target)
    stop_at_signal(['resolve', target, '-e', 'test'], started.is_set, signal.SIGINT, 'retrieval-SIGINT')
    assert not (target / 'schelm.lock').exists()
    assert all((target / key).is_file() and hashlib.sha256((target / key).read_bytes()).hexdigest() == value
               for key, value in before.items())
    # No partial raw product becomes a trusted cache entry.
    assert not list((target / '.schelm').rglob('product.zip'))
finally:
    finish.set()
    server.shutdown()
    server.server_close()
    thread.join(timeout=5)

# Real Model execution, before publication: preserve existing destination and reviewed inputs.
for sig in [signal.SIGINT, signal.SIGTERM]:
    target = checkout('render signal ' + str(sig))
    resolved = run(['resolve', target, '-e', 'test'])
    assert resolved.returncode == 0, resolved.stderr.decode()
    destination = area / ('previous output ' + str(sig))
    destination.mkdir()
    (destination / 'previous.yaml').write_bytes(b'previous complete output\r\n')
    marker = area / ('entered-model-' + str(sig))
    model = target / 'models/test.environment.groovy'
    with model.open('a') as output:
        output.write('\nnew File(' + json.dumps(str(marker)) + ').text = "entered"\nThread.sleep(60000)\n')
    before = digest(target)
    stop_at_signal(['render', target, '-e', 'test', '-o', destination], marker.exists, sig,
                   'render-' + signal.Signals(sig).name)
    assert digest(target) == before
    assert digest(destination) == {'previous.yaml': hashlib.sha256(b'previous complete output\r\n').hexdigest()}
    assert not (area / ('.' + destination.name + '.schelm-backup')).exists()

# Real PTY, no typed input. Help and missing required arguments must terminate without prompts/colors.
for args, expected_code, expected_text in [(['render', '--help'], 0, b'--environment'),
                                           (['render', '-e'], 2, b'Invalid command arguments')]:
    master, slave = pty.openpty()
    process = subprocess.Popen(command + args, cwd=area, env=env, stdin=slave, stdout=slave, stderr=slave)
    os.close(slave)
    captured = bytearray()
    try:
        deadline = time.monotonic() + 25
        while True:
            assert time.monotonic() < deadline, 'TTY command waited for input'
            readable, _, _ = select.select([master], [], [], 0.1)
            if readable:
                try:
                    block = os.read(master, 65536)
                    if not block:
                        break
                    captured.extend(block)
                except OSError as failure:
                    if failure.errno == errno.EIO:
                        break
                    raise
            elif process.poll() is not None:
                break
        assert process.wait(timeout=5) == expected_code, captured
        assert expected_text in captured and b'\x1b[' not in captured, captured
        results.append({'case': 'PTY ' + ' '.join(args), 'osStatus': expected_code})
    finally:
        os.close(master)
        if process.poll() is None:
            process.kill()
            process.wait(timeout=5)

# Both real commands also finish with a terminal as stdin while result/error streams remain separate.
terminal_checkout = checkout('terminal checkout')
for args in [['resolve', terminal_checkout, '-e', 'test'], ['render', terminal_checkout, '-e', 'test']]:
    master, slave = pty.openpty()
    try:
        completed = subprocess.run(command + list(map(str, args)), cwd=area, env=env, stdin=slave,
                                   capture_output=True, timeout=35)
        assert completed.returncode == 0, completed.stderr
        assert completed.stdout.startswith(b'---\n') if args[0] == 'render' else completed.stdout == b''
        assert b'\x1b[' not in completed.stderr
        results.append({'case': 'terminal stdin ' + args[0], 'osStatus': completed.returncode})
    finally:
        os.close(master)
        os.close(slave)

print(json.dumps(results, indent=2))
