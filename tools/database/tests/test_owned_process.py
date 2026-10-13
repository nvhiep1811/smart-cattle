"""Disposable Python-only process trees; never invoke backup tools or providers."""
import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import time
import unittest

from owned_process import run_owned

FIXTURE = '''
import json, os, pathlib, subprocess, sys, time
root, role, pipes = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3]
if role != 'grandchild':
    child = subprocess.Popen([sys.executable, __file__, str(root),
                              'child' if role == 'harness' else 'grandchild', pipes],
                             stdout=None if pipes == 'inherit' else subprocess.DEVNULL,
                             stderr=None if pipes == 'inherit' else subprocess.DEVNULL)
    if role == 'child':
        (root / 'children.pending').write_text(json.dumps([os.getpid(), child.pid]))
        (root / 'children.pending').replace(root / 'children.json')
    else:
        deadline = time.monotonic() + 2
        while not (root / 'children.json').exists():
            if time.monotonic() >= deadline:
                raise RuntimeError('Disposable child did not start')
            time.sleep(.01)
        children = json.loads((root / 'children.json').read_text())
        (root / 'ready.pending').write_text(json.dumps([os.getpid(), *children]))
        (root / 'ready.pending').replace(root / 'ready.json')
        print('fixture-ready', flush=True)
        if pipes == 'exit':
            while not (root / 'release').exists() and time.monotonic() < deadline:
                time.sleep(.01)
            sys.exit(0)
# Independent lease also bounds the fixture if the runner itself regresses.
time.sleep(8)
'''


@unittest.skipUnless(os.name == 'nt', 'Windows Job Object process-handle regression')
class OwnedProcessTimeoutTests(unittest.TestCase):
    def assert_owned_tree_stopped(self, pipes):
        """Dropping tree ownership must leave a child alive or miss the deadline."""
        kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel.OpenProcess.restype = wintypes.HANDLE
        kernel.TerminateProcess.argtypes = [wintypes.HANDLE, wintypes.UINT]
        kernel.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
        kernel.WaitForSingleObject.restype = wintypes.DWORD
        kernel.CloseHandle.argtypes = [wintypes.HANDLE]
        with tempfile.TemporaryDirectory(prefix='sc-owned-process-test-', dir=Path(__file__).parent) as directory:
            root = Path(directory)
            fixture = root / 'fixture.py'
            fixture.write_text(FIXTURE, encoding='utf-8')
            outcome = []
            handles = []

            def invoke():
                try:
                    outcome.append(run_owned([sys.executable, str(fixture), str(root), 'harness', pipes],
                                             capture_output=True, text=True, timeout=2))
                except BaseException as error:
                    outcome.append(error)

            worker = threading.Thread(target=invoke, daemon=True)
            worker.start()
            try:
                deadline = time.monotonic() + 1.8
                while not (root / 'ready.json').exists() and time.monotonic() < deadline:
                    time.sleep(.01)
                self.assertTrue((root / 'ready.json').exists(), 'Owned fixture failed to become ready')
                pids = json.loads((root / 'ready.json').read_text())
                self.assertEqual(len(pids), 3)
                # Hold handles before timeout: no PID reuse or unrelated-process cleanup.
                for pid in pids:
                    handle = kernel.OpenProcess(0x00100001, False, pid)  # SYNCHRONIZE | TERMINATE
                    self.assertTrue(handle, 'Could not hold owned fixture process')
                    handles.append(handle)
                if pipes == 'exit':
                    (root / 'release').touch()
                worker.join(4.5)
                self.assertFalse(worker.is_alive(), 'Timeout blocked on descendant-owned pipe handles')
                self.assertEqual(len(outcome), 1)
                if pipes == 'exit':
                    self.assertIsInstance(outcome[0], subprocess.CompletedProcess)
                    self.assertEqual(outcome[0].returncode, 0)
                    self.assertEqual(outcome[0].stdout.strip(), 'fixture-ready')
                else:
                    self.assertIsInstance(outcome[0], subprocess.TimeoutExpired)
                    self.assertEqual(outcome[0].timeout, 2)
                    self.assertEqual(outcome[0].cmd[0], sys.executable)
                for label, handle in zip(('harness', 'child', 'grandchild'), handles):
                    self.assertEqual(kernel.WaitForSingleObject(handle, 0), 0,
                                     f'Owned {label} survived wrapper timeout')
            finally:
                # Exact handles of this disposable fixture only, including RED cleanup.
                for handle in reversed(handles):
                    if kernel.WaitForSingleObject(handle, 0) == 258:
                        kernel.TerminateProcess(handle, 1)
                    kernel.WaitForSingleObject(handle, 2000)
                    kernel.CloseHandle(handle)
                worker.join(3)

    def test_timeout_stops_child_and_grandchild_without_inherited_pipes(self):
        self.assert_owned_tree_stopped('detach')

    def test_timeout_is_bounded_when_descendants_inherit_capture_pipes(self):
        self.assert_owned_tree_stopped('inherit')

    def test_successful_harness_exit_also_stops_detached_descendants(self):
        self.assert_owned_tree_stopped('exit')


class OwnedProcessResultTests(unittest.TestCase):
    def test_binary_capture_is_preserved(self):
        run = run_owned([sys.executable, '-c', "import sys; sys.stdout.buffer.write(b'\\x00\\xff')"],
                        capture_output=True, timeout=5)
        self.assertEqual(run.returncode, 0)
        self.assertEqual(run.stdout, b'\x00\xff')
        self.assertEqual(run.stderr, b'')

    def test_result_preserves_exit_code_unicode_cwd_and_explicit_environment(self):
        with tempfile.TemporaryDirectory(prefix='sc-owned-result-test-', dir=Path(__file__).parent) as directory:
            environment = dict(os.environ, SC_OWNED_CANARY='fixture-only', PYTHONIOENCODING='utf-8')
            run = run_owned([sys.executable, '-c',
                             "import os,sys; print(os.getcwd()); print(os.environ['SC_OWNED_CANARY']); "
                             "print('Bò', file=sys.stderr); sys.exit(7)"],
                            cwd=directory, env=environment, capture_output=True,
                            text=True, encoding='utf-8', timeout=5)
            self.assertEqual(run.returncode, 7)
            self.assertEqual(run.stdout.splitlines(), [directory, 'fixture-only'])
            self.assertEqual(run.stderr.strip(), 'Bò')


if __name__ == '__main__':
    unittest.main(verbosity=2)
