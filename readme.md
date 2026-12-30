# Git Sync

## Integration Tests

- integration tests should run manually, before you should select a folder ant the run integration test
- make sure uri of selected folder in unit test properly hardcoded
- test runs only ones after each run it should be selected again!

## Integrations Tests with appium

- start appium
- 

## Gradle

`./gradlew test`

## Daily background synchronization

Settings can enable one best-effort synchronization attempt per eligible project each day. The
feature is disabled by default with 02:00 local time preselected. Android WorkManager keeps the
schedule across restarts and requires a connected network, but battery and device policies may
delay execution beyond the selected time.

Long operations show an ongoing foreground notification. Results are stored in the project list;
the first release does not post separate success or failure notifications and does not retry a
failed project during the same daily run. Authentication, SSH trust/key, and revoked folder access
must be resolved in the app. Charging-only, Wi-Fi-only, unmetered-network, and per-project schedules
are not available in this release.


## Home-screen synchronization widget

Add **GitSy synchronization** from the launcher's Widgets menu to synchronize all projects without
opening the app. The separate status action shows details and recovery options. Offline requests
are not deferred; tap again when connected. See [the widget guide](docs/sync-all-widget.md).

## Deployment

### Preferred deployment: GitHub Releases

The preferred release path is automated. It starts with a versioned release PR and ends with a signed GitHub Release, a Google Play closed-testing upload, and synchronization of the released `master` commit back into `dev`.

The executable sources of truth are [`release-config.json`](release-config.json), [`scripts/release_tool.py`](scripts/release_tool.py), and these workflows:

- [Validate Android Release PR](.github/workflows/release-pr.yml)
- [Create Android Release](.github/workflows/create-release.yml)
- [Publish Tagged Android Release](.github/workflows/android-release.yml)
- [Sync Released Master to Dev](.github/workflows/sync-master-to-dev.yml)

#### 1. Prepare a release candidate

Keep `dev` as the normal development branch. A release candidate may be prepared directly on `dev` or on an optional `release/<versionName>` or `hotfix/<versionName>` branch. The source branch name does not trigger a release; the version metadata and changelogs do.

```bash
git fetch origin dev master --tags
git switch dev
git pull --ff-only origin dev
```

Choose a new SemVer `versionName` and increase `versionCode` in [`app/build.gradle`](app/build.gradle). The code must be greater than the version code in every previous `v*` release tag. Update both values before running the validation commands.

#### 2. Prepare and validate release metadata

The release tool creates missing changelog placeholders for the version currently in `app/build.gradle`:

```bash
bundle exec fastlane android release_prepare
```

Replace the placeholders with reviewed release notes in all three required locales:

```text
fastlane/metadata/android/en-US/changelogs/<versionCode>.txt
fastlane/metadata/android/ru-RU/changelogs/<versionCode>.txt
fastlane/metadata/android/de-DE/changelogs/<versionCode>.txt
```

Run the local checks before opening the PR:

```bash
bundle exec fastlane android release_validate
python3 -m unittest scripts/test_release_tool.py
ruby fastlane/test_play_release.rb
./gradlew :app:testDebugUnitTest :app:assembleRelease :app:bundleRelease --no-daemon
```

The Fastlane commands require the project's Bundler dependencies and delegate to `python3 scripts/release_tool.py prepare` and `python3 scripts/release_tool.py validate`, which remain the CI interfaces. Preparation does not change the version or overwrite notes. Validation checks SemVer, a strictly increasing `versionCode`, tag identity, and non-empty non-placeholder changelogs. New candidates require German notes; when validating an existing historical tag with version code below 14, missing German notes do not block recovery. The German notes for 0.2.7 were translated and reviewed after the release; they are not part of its immutable tag. The PR must target `master`; its source branch may be `dev`, `release/*`, `hotfix/*`, or another reviewed branch.

#### 3. Open and merge the PR

Open a PR targeting `master`. If the PR contains no new valid version and localized release notes, merging it is a normal no-op for release automation. If it contains a new valid candidate, the release-specific workflow validates the metadata and builds release APK/AAB artifacts. Merge only after the repository's required checks and reviews pass.

Do not create the release tag manually. After a qualifying commit is merged into `master`, `Create Android Release` evaluates the version and changelogs, then creates one annotated immutable tag named `v<versionName>` on that exact commit using the trusted `master` push trigger.

