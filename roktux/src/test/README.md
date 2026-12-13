# Testing in roktux

## Snapshot Testing

We use [Roborazzi](https://github.com/takahirom/roborazzi) for snapshot testing.

### Test Annotations

To separate snapshot tests from regular unit tests, you can use the `@Category(SnapshotTest::class)` annotation for each test class. When running a test command, include `-PenableSnapshotTests` to also make the snapshot tests run. If you are not using a Roborazzi task (e.g. running `./gradlew test` instead of `./gradlew verifyRoborazziRelease`) you will also need to include the Roborazzi properties `-Proborazzi.test.record=true`, `-Proborazzi.test.compare=true`, and `-Proborazzi.test.verify=true` depending on which task you want to execute.

### IDE Plugin

The JetBrains Marketplace plugin for Roborazzi renders screenshot diffs directly in Android Studio and IntelliJ IDEA. Search for "Roborazzi" in the IDE plugin marketplace, or install plugin ID `24561`.

### Debugging

When a snapshot verification fails locally, add `-Proborazzi.debug=true` to the Gradle command to emit verbose path and comparison diagnostics.

### Updating Baselines

Snapshot verification runs on Linux (`linux/amd64`) using the JDK version pinned in `.github/actions/setup-java/action.yml`, so generate baselines in a matching Linux environment to avoid host rendering drift:

- **Pull requests targeting `main`:** Public GitHub Actions does not run `snapshot-test` on `main` pull requests. Record baselines locally on `linux/amd64` (or in a Linux container with the pinned JDK) using `./gradlew recordRoborazziRelease -PenableSnapshotTests --tests "com.rokt.roktux.snapshot.*"`, then copy the generated PNGs from `roktux/build/outputs/roborazzi/` into `roktux/src/test/snapshots/images/`. To verify locally, create the output directory (`mkdir -p roktux/build/outputs/roborazzi`), copy `roktux/src/test/snapshots/images/*` into it, and run `./gradlew verifyRoborazziRelease -PenableSnapshotTests --tests "com.rokt.roktux.snapshot.*"`.
- **Pull requests targeting `maintenance/*`:** GitHub Actions still runs `snapshot-test` and uploads the `snapshot` artifact on failure. Download the generated image from that artifact and commit it to `roktux/src/test/snapshots/images/`.

#### New Tests

Record the baseline image using the workflow above and commit it to the [snapshots directory](./snapshots/images).

#### Existing Tests

Follow the same process as with a new test, ensuring that every visual difference is expected and justified for reviewers before updating the baseline and committing it.
