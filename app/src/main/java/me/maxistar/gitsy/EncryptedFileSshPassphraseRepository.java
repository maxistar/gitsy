package me.maxistar.gitsy;

import android.content.Context;
import java.io.File;

public final class EncryptedFileSshPassphraseRepository implements SshPassphraseRepository {
    final SshIdentityStore store;
    public EncryptedFileSshPassphraseRepository(Context context, SshSecretCipher cipher) {
        this(new File(context.getFilesDir(), "ssh-identity/passphrase.enc"), cipher);
    }
    EncryptedFileSshPassphraseRepository(File file, SshSecretCipher cipher) {
        store = new SshIdentityStore(file.getParentFile(), cipher);
    }
    @Override public void save(byte[] passphrase) throws Exception { store.savePassphrase(passphrase); }
    @Override public byte[] load() throws Exception { return store.passphrase(); }
    @Override public boolean contains() { return store.hasPassphrase(); }
    @Override public void delete() throws Exception {
        if (store.exists()) store.savePassphrase(null);
    }
}
