package me.maxistar.gitsy;

import android.util.Log;
import android.util.AtomicFile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonParseException;

public class FileRegistry {
    String exportId;

    public static final String TAG = "GitSyDebug";

    FileInfoEntry rootEntry = new FileInfoEntry("", FileInfoEntry.NODE_FOLDER);

    int numberOfFiles = 0;

    public static void saveRegistryToFile(FileRegistry registry, File outputFile) throws IOException {
        saveRegistryToFile(registry, new AtomicFile(outputFile));
    }

    static void saveRegistryToFile(FileRegistry registry, AtomicFile atomicFile) throws IOException {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        FileOutputStream stream = null;
        try {
            stream = atomicFile.startWrite();
            OutputStreamWriter writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8);
            gson.toJson(registry, writer);
            writer.flush();
            stream.getFD().sync();
            atomicFile.finishWrite(stream);
            stream = null;
            Log.d(TAG, "Registry saved atomically");
        } catch (IOException | RuntimeException error) {
            if (stream != null) atomicFile.failWrite(stream);
            if (error instanceof IOException) throw (IOException) error;
            throw new IOException("Could not serialize transfer registry", error);
        }
    }

    public static FileRegistry loadRegistryFromFile(File inputFile) throws IOException {
        Gson gson = new Gson();
        AtomicFile atomicFile = new AtomicFile(inputFile);
        try (FileInputStream stream = atomicFile.openRead();
             InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            FileRegistry registry = gson.fromJson(reader, FileRegistry.class);
            if (registry == null || registry.rootEntry == null || registry.rootEntry.getFiles() == null) {
                throw new IOException("Transfer registry is empty or incomplete");
            }
            return registry;
        } catch (IOException e) {
            if (!inputFile.exists()) return new FileRegistry();
            throw e;
        } catch (JsonParseException | IllegalStateException error) {
            throw new IOException("Transfer registry is malformed", error);
        }
    }
}
