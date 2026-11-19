package me.maxistar.gitsy;

import android.content.Context;
import com.google.gson.Gson;
import java.io.File;

/** Compatibility facade over the single atomic identity envelope. */
public final class EncryptedFileSshIdentityRepository implements SshIdentityRepository {
    final SshIdentityStore store;
    public EncryptedFileSshIdentityRepository(Context context, SshSecretCipher cipher) {
        store = new SshIdentityStore(new File(context.getFilesDir(), "ssh-identity"), cipher);
    }
    EncryptedFileSshIdentityRepository(File root, SshSecretCipher cipher, Gson gson) {
        store = new SshIdentityStore(root, cipher);
    }
    EncryptedFileSshIdentityRepository(SshIdentityStore store) { this.store = store; }
    @Override public void save(SshIdentityMetadata metadata, byte[] privateKey) throws Exception {
        store.saveIdentity(metadata, privateKey);
    }
    @Override public SshIdentityMetadata metadata() throws Exception { return store.metadata(); }
    @Override public byte[] loadPrivateKey() throws Exception { return store.key(); }
    @Override public boolean contains() { return store.exists(); }
    @Override public void delete() throws Exception { store.delete(); }
}
