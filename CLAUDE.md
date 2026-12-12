# HeadUnit Revived — Project Directives

## Git Identity & Push

**Author**: `lwar780` / `lwar780@gmail.com` (already set in repo git config)

**Two remotes**:
- `fork` → `git@github-lwar:lwar780/headunit-revived.git` — **use this to push**
- `origin` → `git@github.com:andreknieriem/headunit-revived.git` — upstream, read-only

**To push a branch**: `git push fork <branch>`
The `github-lwar` SSH alias in `~/.ssh/config` handles key selection automatically — do NOT pass `-i`, `GIT_SSH_COMMAND`, or read any key file. Just push.

**Never build locally** — Android SDK is not installed here. Push to `fork` and let GitHub Actions verify.

## CI Verification (MANDATORY)

**Every code change must be verified through CI before being called done.**

1. Push the branch after committing
2. Wait for GitHub Actions to complete (build.yml on push, pr-checks.yml on PR)
3. Confirm all jobs pass — build, tests, lint
4. If any job fails: fix, push again, re-verify
5. Never claim work is complete with a red or pending CI

This applies to bug fixes, features, refactors, and CI changes themselves.
Release builds (release.yml) run tests and lint before producing APKs.

## Git Hygiene

- Never commit files under `plans/bugs/` — local-only debug logs
- Never use `continue-on-error: true` on test or lint steps in CI
- All CI check steps must hard-fail on error (no silent swallowing)
