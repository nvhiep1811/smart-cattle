"""External Windows tool doubles; real nested backup/completion/harness cleanup.

No Docker daemon, PostgreSQL, provider, or shared source fixture is modified.
The executable fails closed for commands not needed before the injected failure.
"""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

CSC = Path(os.environ.get('WINDIR', 'C:/Windows')) / 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
MOCK_SOURCE = r'''
using System;
using System.IO;
using System.Linq;
using System.Reflection;
class FixtureTool {
    static string state = Environment.GetEnvironmentVariable("SC_BACKUP_MOCK_STATE");
    static string Read(string name) { return File.ReadAllText(Path.Combine(state, name)); }
    static void Save(string name, string value) { File.WriteAllText(Path.Combine(state, name), value); }
    static string Value(string[] a, string name) { return a[Array.IndexOf(a, name) + 1]; }
    static int Main(string[] a) {
        try { return Run(a); } catch { Console.Error.WriteLine("External fixture rejected unexpected command"); return 99; }
    }
    static int Run(string[] a) {
        string tool = Path.GetFileNameWithoutExtension(Assembly.GetExecutingAssembly().Location);
        if (tool == "age-keygen") {
            if (a.Length == 2 && a[0] == "--output") { File.WriteAllText(a[1], "SYNTHETIC_IDENTITY"); return 0; }
            if (a.Length == 2 && a[0] == "-y") { Console.WriteLine("age1" + new string('q', 58)); return 0; }
        }
        if (tool == "age") {
            if (a.SequenceEqual(new [] {"--version"})) { Console.WriteLine("v1.2.0"); return 0; }
            if (a.Length == 6 && a[0] == "--encrypt" && a[1] == "--recipient" && a[3] == "--output") {
                File.WriteAllText(a[4], "age-encryption.org/v1\nsynthetic-ciphertext"); return 0;
            }
        }
        if (tool != "docker" || a.Length == 0) return 99;
        if (a[0] == "inspect" && a.Length == 4 && a[1] == "--format") {
            if (a[2] == "{{json .NetworkSettings.Ports}}") Console.WriteLine("{\"5432/tcp\":[{\"HostIp\":\"127.0.0.1\",\"HostPort\":\"55432\"}]}");
            else if (a[2] == "{{json .Config.Env}}") Console.WriteLine("[\"POSTGRES_USER=fixture_role\",\"POSTGRES_PASSWORD=CANARY_SECRET\"]");
            else if (a[2] == "{{.Id}}") Console.WriteLine("fixture-container-id");
            else if (a[2].Contains("{{.State.Running}}")) Console.WriteLine("{\"id\":\"fixture-container-id\",\"image\":\"fixture-image\",\"running\":true}");
            else return 99;
            return 0;
        }
        if (a[0] == "cp" && a.Length == 3) {
            if (a[1].EndsWith("pgpass")) {
                var run = Directory.GetParent(a[1]);
                Save("root", run.Parent.Parent.FullName);
                if (run.Parent.Name == "output") {
                    Save("nested", run.Name);
                    if (Read("mode") != "restore-failed") File.WriteAllText(Path.Combine(run.FullName, "unknown-staging.txt"), "KEEP_UNKNOWN");
                }
            } else if (a[1].EndsWith("/database.dump")) File.WriteAllText(a[2], "PGDMP synthetic archive");
            else if (!a[1].EndsWith("application-schema.sql")) return 99;
            return 0;
        }
        if (a[0] != "exec") return 99;
        int i = 1;
        while (a[i] == "--env") i += 2;
        if (a[i++] != "fixture-container-id") return 99;
        string command = a[i++];
        if (command == "pg_dump" || command == "pg_restore") {
            if (a.Last() == "--version") { Console.WriteLine("" + command + " (PostgreSQL) 16.4"); return 0; }
            if (command == "pg_dump" && Read("mode") == "job-failed") return 23;
            if (command == "pg_dump" || (command == "pg_restore" && a.Contains("--list"))) return 0;
            return 99;
        }
        if (command == "psql") {
            if (a.Last().StartsWith("--file=")) return 0;
            string sql = Value(a, "--command");
            if (sql == "SHOW server_version_num") {
                bool nested = a.Any(v => v.StartsWith("PGPASSFILE=") && File.Exists(Path.Combine(state, "nested")) && v.Contains(Read("nested")));
                Console.WriteLine(nested && Read("mode") == "context-failed" ? "150000" : "160000");
            } else if (sql.StartsWith("SELECT EXISTS")) Console.WriteLine("f");
            else if (!sql.StartsWith("CREATE DATABASE") && !sql.StartsWith("COMMENT ON DATABASE") &&
                     !sql.StartsWith("BEGIN;") && !sql.StartsWith("SELECT pg_cancel_backend")) return 99;
            return 0;
        }
        if (command == "rmdir") {
            if (Read("mode") != "restore-failed" && File.Exists(Path.Combine(state, "nested")) && a.Last().EndsWith(Read("nested"))) return 24;
            return 0;
        }
        if (command == "mkdir" || command == "chmod" || command == "rm") return 0;
        return 99;
    }
}
'''


