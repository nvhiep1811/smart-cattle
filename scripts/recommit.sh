#!/usr/bin/env bash
set -euo pipefail

echo "========================================================"
echo "🚀 SmartCattle - Automated Atomic Commit Sequence"
echo "========================================================"

# Reset index to ensure a clean slate without altering working tree
echo "Step 0: Unstaging current index..."
git reset HEAD .

echo "Commit 1/10: chore(tooling): update gitnexus and claude agent skills"
git add .agents/skills/gitnexus* .claude AGENTS.md CLAUDE.md
git commit -m "chore(tooling): update gitnexus and claude agent skills"

echo "Commit 2/10: feat(shared): add packages/support-core domain package"
git add packages/support-core pnpm-workspace.yaml pnpm-lock.yaml
git commit -m "feat(shared): add packages/support-core domain package"

echo "Commit 3/10: feat(core): implement field requests workflow and migration"
git add \
  services/core-service/src/main/resources/db/migration/V120__field_requests.sql \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/fieldrequest \
  services/core-service/src/test/java/com/smartcattle/core_service/integration/fieldrequest \
  docs/api/openapi-field-requests-v1.yaml \
  docs/api/field-requests-handoff.md \
  docs/superpowers/specs/2026-10-23-field-requests-design.md
git commit -m "feat(core): implement field requests workflow and migration"

echo "Commit 4/10: feat(core): implement farm worker profile and activation flow"
git add \
  services/core-service/src/main/resources/db/migration/V121__farm_worker_profiles.sql \
  services/core-service/src/main/resources/db/migration/V122__farm_worker_profile_cascade.sql \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/controller/WorkerActivationController.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/repository/FarmWorkerProfileRepository.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/spi/WorkerTaskHandover.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/work/OperationsWorkerTaskHandover.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/controller/FarmWorkerController.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/dto/FarmWorkerDtos.java \
  docs/api/openapi-farm-workers-v1.yaml \
  docs/api/uc03-farm-workers.md
git commit -m "feat(core): implement farm worker profile and activation flow"

echo "Commit 5/10: feat(core): add agent history lists and dialogue audit"
git add \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/api/AgentHistoryDtos.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentHistoryController.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentHistoryService.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentActionDraftController.java \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/business_tool/proposal \
  services/core-service/src/test/java/com/smartcattle/core_service/integration/agent \
  docs/api/openapi-agent-v1.yaml \
  docs/api/uc11-agent-completion.md \
  docs/superpowers/specs/2026-10-22-agent-history-lists-design.md
git commit -m "feat(core): add agent history lists and dialogue audit"

echo "Commit 6/10: feat(core): add digital twin reporting and diagnosis lesion localization"
git add \
  services/core-service/src/main/resources/db/migration/V123__diagnosis_lesion_location.sql \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/reporting/twin \
  services/core-service/src/main/java/com/smartcattle/core_service/domain/diagnosis \
  services/core-service/src/test/java/com/smartcattle/core_service/integration/reporting \
  services/core-service/src/test/java/com/smartcattle/core_service/domain/reporting/HealthIndexRulesTest.java \
  services/core-service/src/test/java/com/smartcattle/core_service/domain/diagnosis/cleanup/DiagnosisImageCleanupBackoffTest.java
git commit -m "feat(core): add digital twin reporting and diagnosis lesion localization"

echo "Commit 7/10: refactor(core): organize test packages and harden security/config"
git add \
  services/core-service \
  .gitignore \
  docs/api/openapi-core-v1.yaml
git commit -m "refactor(core): organize test packages and harden security/config"

echo "Commit 8/10: feat(web-admin): integrate support, twin, worker activation, and UI polish"
git add \
  apps/web-admin \
  docs/superpowers/specs/2026-10-26-support-three-surfaces-design.md
git commit -m "feat(web-admin): integrate support, twin, worker activation, and UI polish"

echo "Commit 9/10: feat(mobile-field): support worker activation, dev console, and support workflow"
git add apps/mobile-field
git commit -m "feat(mobile-field): support worker activation, dev console, and support workflow"

echo "Commit 10/10: docs: add comprehensive running guide for development"
git add HUONG-DAN-CHAY.md README.md scripts/recommit.sh
git commit -m "docs: add comprehensive running guide for development"

echo "========================================================"
echo "✅ All 10 commits completed successfully!"
echo "Check your log with: git log -n 10 --oneline"
echo "Push with: git push -u origin feature/platform-admin-ui"
echo "========================================================"

