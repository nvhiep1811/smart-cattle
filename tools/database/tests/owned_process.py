"""Bounded, standard-library-only ownership for disposable test process trees.

The bootstrap cannot launch the requested command until its Windows Job Object
is assigned (or its POSIX session exists). No provider or backup logic lives here.
"""
import ctypes
from ctypes import wintypes
import json
import math
import os
import signal
import subprocess
import sys
import time

_BOOTSTRAP = """
import json, subprocess, sys
if sys.stdin.buffer.read(1) != b'1':
    sys.exit(125)
sys.exit(subprocess.call(json.loads(sys.argv[1]), stdin=subprocess.DEVNULL))
"""


class _WindowsJob:
    def __init__(self, process):
        class Limits(ctypes.Structure):
            _fields_ = [('process_time', ctypes.c_int64), ('job_time', ctypes.c_int64),
                        ('flags', wintypes.DWORD), ('minimum_working_set', ctypes.c_size_t),
                        ('maximum_working_set', ctypes.c_size_t), ('active_limit', wintypes.DWORD),
                        ('affinity', ctypes.c_size_t), ('priority', wintypes.DWORD),
                        ('scheduling', wintypes.DWORD)]

        class ExtendedLimits(ctypes.Structure):
            _fields_ = [('basic', Limits), ('io_counters', ctypes.c_uint64 * 6),
                        ('process_memory', ctypes.c_size_t), ('job_memory', ctypes.c_size_t),
                        ('peak_process_memory', ctypes.c_size_t), ('peak_job_memory', ctypes.c_size_t)]

        self.kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        signatures = {
            'CreateJobObjectW': ([ctypes.c_void_p, wintypes.LPCWSTR], wintypes.HANDLE),
            'SetInformationJobObject': ([wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p,
                                         wintypes.DWORD], wintypes.BOOL),
            'AssignProcessToJobObject': ([wintypes.HANDLE, wintypes.HANDLE], wintypes.BOOL),
            'TerminateJobObject': ([wintypes.HANDLE, wintypes.UINT], wintypes.BOOL),
            'QueryInformationJobObject': ([wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p,
                                           wintypes.DWORD, ctypes.c_void_p], wintypes.BOOL),
            'OpenProcess': ([wintypes.DWORD, wintypes.BOOL, wintypes.DWORD], wintypes.HANDLE),
            'WaitForSingleObject': ([wintypes.HANDLE, wintypes.DWORD], wintypes.DWORD),
            'CloseHandle': ([wintypes.HANDLE], wintypes.BOOL),
        }
        for name, (arguments, result) in signatures.items():
            function = getattr(self.kernel, name)
            function.argtypes, function.restype = arguments, result
        self.handle = self.kernel.CreateJobObjectW(None, None)
        if not self.handle:
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            limits = ExtendedLimits()
            limits.basic.flags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE; no breakaway.
            if not self.kernel.SetInformationJobObject(self.handle, 9, ctypes.byref(limits),
                                                       ctypes.sizeof(limits)):
                raise ctypes.WinError(ctypes.get_last_error())
            if not self.kernel.AssignProcessToJobObject(self.handle, int(process._handle)):
                raise ctypes.WinError(ctypes.get_last_error())
        except BaseException:
            self.close()
            raise

    def stop(self, deadline):
        class ProcessIds(ctypes.Structure):
            _fields_ = [('assigned', wintypes.DWORD), ('count', wintypes.DWORD),
                        ('ids', ctypes.c_size_t * 4096)]

        class Accounting(ctypes.Structure):
            _fields_ = [('user_time', ctypes.c_int64), ('kernel_time', ctypes.c_int64),
                        ('period_user_time', ctypes.c_int64), ('period_kernel_time', ctypes.c_int64),
                        ('page_faults', wintypes.DWORD), ('total', wintypes.DWORD),
                        ('active', wintypes.DWORD), ('terminated', wintypes.DWORD)]

        handles = []
        try:
            ids = ProcessIds()
            if not self.kernel.QueryInformationJobObject(self.handle, 3, ctypes.byref(ids),
                                                         ctypes.sizeof(ids), None):
                raise ctypes.WinError(ctypes.get_last_error())
            for pid in ids.ids[:ids.count]:
                handle = self.kernel.OpenProcess(0x00100000, False, pid)  # SYNCHRONIZE only.
                if handle:
                    handles.append(handle)
                elif ctypes.get_last_error() != 87:  # Already-exited process is harmless.
                    raise ctypes.WinError(ctypes.get_last_error())
            if not self.kernel.TerminateJobObject(self.handle, 1):
                raise ctypes.WinError(ctypes.get_last_error())
            # ActiveProcesses can reach zero before a terminating process handle
            # is signalled. Wait on the owned descendants, not just the counter.
            for handle in handles:
                result = self.kernel.WaitForSingleObject(handle,
                    max(0, int((deadline - time.monotonic()) * 1000)))
                if result == 258:
                    raise TimeoutError('Owned test process did not exit within cleanup deadline')
                if result != 0:
                    raise ctypes.WinError(ctypes.get_last_error())
        finally:
            for handle in handles:
                self.kernel.CloseHandle(handle)
        while True:
            accounting = Accounting()
            if not self.kernel.QueryInformationJobObject(self.handle, 1, ctypes.byref(accounting),
                                                         ctypes.sizeof(accounting), None):
                raise ctypes.WinError(ctypes.get_last_error())
            if accounting.active == 0:
                return
            if time.monotonic() >= deadline:
                raise TimeoutError('Owned test process tree did not stop within cleanup deadline')
            time.sleep(.01)

    def close(self):
        if self.handle:
            self.kernel.CloseHandle(self.handle)
            self.handle = None


