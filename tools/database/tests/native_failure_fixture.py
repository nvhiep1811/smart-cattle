"""External Windows tool doubles; real nested backup/completion/harness cleanup.

No Docker daemon, PostgreSQL, provider, or shared source fixture is modified.
The executable fails closed for commands not needed before the injected failure.
"""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import shutil
import tempfile

from owned_process import run_owned

CSC = Path(os.environ.get('WINDIR', 'C:/Windows')) / 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
FIXTURE_ACL = r'''
$ErrorActionPreference='Stop'
$directory=[IO.DirectoryInfo]::new($env:SC_BACKUP_MOCK_STATE)
$operator=[Security.Principal.WindowsIdentity]::GetCurrent().User
$system=[Security.Principal.SecurityIdentifier]::new('S-1-5-18')
$acl=[Security.AccessControl.DirectorySecurity]::new()
$acl.SetAccessRuleProtection($true,$false)
$acl.SetOwner($operator)
foreach($sid in @($operator,$system)){
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        $sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
}
# Persist only the fresh owner/DACL; never load or request audit (SACL) sections.
[IO.FileSystemAclExtensions]::SetAccessControl($directory,$acl)
$saved=[IO.FileSystemAclExtensions]::GetAccessControl($directory,[Security.AccessControl.AccessControlSections]'Access,Owner')
$rules=@($saved.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier]))
if(!$saved.AreAccessRulesProtected -or $saved.GetOwner([Security.Principal.SecurityIdentifier]).Value -cne $operator.Value -or $rules.Count -ne 2){throw 'Fixture ACL ownership/protection mismatch'}
foreach($sid in @($operator,$system)){
    $matching=@($rules | Where-Object {$_.IdentityReference.Value -ceq $sid.Value -and !$_.IsInherited -and
        $_.AccessControlType -eq 'Allow' -and $_.FileSystemRights -eq 'FullControl' -and
        $_.InheritanceFlags -eq 'ContainerInherit,ObjectInherit' -and $_.PropagationFlags -eq 'None'})
    if($matching.Count -ne 1){throw 'Fixture ACL access mismatch'}
}
'''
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
        if (Read("mode").StartsWith("public-context-")) File.AppendAllText(Path.Combine(state, "calls"), tool + "\t" + string.Join("\t", a) + "\n");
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
                    if (Read("mode") == "public-context-collision") File.WriteAllText(Path.Combine(run.FullName, "operation-result.json"), "KEEP_ORIGINAL_EVIDENCE");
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
                Console.WriteLine(nested && (Read("mode") == "context-failed" || Read("mode").StartsWith("public-context-")) ? "150000" : "160000");
            } else if (sql.StartsWith("SELECT EXISTS")) Console.WriteLine("f");
            else if (!sql.StartsWith("CREATE DATABASE") && !sql.StartsWith("COMMENT ON DATABASE") &&
                     !sql.StartsWith("BEGIN;") && !sql.StartsWith("SELECT pg_cancel_backend")) return 99;
            return 0;
        }
        if (command == "rmdir") {
            if (Read("mode") == "public-context-clean") return 0;
            if (Read("mode") != "restore-failed" && File.Exists(Path.Combine(state, "nested")) && a.Last().EndsWith(Read("nested"))) return 24;
            return 0;
        }
        if (command == "mkdir" || command == "chmod" || command == "rm") return 0;
        return 99;
    }
}
'''


@contextmanager
def native_failure_run(pwsh, harness, repo, mode, *, public_entry=None):
    """Own every process and synthetic path, including harness-retained evidence."""
    # Respect the caller's isolated TEMP/TMP instead of pinning staging to repo/tmp.
    with tempfile.TemporaryDirectory(prefix='sc-native-failure-tools-') as directory:
        tools = Path(directory)
        environment = dict(os.environ, SC_BACKUP_MOCK_STATE=str(tools), PATH=str(tools) + os.pathsep + os.environ['PATH'])
        protected = run_owned([pwsh, '-NoProfile', '-NonInteractive', '-Command', FIXTURE_ACL],
                              cwd=repo, env=environment, capture_output=True, text=True, timeout=30)
        if protected.returncode:
            raise AssertionError(protected.stdout + protected.stderr)
        source = tools / 'FixtureTool.cs'
        source.write_text(MOCK_SOURCE, encoding='utf-8')
        executable = tools / 'docker.exe'
        compile_run = run_owned([str(CSC), '/nologo', '/target:exe', '/out:' + str(executable), str(source)],
                                     capture_output=True, text=True, timeout=30)
        if compile_run.returncode:
            raise AssertionError(compile_run.stdout + compile_run.stderr)
        for name in ('age.exe', 'age-keygen.exe'):
            shutil.copyfile(executable, tools / name)
        (tools / 'mode').write_text(mode, encoding='utf-8')
        fixture_root = None
        try:
            arguments = [pwsh, '-NoProfile', '-NonInteractive', '-File', str(harness),
                         '-Scenario', 'native-fixture', '-NativeReportDirectory', str(tools / 'reports')]
            if public_entry:
                wrapper = tools / 'public-entry.ps1'
                wrapper.write_text(r'''
param([string]$Entry,[string]$RunRoot)
$options=@{Container='fixture-pg';User='fixture_role';Password=('CANARY_SECRET' | ConvertTo-SecureString -AsPlainText -Force);TimeoutSeconds=30}
if((Split-Path $Entry -Leaf) -eq 'backup-postgres.ps1'){
    $options.Database='fixture_source';$options.OutputDirectory=$RunRoot;$options.Recipient='age1'+('q'*58)
}else{
    $options.TargetDatabase='fixture_target';$options.StagingDirectory=$RunRoot;$options.ManifestPath='not-reached';$options.IdentityPath='not-reached'
}
& $Entry @options
''', encoding='utf-8')
                arguments = [pwsh, '-NoProfile', '-NonInteractive', '-File', str(wrapper),
                             '-Entry', str(repo / 'tools/database' / public_entry), '-RunRoot', str(tools / 'output')]
            run = run_owned(arguments,
                            cwd=repo, env=environment, capture_output=True,
                            text=True, encoding='utf-8', timeout=90)
            stdout, stderr = run.stdout, run.stderr
            if (tools / 'root').exists():
                fixture_root = Path((tools / 'root').read_text(encoding='utf-8'))
            lines = [json.loads(line) for line in stdout.splitlines() if line.startswith('{')]
            yield {'exit': run.returncode, 'stdout': stdout, 'stderr': stderr,
                   'result': lines[-1] if lines and not public_entry else None,
                   'completion': lines if public_entry else lines[:-1],
                   'calls': (tools / 'calls').read_text(encoding='utf-8').splitlines() if (tools / 'calls').exists() else [],
                   'root': fixture_root, 'nested': (tools / 'nested').read_text(encoding='utf-8') if (tools / 'nested').exists() else None}
        finally:
            if fixture_root is None and (tools / 'root').exists():
                fixture_root = Path((tools / 'root').read_text(encoding='utf-8'))
            if not public_entry and fixture_root and fixture_root.exists():
                resolved = fixture_root.resolve()
                if resolved.parent != Path(tempfile.gettempdir()).resolve() or not resolved.name.startswith('sc-offsite-test-'):
                    raise AssertionError('Refusing out-of-scope synthetic fixture cleanup')
                shutil.rmtree(resolved)
