# Release steps

```mermaid
---
title: UX Helper releases overview
---

gitGraph
    commit
    commit tag: "4.7.0"
    branch maintenance/4.7.x
    checkout maintenance/4.7.x
    commit tag: "4.7.1"
    checkout main
    merge maintenance/4.7.x
    commit
    commit
    checkout maintenance/4.7.x
    commit tag: "4.7.2"
    checkout main
    merge maintenance/4.7.x
    commit
    commit tag: "4.8.0"
    commit
    commit tag: "4.9.0-SNAPSHOT"
```

## Pre-release

- For pre-release testing or verifying functionality of the latest version -SNAPSHOT builds can be used
- Every commit on main:
    - Finds the last version from the VERSION file e.g. 4.7.0 bumps the minor version e.g. 4.8.0
    - Generates a build for Maven Central in the format 4.8.0-SNAPSHOT
    - Tags the latest commit on main with the snapshot version e.g. 4.8.0-SNAPSHOT

## Major / Minor version release

1. Run the workflow called "Release – Draft" against the `main` branch which will:
    - Open a PR targeting `main`
    - Auto-generate `CHANGELOG.md` from git history (conventional commit PR titles)
2. Once tested and approved by the relevant owners, merge the PR to `main`
3. Once merged, `Release – Publish` waits for a reviewer of the `release`
   environment to approve the "approve-release" job, then:
    - Update changelog - unreleased section moved to correct version number
    - Release made on Github with relevant build files
    - Commit tagged with version number

## Pre-release / qualified versions (rc, alpha, beta)

To cut a qualified release such as `1.0.0-rc1` or `0.10.0-alpha2`:

1. Run "Release – Draft" and fill in:
    - `bump-type`: `patch`, `minor`, or `major` for the base bump, OR `none` to
      keep the current base unchanged and only change the qualifier. Use cases
      for `none`:
        - Re-qualify an existing pre-release (`0.10.0-rc1` → `0.10.0-rc2`, by
          dispatching with `bump-type=none`, `qualifier=rc2`).
        - Finalise a pre-release (`0.10.0-rc2` → `0.10.0`, by dispatching with
          `bump-type=none` and an **empty** `qualifier`).
    - `qualifier`: the pre-release identifier to append, **without the leading
      hyphen** (e.g. `rc1`, `alpha2`, `beta`). Leave blank for a stable release.
      Must start with an alphanumeric; allowed characters thereafter:
      alphanumerics, dot, hyphen.

    The workflow rejects combinations that would produce a version identical
    to the current `VERSION` (no-op).

2. Approve and merge the resulting PR into the branch the workflow was dispatched
   from.
3. Once merged the `Release – Publish` workflow will:
    - Publish to Maven Central with the qualified version.
    - Create a GitHub release marked as pre-release and **not** marked as
      "Latest" so the stable release keeps the badge.
    - Tag the commit with the qualified version (e.g. `1.0.0-rc1`).

## CHANGELOG.md

`CHANGELOG.md` is generated automatically by the `Release – Draft` workflow from the git history (conventional commit PR titles). **Do not edit `CHANGELOG.md` in feature branches** — any manual entries will be overwritten when the release PR is drafted. Write clear, conventional commit-style PR titles (e.g. `feat(catalog-dropdown): use icon font markers`) and the changelog entry will be produced for you at release time.

## Hotfix / patch version release

Hotfix / patch version e.g. releases that increase Z in the format X.Y.Z consist of one or more bug fixes but do not introduce or change functionality.

```mermaid
gitGraph
    commit tag: "4.7.0"
    branch maintenance/4.7.x
    checkout main
    commit
    commit id: "Bug fix"
    checkout maintenance/4.7.x
    cherry-pick id:"Bug fix"
    commit tag: "4.7.1"
    checkout main
    commit
    commit
```

1. Find and create a maintenance branch in the format `maintenance/X.Y.x` (e.g.
   `maintenance/4.7.x`) from the tagged commit you need to patch. After a major
   release such as `1.0.0`, create `maintenance/1.0.x` from the stable release
   tag or release commit.
2. On the maintenance branch, make or cherry-pick the required changes.
3. Ask a repository admin to protect `maintenance/4.7.x` with a ruleset and add
   it to the deployment branches of the `sdk-release-app`, `maven-central` and
   `release` environments (Settings → Environments). Without this, the draft in
   step 4 and the publish in step 6 fail.
4. Run "Release – Draft" **with the branch selector set to `maintenance/4.7.x`**
   (the "Use workflow from" dropdown). The draft workflow respects the dispatch
   branch and will:
    - Check out, bump, and changelog against `maintenance/4.7.x`.
    - Open a PR targeting `maintenance/4.7.x` (not `main`).
    - Reject `minor` and `major` bumps on maintenance branches.
5. Approve and merge the resulting `release-prep/...` PR into the maintenance
   branch.
6. Once merged and approved by a reviewer of the `release` environment,
   `Release – Publish` will run from `maintenance/4.7.x` and:
    - Upload the build to Maven Central.
    - Create a GitHub release with the relevant build files. Maintenance
      releases are not marked as GitHub "Latest"; only stable releases from
      `main` update the latest release badge.
    - Tag the commit with the version number (e.g. `4.7.2`).

    If step 3 was missed, the publish jobs fail before uploading anything. Once
    an admin has allowed the branch, re-run the failed jobs of that
    `Release – Publish` run.

> [!NOTE]
> `Release – Publish` is triggered by pushes to `main` and `maintenance/*`
> branches only. Any other branch (e.g. `feat/...`, `chore/...`,
> `workstation/...`) will not publish.
>
> Release secrets are stored in deployment environments, not as repository
> secrets: the Maven Central signing key and credentials in `maven-central`,
> and the GitHub App key that opens release and Trunk upgrade PRs in
> `sdk-release-app`. Only branches in an environment's deployment policy
> (`main`, plus any maintenance branch an admin has added) can use it; a run
> from any other branch fails at the job that needs it.
>
> A full release (a change to `VERSION`) also waits for approval: the
> "approve-release" job runs in the `release` environment, which holds no
> secrets and requires a reviewer. The publish job starts only once it is
> approved, and a rejected run publishes nothing. Snapshot builds don't wait.
>
> Snapshot version logic:
>
> - On `maintenance/*`, snapshots use a `patch` bump from the current
>   `VERSION` (so `maintenance/4.7.x` at VERSION `4.7.1` produces
>   `4.7.2-SNAPSHOT`).
> - On `main`, snapshots use a `minor` bump (VERSION `4.7.1` → `4.8.0-SNAPSHOT`).
> - If `VERSION` is already a pre-release (e.g. `1.0.0-rc1`), snapshots track
>   the in-progress stable and emit `1.0.0-SNAPSHOT` instead of bumping further.
>
> The PR branch created by `Release – Draft` is named `release-prep/<version>`
> so it does not collide with workstation or release branches.
> `Release – Draft` can only run from `main` or `maintenance/*` branches. It
> builds to Maven local without the signing key or the Sonatype credential; the
> signed release comes from `Release – Publish`.