def run_owned(args, *, timeout, cwd=None, env=None, capture_output=True,
              text=False, encoding=None, cleanup_timeout=3):
    """Return CompletedProcess or raise TimeoutExpired, after bounded tree cleanup.

    A private Job Object owns every Windows descendant, including children whose
    parent exits first. POSIX children inherit a private session/process group.
    Timeout, Python cancellation, nonzero exits and success share the same cleanup.
    Assignment failure is fail-closed: the bootstrap never starts the command.
    """
    if not all(math.isfinite(value) and value > 0 for value in (timeout, cleanup_timeout)):
        raise ValueError('Finite positive process and cleanup timeouts are required')
    command = [os.fsdecode(arg) for arg in args]
    started = time.monotonic()
    process = subprocess.Popen([sys.executable, '-c', _BOOTSTRAP, json.dumps(command)],
                               cwd=cwd, env=env, stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE if capture_output else None,
                               stderr=subprocess.PIPE if capture_output else None,
                               text=text, encoding=encoding, start_new_session=os.name != 'nt')
    job = None
    communicated = False
    try:
        if os.name == 'nt':
            job = _WindowsJob(process)
        stdout, stderr = process.communicate(input='1' if process.text_mode else b'1',
                                             timeout=max(0, timeout - (time.monotonic() - started)))
        communicated = True
        return subprocess.CompletedProcess(args, process.returncode, stdout, stderr)
    except subprocess.TimeoutExpired as error:
        # Expose the caller's command, never the internal bootstrap protocol.
        error.cmd, error.timeout = args, timeout
        raise
    finally:
        deadline = time.monotonic() + cleanup_timeout
        try:
            if job:
                job.stop(deadline)
            elif os.name != 'nt':
                try:
                    os.killpg(process.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
            elif process.poll() is None:
                # Job assignment failed: only the gated bootstrap exists.
                process.kill()
        finally:
            if job:
                job.close()  # Also kills descendants if stop/query failed.
            try:
                process.wait(timeout=max(0, deadline - time.monotonic()))
                if not communicated:
                    try:
                        process.communicate(timeout=max(0, deadline - time.monotonic()))
                    except UnicodeError:
                        pass  # Preserve the original decode failure; reader threads have finished.
                communicated = True
            finally:
                # Never close a pipe underneath a still-blocked reader thread.
                if communicated:
                    for stream in (process.stdin, process.stdout, process.stderr):
                        if stream:
                            stream.close()