@contextmanager
def native_failure_run(pwsh, harness, repo, mode):
    """Own every process and synthetic path, including harness-retained evidence."""
    with tempfile.TemporaryDirectory(prefix='sc-native-failure-tools-') as directory:
        tools = Path(directory)
        source = tools / 'FixtureTool.cs'
        source.write_text(MOCK_SOURCE, encoding='utf-8')
        executable = tools / 'docker.exe'
        compile_run = subprocess.run([str(CSC), '/nologo', '/target:exe', '/out:' + str(executable), str(source)],
                                     capture_output=True, text=True, timeout=30)
        if compile_run.returncode:
            raise AssertionError(compile_run.stdout + compile_run.stderr)
        for name in ('age.exe', 'age-keygen.exe'):
            shutil.copyfile(executable, tools / name)
        (tools / 'mode').write_text(mode, encoding='utf-8')
        environment = dict(os.environ, SC_BACKUP_MOCK_STATE=str(tools), PATH=str(tools) + os.pathsep + os.environ['PATH'])
        process = subprocess.Popen([pwsh, '-NoProfile', '-NonInteractive', '-File', str(harness),
                                    '-Scenario', 'native-fixture', '-NativeReportDirectory', str(tools / 'reports')],
                                   cwd=repo, env=environment, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   text=True, encoding='utf-8')
        fixture_root = None
        try:
            try:
                stdout, stderr = process.communicate(timeout=90)
            except subprocess.TimeoutExpired:
                subprocess.run(['taskkill', '/PID', str(process.pid), '/T', '/F'], capture_output=True, timeout=15)
                process.kill()
                process.communicate()
                raise
            if (tools / 'root').exists():
                fixture_root = Path((tools / 'root').read_text(encoding='utf-8'))
            lines = [json.loads(line) for line in stdout.splitlines() if line.startswith('{')]
            yield {'exit': process.returncode, 'stdout': stdout, 'stderr': stderr,
                   'result': lines[-1] if lines else None, 'completion': lines[:-1],
                   'root': fixture_root, 'nested': (tools / 'nested').read_text(encoding='utf-8') if (tools / 'nested').exists() else None}
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
            if fixture_root is None and (tools / 'root').exists():
                fixture_root = Path((tools / 'root').read_text(encoding='utf-8'))
            if fixture_root and fixture_root.exists():
                resolved = fixture_root.resolve()
                if resolved.parent != Path(tempfile.gettempdir()).resolve() or not resolved.name.startswith('sc-offsite-test-'):
                    raise AssertionError('Refusing out-of-scope synthetic fixture cleanup')
                shutil.rmtree(resolved)
