"""Real Java compilation + Maven Surefire 3.5.6 execution test for core test sharding."""

import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


REPO_ROOT = Path(__file__).resolve().parents[3]
RUNNER = Path(__file__).resolve().parents[1] / 'backend_gates.py'
CORE_DIR = REPO_ROOT / 'services/core-service'

FIXTURE_POM = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.smartcattle.fixture</groupId>
  <artifactId>surefire-sharding-fixture</artifactId>
  <version>1.0.0</version>
  <properties>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    <maven.compiler.release>25</maven.compiler.release>
  </properties>
  <dependencies>
    <dependency>
      <groupId>org.junit.jupiter</groupId>
      <artifactId>junit-jupiter</artifactId>
      <version>6.0.3</version>
      <scope>test</scope>
    </dependency>
  </dependencies>
  <build>
    <plugins>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-surefire-plugin</artifactId>
        <version>3.5.6</version>
      </plugin>
    </plugins>
  </build>
</project>
"""


class SurefireShardingRealExecutionTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('backend_gates', RUNNER)
        self.runner = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.runner)

    def _mvnw_base(self, pom_path):
        wrapper = str(CORE_DIR / 'mvnw.cmd') if os.name == 'nt' else str(CORE_DIR / 'mvnw')
        base = [wrapper] if os.name == 'nt' else ['sh', wrapper]
        return base + ['-B', '-ntp', '-f', str(pom_path)]

    def _write_java(self, src_root, rel_path, body):
        path = src_root / rel_path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding='utf-8')

    def test_real_surefire_executes_multiclass_inherited_nested_and_parameterized_shards(self):
        with tempfile.TemporaryDirectory(prefix='sc-surefire-real-') as tmp:
            project = Path(tmp)
            pom_path = project / 'pom.xml'
            pom_path.write_text(FIXTURE_POM, encoding='utf-8')
            test_src = project / 'src/test/java'

            # 1. Fast domain package tests + abstract helper named *Test (must NOT be scheduled)
            self._write_java(test_src, 'com/smartcattle/core_service/domain/FastDomainTest.java', """
package com.smartcattle.core_service.domain;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;
class FastDomainTest {
    @Test void domainOk() { assertTrue(true); }
}
""")
            self._write_java(test_src, 'com/smartcattle/core_service/domain/AbstractUnrunnableBaseTest.java', """
package com.smartcattle.core_service.domain;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;
abstract class AbstractUnrunnableBaseTest {
    @Test void inheritedCheck() { assertTrue(true); }
}
""")
            self._write_java(test_src, 'com/smartcattle/core_service/domain/InheritedChildIntegrationTest.java', """
package com.smartcattle.core_service.domain;
class InheritedChildIntegrationTest extends AbstractUnrunnableBaseTest {
}
""")

            # 2. Multi-class file whose Java filename does NOT match the two concrete class names
            self._write_java(test_src, 'com/smartcattle/core_service/integration/agent/MultiModeVariantsTestFile.java', """
package com.smartcattle.core_service.integration.agent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
abstract class ModeTestSupport {
    abstract String mode();
    @Test void modeRuns() { assertEquals(mode(), mode()); }
}
class ModeAlphaIntegrationTest extends ModeTestSupport {
    @Override String mode() { return "OFF"; }
}
class ModeBetaIntegrationTest extends ModeTestSupport {
    @Override String mode() { return "ENFORCE"; }
}
""")

            # 3. @Nested + @ParameterizedTest inside integration packages
            self._write_java(test_src, 'com/smartcattle/core_service/integration/subscription/OuterNestedAndParamTest.java', """
package com.smartcattle.core_service.integration.subscription;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
class OuterNestedAndParamTest {
    @ParameterizedTest
    @ValueSource(strings = {"v1", "v2"})
    void paramRuns(String v) { assertFalse(v.isBlank()); }

    @Nested
    class InnerScenario {
        @Test void nestedRuns() { assertTrue(true); }
    }
}
""")

            maven = self._mvnw_base(pom_path)
            compile_res = subprocess.run(
                maven + ['clean', 'test-compile'],
                cwd=CORE_DIR, capture_output=True, text=True, timeout=180, check=False,
            )
            self.assertEqual(compile_res.returncode, 0, compile_res.stdout + compile_res.stderr)

            test_classes = project / 'target/test-classes'
            discovered = self.runner.discover_compiled_test_classes(test_classes)
            expected_universe = {
                'com/smartcattle/core_service/domain/FastDomainTest.class',
                'com/smartcattle/core_service/domain/InheritedChildIntegrationTest.class',
                'com/smartcattle/core_service/integration/agent/ModeAlphaIntegrationTest.class',
                'com/smartcattle/core_service/integration/agent/ModeBetaIntegrationTest.class',
                'com/smartcattle/core_service/integration/subscription/OuterNestedAndParamTest.class',
            }
            self.assertEqual(set(discovered), expected_universe)

            # Build real shard evidence across fast + 2 integration shards using actual Surefire 3.5.6
            evidence_dir = project / 'collected-evidence'
            for lane in ('fast', 'shard-1', 'shard-2'):
                shutil.rmtree(project / 'target/surefire-reports', ignore_errors=True)
                ci_dir = project / 'target/ci-sharding'
                shutil.rmtree(ci_dir, ignore_errors=True)
                prepared = self.runner.prepare_lane_manifest(test_classes, ci_dir, lane, integration_shards=2)
                manifest_abs = str(prepared['manifest_path'].resolve())
                test_res = subprocess.run(
                    maven + [f'-Dsurefire.includesFile={manifest_abs}', '-DfailIfNoTests=true', 'test'],
                    cwd=CORE_DIR, capture_output=True, text=True, timeout=180, check=False,
                )
                self.assertEqual(test_res.returncode, 0, test_res.stdout + test_res.stderr)
                receipt = self.runner.verify_lane_reports(
                    project / 'target/surefire-reports', prepared, ci_dir,
                    maven_exit_code=test_res.returncode, git_sha='fixture-sha',
                )
                self.assertTrue(receipt['verified_complete'], receipt)

                dest = evidence_dir / f'core-lane-evidence-{lane}'
                shutil.copytree(ci_dir, dest / 'ci-sharding')
                shutil.copytree(project / 'target/surefire-reports', dest / 'surefire-reports')

            summary = self.runner.verify_core_evidence(
                evidence_dir, integration_shards=2, require_git_sha='fixture-sha'
            )
            self.assertEqual(summary['status'], 'PASS')
            self.assertEqual(summary['total_classes'], 5)
            # FastDomain(1) + InheritedChild(1) + ModeAlpha(1) + ModeBeta(1) + OuterNestedAndParam(2 param + 1 nested = 3)
            self.assertEqual(summary['total_tests'], 7)
            self.assertEqual(summary['total_skipped'], 0)

            # Negative check: Surefire 3.5.6 MUST fail with -DfailIfNoTests=true when manifest matches nothing
            empty_manifest = project / 'empty-manifest.txt'
            empty_manifest.write_text('com/smartcattle/core_service/DoesNotExistTest.class\n', encoding='utf-8')
            fail_res = subprocess.run(
                maven + [f'-Dsurefire.includesFile={empty_manifest}', '-DfailIfNoTests=true', 'test'],
                cwd=CORE_DIR, capture_output=True, text=True, timeout=120, check=False,
            )
            self.assertNotEqual(fail_res.returncode, 0, 'Surefire must fail when manifest selects zero tests')


if __name__ == '__main__':
    unittest.main()