#### 4. Publish the release

The tagged-release workflow checks out the immutable tag and builds:

- a signed `gitsy-<versionName>.apk`;
- a signed `gitsy-<versionName>.aab`;
- `SHA256SUMS` covering both artifacts.

It then creates the GitHub Release and uploads the verified AAB to the Google Play closed-testing `alpha` track. The workflow uploads no APK to Google Play, no production release, and no screenshots or store images.

After publication succeeds, the release orchestration merges `master` back into `dev` with a no-fast-forward merge.

#### 5. Verify the result

Check the GitHub Release assets and checksum manifest, then confirm that the matching `versionCode` is visible in the Play Console `alpha` track. The GitHub Release and Google Play closed-testing upload are separate outputs; a successful GitHub Release does not by itself mean that the app is in production.

### Release prerequisites and secrets

GitHub Actions must have write permission for the release automation. In **Settings → Actions → General → Workflow permissions**, select **Read and write permissions**, and allow `github-actions[bot]` to create tags/releases and push the post-release merge if branch rules are configured.

Configure these GitHub Actions secrets:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`
- `GOOGLE_PLAY_SERVICE_ACCOUNT`

`GOOGLE_PLAY_SERVICE_ACCOUNT` contains the compact service-account JSON encoded as base64. The service account must have access to the `me.maxistar.gitsy` Play Console app, the **Google Play Android Developer API** must be enabled, and the `alpha` closed-testing track must exist. The workflows decode signing and service-account material only into temporary runner files; do not commit or paste these values into the repository.

#### Website release synchronization

Automatic website handoff is disabled until the repository variable `ENABLE_RELEASE_SYNC` is set to `true` in both the Android and website repositories. First test the handoff and Pages deployment in a separate non-production environment. Configure a GitHub App installed only on `maxistar/gitsy_website` with repository Contents read/write permission; add its ID and private key to the Android repository secrets `WEBSITE_SYNC_APP_ID` and `WEBSITE_SYNC_APP_PRIVATE_KEY`. Check branch protection allows the website automation to update its release-data file and deploy Pages. Do not enable the variables until those permissions and the non-production test are verified.

After the GitHub release is verified and the Play alpha upload succeeds (or the matching existing version is confirmed with a submitted status), the workflow dispatches the exact tagged metadata to the website. A Play draft does not qualify. The website validates the payload and release URL, builds, commits only the release data and explicitly deploys Pages. The label describes submission to alpha, not Google review or tester availability. Historical tags without German notes skip this handoff with a warning and remain recoverable.

If the handoff or website deployment fails, inspect the Android and website Actions logs. Correct credentials, branch protection, or Pages configuration, then rerun the tagged Android release workflow for the same immutable tag. It verifies existing artifacts and alpha state without rebuilding or republishing an already completed Android release; an identical website update can be retried. The last deployed website stays online if the new build or deployment fails. To stop automatic updates, set `ENABLE_RELEASE_SYNC` to `false` in both repositories. Revert website metadata/deployment separately if needed; never move a release tag or replace signed artifacts.

### Release recovery

If the version is already on `master` but tag creation did not complete, manually run **Create Android Release** and provide the exact `master` commit SHA. The workflow re-evaluates the version and notes; do not edit the version again.

If tag creation succeeded but publication did not complete, manually run **Publish Tagged Android Release** from GitHub Actions and provide the existing immutable tag, for example `v0.1.4`. The workflow validates the annotated tag and its release identity before publishing. If a complete GitHub Release already exists, it downloads the assets and verifies `SHA256SUMS` instead of replacing them.

If publication succeeds but the original orchestration did not synchronize branches, manually run **Sync Released Master to Dev** with the same tag. It verifies that the tag resolves to a commit reachable from `master` before pushing the merge to `dev`.

### Manual local deployment

Android Studio can still be used as a local fallback: update the version in [`app/build.gradle`](app/build.gradle), then use **Build → Generate Signed Bundle / APK**. This produces a local signed artifact only; it does not create the annotated tag, GitHub Release, checksum manifest, Google Play upload, or `master`-to-`dev` synchronization performed by the preferred automated path.


## Todo

- when synchronization is not possible make sure no data lost
- implement interactive tests
  - copy solution from simple text editor
- make sure tests are green on pipeline
