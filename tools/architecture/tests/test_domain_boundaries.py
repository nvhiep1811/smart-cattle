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
    def test_cross_domain_imports_have_no_cycles(self):
        graph = {}
        for file in (SOURCE / 'domain').rglob('*.java'):
            source = file.relative_to(SOURCE / 'domain').parts[0]
            for imported in imported_project_packages(file):
                if imported.startswith('domain.'):
                    target = imported.split('.')[1]
                    if source != target:
                        graph.setdefault(source, set()).add(target)

        def reaches(current, goal, seen):
            if current == goal:
                return True
            if current in seen:
                return False
            seen.add(current)
            return any(reaches(target, goal, seen) for target in graph.get(current, ()))

        cycles = sorted(f'{source} -> {target}' for source, targets in graph.items()
                        for target in targets if reaches(target, source, set()))
        self.assertEqual(cycles, [])

    def test_shared_kernel_domain_imports_stay_at_the_reviewed_owners(self):
        # These are deliberate tenant/security/error dependencies, not domain-free common.
        expected = {
            ('tenant/TenantContext.java', 'domain.farm.entity.FarmRole'),
            ('tenant/TenantAccessPolicy.java', 'domain.auth.entity.User'),
            ('tenant/TenantAccessPolicy.java', 'domain.farm.entity.*'),
            ('tenant/TenantAccessPolicy.java', 'domain.farm.repository.FarmMembershipRepository'),
            # Producer-owned contracts only: scoped login cutoff and subscription write admission.
            ('tenant/TenantAccessPolicy.java', 'domain.farm.api.MembershipSessionAccess'),
            ('command/FarmCommandGuard.java', 'domain.farm.spi.FarmSubscriptionAccess'),
            ('exception/GlobalExceptionHandler.java', 'domain.operations.work.WorkTimeConflictException'),
            ('aspect/RateLimitAspect.java', 'domain.auth.entity.User'),
        }
        actual = {(file.relative_to(SOURCE / 'common').as_posix(), imported)
                  for file in (SOURCE / 'common').rglob('*.java')
                  for imported in imported_project_packages(file) if imported.startswith('domain.')}
        self.assertEqual(actual, expected)

    def test_domain_services_do_not_access_jdbc_directly(self):
        offenders = []
        for file in (SOURCE / 'domain').rglob('*Service.java'):
            text = file.read_text(encoding='utf-8')
            if re.search(r'\b(?:JdbcTemplate|NamedParameterJdbcTemplate)\b', text):
                offenders.append(str(file.relative_to(ROOT)))
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_agent_dialogue_adapters_keep_sql_in_repositories(self):
        # Dialogue owns prompt evidence and orchestration, not cattle persistence.
        # Named repositories remain intentional persistence adapters in this cohesive package.
        files = list((SOURCE / 'domain/agent/dialogue').glob('*.java'))
        self.assertTrue(files, 'Production Agent dialogue adapters must be present')
        offenders = [str(file.relative_to(ROOT)) for file in files
                     if not file.stem.endswith('Repository')
                     and re.search(r'\b(?:JdbcTemplate|NamedParameterJdbcTemplate)\b',
                                   file.read_text(encoding='utf-8'))]
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_plan_change_orchestrators_keep_sql_in_persistence_adapters(self):
        # Account-level plan changes replaced per-farm credit eligibility. Cover pricing
        # policies and the surviving upgrade math as well as service classes.
        subscription = SOURCE / 'domain/subscription'
        pricing = subscription / 'pricing'
        upgrade = subscription / 'upgrade'
        files = [*pricing.glob('*.java'), *upgrade.glob('*.java')]
        for component in (pricing / 'OwnerPlanChangeService.java',
                          pricing / 'PlanPurchaseQuoteService.java',
                          upgrade / 'UpgradeProration.java'):
            self.assertTrue(component.is_file(), f'The reviewed component must remain covered: {component.name}')
        catalog_adapter = pricing / 'OwnerPlanCatalog.java'
        offenders = [str(file.relative_to(ROOT)) for file in files
                     if not file.stem.endswith('Repository')
                     and file != catalog_adapter
                     and re.search(r'\b(?:JdbcTemplate|NamedParameterJdbcTemplate)\b',
                                   file.read_text(encoding='utf-8'))]
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_attachment_binding_does_not_own_support_or_chat_sql(self):
        offenders = []
        for relative in ('domain/attachment/internal/AttachmentBindingService.java',
                         'domain/attachment/internal/AttachmentReadService.java',
                         'domain/attachment/internal/TicketAttachmentBindings.java',
                         'domain/support/attachment/SupportAttachmentAuthorizer.java',
                         'domain/communication/attachment/CommunicationAttachmentAuthorizer.java'):
            file = SOURCE / relative
            text = file.read_text(encoding='utf-8')
            if re.search(r'\b(?:JdbcTemplate|NamedParameterJdbcTemplate)\b', text):
                offenders.append(str(file.relative_to(ROOT)))
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_domain_services_do_not_receive_jdbc_rows_or_callbacks(self):
        offenders = []
        for file in (SOURCE / 'domain').rglob('*Service.java'):
            text = file.read_text(encoding='utf-8')
            if re.search(r'^import\s+(?:java\.sql\.ResultSet|org\.springframework\.jdbc\.core\.'
                         r'(?:RowMapper|RowCallbackHandler|ResultSetExtractor))\s*;', text, re.MULTILINE):
                offenders.append(str(file.relative_to(ROOT)))
            elif re.search(r'\b(?:rs|row)\.get(?:Object|String|Timestamp|Long|Int|Boolean)\(', text):
                offenders.append(str(file.relative_to(ROOT)))
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_public_feature_layers_have_explicit_packages(self):
        # Approved cohesive subfeatures are not forced into mechanical layer folders.
        # Global no-JDBC-in-services, producer API and no-cycle rules still apply.
        cohesive_packages = {'notifications': {'event', 'installation', 'delivery'}}
        offenders = []
        for feature in ('support', 'communication', 'geo', 'notifications', 'sales', 'reporting'):
            directory = SOURCE / 'domain' / feature
            for file in directory.rglob('*.java'):
                if 'export' in file.relative_to(directory).parts:
                    continue
                if file.relative_to(directory).parent.as_posix() in cohesive_packages.get(feature, ()):
                    continue
                name = file.stem
                if name.endswith(('Controller', 'ExceptionHandler')):
                    layer = 'controller'
                elif name.endswith('Repository'):
                    layer = 'repository'
                elif name.endswith(('Service', 'EmailPublisher', 'Scheduler')):
                    layer = 'service'
                elif name.endswith(('Dtos', 'Dto', 'Preferences')):
                    layer = 'dto'
                else:
                    continue
                if file.parent != directory / layer:
                    offenders.append(str(file.relative_to(ROOT)))
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_operation_notification_adapters_only_use_the_public_notification_ports(self):
        offenders = [f'{file.relative_to(ROOT)} -> {imported}'
                     for file in (SOURCE / 'domain/operations').rglob('*.java')
                     for imported in imported_project_packages(file)
                     if imported.startswith('domain.notifications.')
                     and not imported.startswith('domain.notifications.api.')]
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_support_and_farm_listing_keep_sql_in_repositories(self):
        targets = (
            'domain/support/SupportTicketAttachmentService.java',
            'domain/support/SupportTicketEmailPublisher.java',
            'domain/farm/service/FarmListingService.java',
            'domain/operations/work/WorkTimeAvailabilityService.java',
            'domain/operations/work/WorkTimeService.java',
            'domain/operations/fcr/FeedConfirmationService.java',
        )
        offenders = []
        for target in targets:
            matches = list(SOURCE.rglob(Path(target).name))
            self.assertEqual(len(matches), 1, target)
            text = matches[0].read_text(encoding='utf-8')
            if re.search(r'\b(?:JdbcTemplate|NamedParameterJdbcTemplate)\b', text):
                offenders.append(str(matches[0].relative_to(ROOT)))
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_repository_does_not_depend_on_work_service_response_type(self):
        offenders = []
        for file in (SOURCE / 'domain').rglob('*Repository.java'):
            for imported in imported_project_packages(file):
                if re.search(r'\.service\.', imported) or imported.endswith('WorkService.WorkTask'):
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_operations_controllers_do_not_choose_persistence_tables(self):
        offenders = []
        for file in (SOURCE / 'domain/operations').rglob('*Controller.java'):
            for imported in imported_project_packages(file):
                if 'OperationsRepository.Table' in imported:
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_operations_depend_on_own_journal_port_not_sync_implementation(self):
        offenders = []
        for file in (SOURCE / 'domain/operations').rglob('*.java'):
            for imported in imported_project_packages(file):
                if imported.startswith('domain.sync.'):
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_provider_transport_does_not_depend_on_business_domain(self):
        offenders = []
        # Spring AI owns production model construction and transport; Gemini fixtures live in test.
        # Gateway credential/orchestration adapters deliberately have different domain dependencies.
        targets = ('integration/ai/gateway/SpringAiProviderModels.java',
                   'integration/ai/gateway/AiProviderModelRegistry.java')
        for target in targets:
            file = SOURCE / target
            self.assertTrue(file.is_file(), f'Missing production transport target: {target}')
            for imported in imported_project_packages(file):
                if imported.startswith('domain.'):
                    offenders.append(f'{file.relative_to(ROOT)} -> {imported}')
        self.assertEqual(offenders, [], '\n'.join(offenders))

    def test_receipt_metadata_has_no_network_dependency(self):
        # No HTTP/provider I/O may enter the shared mutation lock/receipt transaction.
        path = SOURCE / 'common/command/FarmCommandGuard.java'
        imports = imported_project_packages(path)
        self.assertEqual([i for i in imports if i.startswith('integration.')], [])


if __name__ == '__main__':
    unittest.main()
