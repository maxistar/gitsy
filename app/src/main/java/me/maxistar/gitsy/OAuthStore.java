package me.maxistar.gitsy;

import android.content.Context;
import android.util.AtomicFile;
import com.google.gson.Gson;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class OAuthStore {
    private final File root;
    private final Gson gson = new Gson();

    OAuthStore(Context context) {
        root = new File(context.getNoBackupFilesDir(), "oauth");
    }

    private AtomicFile file(String key) {
        if (!key.matches("github-[0-9]+|gitlab-[0-9]+|pending")) {
            throw new IllegalArgumentException("Invalid account");
        }
        return new AtomicFile(new File(root, key));
    }

    static String key(String account) {
        return account.replace(':', '-');
    }

    List<String> accounts() {
        List<String> result = new ArrayList<>();
        String[] names = root.list();
        if (names != null) {
            for (String name : names) {
                if (name.matches("(github|gitlab)-[0-9]+")) result.add(name.replace('-', ':'));
            }
        }
        return result;
    }

    void remove(String key) {
        synchronized (OAuthStore.class) {
            file(key).delete();
        }
    }

    synchronized OAuthSession read(String key) throws Exception {
        AtomicFile record = file(key);
        if (!record.getBaseFile().exists() && !new File(record.getBaseFile() + ".bak").exists()) {
            throw new OAuthSession.Reconnect();
        }
        String encrypted = new String(record.readFully(), StandardCharsets.UTF_8);
        try {
            String json = ServiceLocator.getInstance().getValueEncryptor()
                    .decryptValue(encrypted, "oauth/" + key);
            OAuthSession value = gson.fromJson(json, OAuthSession.class);
            if (value == null) throw new OAuthSession.Reconnect();
            return value;
        } catch (Exception failure) {
            throw new OAuthSession.Reconnect();
        }
    }

    synchronized void write(String key, OAuthSession value) throws Exception {
        String encrypted = ServiceLocator.getInstance().getValueEncryptor()
                .encryptValue(gson.toJson(value), "oauth/" + key);
        AtomicFile record = file(key);
        FileOutputStream stream = record.startWrite();
        try {
            stream.write(encrypted.getBytes(StandardCharsets.UTF_8));
            record.finishWrite(stream);
        } catch (Exception error) {
            record.failWrite(stream);
            throw error;
        }
    }
}
