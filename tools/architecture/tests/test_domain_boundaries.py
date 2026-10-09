"""Executable source-dependency rules for the selected modular boundaries."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / 'services/core-service/src/main/java/com/smartcattle/core_service'


def imported_project_packages(file):
    return re.findall(r'^import\s+(?:static\s+)?com\.smartcattle\.core_service\.([^;]+);',
                      file.read_text(encoding='utf-8'), flags=re.MULTILINE)


class DomainBoundaryTest(unittest.TestCase):
    def test_operations_depend_on_own_journal_port_not_sync_implementation(self):
        offenders = []
        for file in (SOURCE / 'domain/operations').rglob('*.java'):
            for imported in imported_project_packages(file):
                if imported.startswith('domain.sync.'):
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_provider_transport_does_not_depend_on_business_domain(self):
        offenders = []
        for file in (SOURCE / 'integration/ai/gemini').rglob('*.java'):
            for imported in imported_project_packages(file):
                if imported.startswith('domain.'):
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_receipt_metadata_has_no_network_dependency(self):
        # No HTTP/provider I/O may enter the shared mutation lock/receipt transaction.
        path = SOURCE / 'domain/cattle/service/CattleCommandGuard.java'
        imports = imported_project_packages(path)
        self.assertEqual([i for i in imports if i.startswith('integration.')], [])


if __name__ == '__main__':
    unittest.main()
