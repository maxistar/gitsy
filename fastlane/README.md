fastlane documentation
----

# Installation

Make sure you have the latest version of the Xcode command line tools installed:

```sh
xcode-select --install
```

For _fastlane_ installation instructions, see [Installing _fastlane_](https://docs.fastlane.tools/#installing-fastlane)

# Available Actions

## Android

### android release_prepare

```sh
[bundle exec] fastlane android release_prepare
```

Create missing release notes templates for the current version

### android release_validate

```sh
[bundle exec] fastlane android release_validate
```

Validate release identity and localized release notes

### android validate_play_version_code

```sh
[bundle exec] fastlane android validate_play_version_code
```

Fail when a version code already exists on a Google Play track

### android upload_release

```sh
[bundle exec] fastlane android upload_release
```

Upload one already-built AAB and localized metadata to an explicit Play track

----

This README.md is auto-generated and will be re-generated every time [_fastlane_](https://fastlane.tools) is run.

More information about _fastlane_ can be found on [fastlane.tools](https://fastlane.tools).

The documentation of _fastlane_ can be found on [docs.fastlane.tools](https://docs.fastlane.tools).
