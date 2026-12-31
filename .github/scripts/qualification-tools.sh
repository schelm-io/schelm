#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

tools="$RUNNER_TEMP/schelm-tools"
mkdir -p "$tools"
(
    cd "$tools"
    curl -fsSLO https://github.com/yannh/kubeconform/releases/download/v0.7.0/CHECKSUMS
    curl -fsSLO https://github.com/yannh/kubeconform/releases/download/v0.7.0/kubeconform-linux-amd64.tar.gz
    grep 'kubeconform-linux-amd64.tar.gz' CHECKSUMS | sha256sum -c
    tar -xzf kubeconform-linux-amd64.tar.gz kubeconform
)
echo "$tools" >> "$GITHUB_PATH"
if [[ $# == 1 ]]; then
    upstream="$1"
    mkdir -p "$upstream"
    while read -r _checksum file; do
        mkdir -p "$upstream/${file%%/*}"
        curl -fsSL "https://raw.githubusercontent.com/keycloak/keycloak-k8s-resources/${file%%/*}/kubernetes/${file#*/}" \
            -o "$upstream/$file"
    done < examples/keycloak/upstream.sha256
fi
python3 -m venv "$RUNNER_TEMP/schelm-target-validator"
"$RUNNER_TEMP/schelm-target-validator/bin/pip" install -r qualification/yaml-validation-requirements.txt
echo "SCHELM_TARGETS_PYTHON=$RUNNER_TEMP/schelm-target-validator/bin/python" >> "$GITHUB_ENV"
