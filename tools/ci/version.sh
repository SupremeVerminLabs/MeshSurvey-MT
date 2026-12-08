#!/usr/bin/env bash
# Sets APP_VERSION for the rest of this CI job (via $GITHUB_ENV) and prints it.
#   Beta (tag vX.Y.0)  -> X.Y.0
#   Any other build    -> <latest beta's X.Y>.<run number>, or 0.1.<run number> before the first beta.
# Windows installers only upgrade to a higher MAJOR.MINOR.BUILD, so every build must sort above the last beta and every
# beta above all earlier alphas. That is why betas must raise X or Y and end in .0.
set -euo pipefail
run="${GITHUB_RUN_NUMBER:?}"
if [[ "${GITHUB_REF:-}" == refs/tags/v* ]]; then
  tag="${GITHUB_REF#refs/tags/}"
  if ! [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.0$ ]]; then
    echo "::error::Beta tags must look like vX.Y.0 and raise X or Y each time (got $tag); see docs/UPDATES.md"
    exit 1
  fi
  v="${tag#v}"
else
  latest=$(git ls-remote --tags --refs origin 'refs/tags/v*' | sed 's#.*refs/tags/v##' | grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1 || true)
  if [ -n "$latest" ]; then v="${latest%.*}.$run"; else v="0.1.$run"; fi
fi
IFS=. read -r major minor build <<< "$v"
if (( major > 255 || minor > 255 || build > 65535 )); then
  echo "::error::Version $v is outside the Windows installer limits (255.255.65535)"
  exit 1
fi
echo "APP_VERSION=$v" >> "$GITHUB_ENV"
echo "APP_VERSION=$v (build $run)"
