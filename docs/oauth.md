# Connecting GitSy to GitHub.com and GitLab.com

Register public clients under a maintained owner account. Use Gradle properties in the developer's private gradle.properties or CI project properties. Empty values disable the corresponding connection button. Never package provider secrets, private keys or signing passwords in resources.

## GitHub

[GitSy Android](https://github.com/apps/gitsy-android) is registered with client ID `Iv23lieB0bBHDakFVvxF` and slug `gitsy-android`. The public defaults live in gradle.properties. Override githubClientId and githubAppSlug together for a separate registration.

Enable Device Flow and expiring user tokens. Disable webhooks and OAuth during installation. Leave setup and callback URLs empty. Grant repository Metadata read and Contents read/write only. Install on [selected repositories](https://github.com/apps/gitsy-android/installations/new), then enter the code displayed in GitSy at https://github.com/login/device. Organizations may require installation approval.

## GitLab

Create a non-confidential application in GitLab.com profile settings under Applications. Register exactly https://gitsy.de/oauth/gitlab/callback and select read_api and write_repository. The public GitLab.com Application ID is configured in gradle.properties as gitlabClientId. Override it for a separate registration. API read access and repository writes extend beyond the selected project. Authorization uses PKCE S256.

The site defaults to the public Play App Signing SHA-256 fingerprint for `me.maxistar.gitsy`. To override the full list of trusted certificates, set the website repository variable `GITSY_APP_SHA256` to comma-separated, colon-delimited SHA-256 fingerprints. Include the Play certificate when adding another release signing certificate. Serve https://gitsy.de/.well-known/assetlinks.json directly as JSON over HTTPS without redirects. Exclude callback query strings from hosting logs. Verify with adb shell pm get-app-links me.maxistar.gitsy on Android 12+ before enabling GitLab. Check the fallback page when links are disabled.

## Release verification

Use disposable private repositories on both services. Confirm a second account cannot replace existing bindings. Select a repository beyond the first page, clone into an empty folder, pull an external edit and push a local file. Reject a protected branch push and verify the local commit remains. Restart the device, unlock, wait for access expiry and check the next daily run. Disconnect and reconnect, then revoke access at the provider and check that other accounts still sync. Local disconnect removes device credentials only. Review remote grants at [GitHub](https://github.com/settings/apps/authorizations) or [GitLab](https://gitlab.com/-/user_settings/applications).

## Local validation

Debug assembly, unit tests including provider fixtures and concurrent rotation, Android lint, static site generation and emulator checks cover local storage, the account picker and existing authentication and scheduling paths. Run OpenSpec strict validation from the workspace root. GitHub and GitLab public client IDs are configured by default.

### Android 11 device checks (debug 0.1.7, build 12)

- GitHub.com and GitLab.com sign-in, repository selection and cloning succeeded. For each provider, a file created on the phone reached the remote repository and an edit made on the provider reached the phone after manual sync. Both projects reported ready with no recorded failure.
- GitLab returned to GitSy after choosing GitSy in the Android link resolver and remembering the choice. The published assetlinks.json identifies the Play signing certificate. Automatic association still requires a Play-signed installation without a manual link preference.
- Repeat the round trip on the release-signed build with disposable private repositories. Protected branch rejection and unattended sync after token expiry remain unverified on the device. Daily sync was left disabled.
