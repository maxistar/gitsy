# SSH compatibility gate

## Selected client stack

- JGit `5.13.0.202109080827-r`
- JGit JSch transport `5.13.0.202109080827-r`
- maintained JSch `2.28.6` replacing the transitive unmaintained JSch artifact
- Bouncy Castle `1.85` for Ed25519 on Android runtimes without the required JCE implementation

The client session factory is attached to each JGit `SshTransport`; the JVM-global session factory is not changed.

## Verified behavior

The JVM compatibility fixture runs a real SSH Git server backed by JGit upload-pack and receive-pack. It verifies:

- RSA 3072 OpenSSH identity: unknown-host rejection, explicit trust, clone, push, pull, and changed-host rejection
- Ed25519 OpenSSH identity: unknown-host rejection, explicit trust, clone, push, and pull
- encrypted OpenSSH RSA identity: correct passphrase accepted and incorrect passphrase rejected
- host-key rotation: a previously accepted host repository returns `CHANGED`

Android instrumentation verifies RSA 3072, Ed25519, and encrypted OpenSSH identities can be generated, parsed, and decrypted on the supported phone emulator runtime. An opt-in connected test against the private GitLab fixture at its configured non-default SSH port verifies unknown-host rejection, explicit trust, clone, unique-branch push, a second clone/push, pull, and remote branch cleanup with the RSA fixture identity. The private key is injected into debug app-private storage for the test and removed from both app storage and `/data/local/tmp` immediately afterward; it is never committed or packaged in the APK.

## Security constraints

- `StrictHostKeyChecking` remains enabled.
- Unknown and changed host keys are never accepted by the compatibility factory.
- Key bytes and passphrases are byte arrays and are overwritten after tests.
- RSA uses SHA-2 capable maintained JSch algorithms; obsolete `ssh-rsa` is not enabled as a compatibility override.
- Apache MINA sshd is a test-server dependency only. It was not selected as the production client because the preferred JSch backend passed dependency, build, D8, RSA, Ed25519, encrypted-key, and host-verification checks.


## Generated identity storage and recovery

SSH identity mutations now commit one `files/ssh-identity/identity-v2.json` envelope containing metadata and Keystore-encrypted private-key/passphrase ciphertext. The previous directory layout remains readable and migrates on a successful mutation. Process interruption before atomic rename preserves the previous identity; after rename the new identity is authoritative. Legacy backup recovery never adopts uncommitted staging data. Confirmed recovery can replace unreadable secrets without decrypting them.

Generation belongs to a process-wide operation, so Settings recreation does not start another key pair. Concurrent generation/import/delete/recovery requests cannot mutate the identity while generation is pending. Process death does not automatically restart generation.

The entire SSH directory is excluded from legacy backup, Android 12+ cloud backup, and device transfer. Keys remain installation-bound. Older backups can still contain unreadable ciphertext; replace the identity through the recovery flow and register the replacement public key with the Git host. Remove old authorizations at the host separately when appropriate.

Downgrading to app versions that do not understand v2 storage is unsupported for SSH identities. Preserve app data and reinstall the newer version to regain access; do not create a competing identity using the older version. The application does not provide private-key export or reverse migration.

Validation for this change is recorded in `openspec/changes/archive/2026-11-19-harden-ssh-key-generation/validation.md` at the workspace root. Process-interruption tests do not establish protection against every power-loss or filesystem failure.
