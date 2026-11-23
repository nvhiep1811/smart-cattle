# Release Bundle Promotion Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans for task-by-task verification. Do not commit, push, or deploy without approval.

**Goal:** Build once, rehearse on Azure, then explicitly promote the same bundle to Lightsail.

**Architecture:** Main CD has independent stage, promote, and verified rollback dispatch modes. The reusable Azure job publishes the exact bundle as acceptance evidence only after deployment verification.

**Tech Stack:** GitHub Actions, GHCR, Python, Bash, Docker Compose, Tailscale.

**Spec:** Approved two-dispatch flow in the project chat.

## Global Constraints

- Run new releases from green `main` SHAs; no arbitrary image digests.
- Keep existing production rollback for a previously verified on-host release.
- Keep staging and production credentials, targets, and volume identity separate.

## Review Focus

- Wrong repository, workflow, branch, SHA, or non-successful run must not promote.
- Missing, ambiguous, expired, or previous-attempt evidence must not promote.
- An Azure drill must not produce acceptance evidence for production.
- The first release candidate must preserve rollback to the existing Azure rehearsal bundle.
- Production must continue to reject rehearsal packages.

## Tasks

- [x] Add provenance/attempt tests and a verifier for the candidate artifact ID.
- [x] Reuse the staging VPS deploy job for canonical bundles and provide an explicit manual drill; verify both valid staging baselines and production package isolation.
- [x] Wire stage and promote into CD; keep promotion unable to build or accept free-form digests.
- [x] Update the runbook and verify workflow syntax, promotion contracts, and disposable deploy fixtures.
- [ ] After merge and environment setup, run the integrated candidate on staging and only promote after acceptance.
