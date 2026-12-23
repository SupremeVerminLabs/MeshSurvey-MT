#!/usr/bin/env bash
# Fails when a commit in the given range is recorded under an identity that isn't the project's own. GitHub credits a
# commit to whichever account owns its email, so a guessed address (like name@users.noreply.github.com) can list a
# stranger as a contributor. Allowed: the Claude bot, GitHub's own merge identity, the owner's GitHub no-reply address,
# GitHub Actions, and the owner's Apple private-relay domain.
# Usage: tools/ci/check-authors.sh <rev-range>     (for example origin/main..HEAD)
set -euo pipefail
range="${1:?usage: check-authors.sh <rev-range>}"
allowed='^(noreply@anthropic\.com|noreply@github\.com|(361300253\+)?SupremeVerminLabs@users\.noreply\.github\.com|41898282\+github-actions\[bot\]@users\.noreply\.github\.com|[^@]+@privaterelay\.appleid\.com)$'
bad=0
while IFS=$'\t' read -r sha ae ce; do
  for e in "$ae" "$ce"; do
    if ! [[ "$e" =~ $allowed ]]; then echo "::error::commit ${sha:0:7} is recorded as <$e>, which GitHub may credit to someone else's account. Use: git config user.name Claude; git config user.email noreply@anthropic.com"; bad=1; fi
  done
done < <(git log --format='%H%x09%ae%x09%ce' "$range")
[ "$bad" = 0 ] && echo "commit authors OK ($(git rev-list --count "$range") commits in $range)"
exit "$bad"
