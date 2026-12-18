# Release steps

Releases of `com.rokt:roktux` and `com.rokt.core:testutils` are prepared and published by Rokt's SDK
maintainers through Rokt's internal release pipeline. This repository runs no publishing workflow and holds no
publishing credentials.

Each release:

- Sets `VERSION` to a strict `X.Y.Z` version and adds a section for that version to `CHANGELOG.md`, generated from
  the titles of the pull requests it includes.
- Publishes the signed artifacts to [Maven Central](https://central.sonatype.com/artifact/com.rokt/roktux) once a
  maintainer approves it.
- Tags the commit with the bare version (`X.Y.Z`, no `v` prefix) and creates the GitHub release with that version's
  changelog section as its notes. The GitHub release carries no files: get the artifacts from Maven Central.

Every release, patch releases included, is cut from `main`; there are no maintenance branches or qualified
versions (`X.Y.Z-rc1`). `-SNAPSHOT` builds are no longer published. To try unreleased changes, build the library
into your local Maven repository:

```sh
./gradlew publishMavenPublicationToMavenLocal -PVERSION=0.0.0-local
```

## CHANGELOG.md

`CHANGELOG.md` is generated at release time from the git history (conventional commit PR titles). **Do not edit
`CHANGELOG.md` in feature branches** — write clear, conventional commit-style PR titles (e.g.
`feat(catalog-dropdown): use icon font markers`) and the changelog entry will be produced for you.
