#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

engine_branch=$(bash .github/scripts/takt-checkout-context.sh . "$GITHUB_SHA" "$GITHUB_REF")
manifests_branch=$(bash .github/scripts/takt-checkout-context.sh "$GITHUB_WORKSPACE/manifests" \
  "$MANIFESTS_REVISION" "$MANIFESTS_REF")
printf 'SCHELM_ENGINE_REFERENCE_BRANCH=%s\nSCHELM_MANIFESTS_REFERENCE_BRANCH=%s\n' \
  "$engine_branch" "$manifests_branch" >> "$GITHUB_ENV"
# This job builds two repositories; its GitHub event describes only one.
# Takt uses each exact, independently admitted Git context throughout.
printf 'GRADLE_OPTS=%s -Dorg.gradle.project.takt.version.ci=off\n' \
  "${GRADLE_OPTS:-}" >> "$GITHUB_ENV"
