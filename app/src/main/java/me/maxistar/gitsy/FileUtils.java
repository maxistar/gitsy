package me.maxistar.gitsy;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;

public class FileUtils {

    public static final String TAG = "GitSyDebug";

    static final class IncompleteListingException extends IOException {
        IncompleteListingException() { super("Document listing is not ready"); }
    }

    public static List<SAFFileInfo> listFilesInFolder(Context context, Uri folderUri) throws IOException {
        List<SAFFileInfo> fileInfos = new ArrayList<>();

        ContentResolver resolver = context.getContentResolver();
        String folderDocumentId = DocumentsContract.getDocumentId(folderUri);

        // Construct the URI for the folder's children
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                folderUri,
                folderDocumentId
        );

        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        // Query files
        try (Cursor cursor = resolver.query(
                childrenUri,
                projection,
                null,
                null,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME + " ASC" // Sort by name
        )) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String documentId = cursor.getString(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID));
                    String fileName = cursor.getString(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME));
                    long size = cursor.getLong(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE));
                    long modificationTime = cursor.getLong(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED));
                    String mimeType = cursor.getString(
                            cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE));

                    if (documentId == null || fileName == null || fileName.isEmpty()
                            || fileName.contains("/") || fileName.equals(".") || fileName.equals("..")
                            || mimeType == null) throw new IOException("Incomplete document row");

                    int fileType = DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)
                            ? SAFFileInfo.TYPE_DIRECTORY : SAFFileInfo.TYPE_FILE;

                    Uri documentUri = DocumentsContract.buildDocumentUriUsingTree(
                            folderUri,
                            documentId
                    );


                    fileInfos.add(new SAFFileInfo(fileName, modificationTime, size, documentUri, fileType));
                }
                if (fileInfos.size() != cursor.getCount()) throw new IOException("Short document listing");
                android.os.Bundle extras = cursor.getExtras();
                if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                        || extras.getString(DocumentsContract.EXTRA_ERROR) != null)) {
                    throw new IncompleteListingException();
                }
            } else {
                // A missing authority is a folder access problem. A live provider
                // returning a null cursor is a failed query, not evidence of revocation.
                try (android.content.ContentProviderClient client =
                             resolver.acquireUnstableContentProviderClient(folderUri)) {
                    if (client == null) throw new SafAccessException(null);
                }
                throw new IOException("Document provider returned no cursor");
            }
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException error) {
            throw new IOException("Could not enumerate documents", error);
        }

        return fileInfos;
    }

    public static void saveProjectList(Context context, ArrayList<ProjectModel> projects) {

        File outputFile = new File(context.getFilesDir(), "projects.json");

        Gson gson = new GsonBuilder()
                .registerTypeAdapter(ProjectModel.class, new ProjectJsonAdapter())
                .setPrettyPrinting()
                .create();

        try (FileWriter writer = new FileWriter(outputFile)) {
            gson.toJson(projects, writer);
            Log.w(TAG, "Registry saved to: " + outputFile.getAbsolutePath());
        } catch (IOException e) {
            e.printStackTrace();
            Log.w(TAG, "Failed to save registry.");
        }
    }

    public static ArrayList<ProjectModel> loadProjects(Context context) {
        File inputFile = new File(context.getFilesDir(), "projects.json");
        Gson gson = new GsonBuilder()
                .registerTypeAdapter(ProjectModel.class, new ProjectJsonAdapter())
                .create();
        try (FileReader reader = new FileReader(inputFile)) {
            Type listType = new TypeToken<ArrayList<ProjectModel>>() {}.getType();
            ArrayList<ProjectModel> result = gson.fromJson(reader, listType);
            //Log.i("GSON", result.toString());
            if (result == null) {
                return new ArrayList<>();
            }
            return result;
        } catch (Exception e) {
            e.printStackTrace();
            Log.w(TAG, "Failed to load registry.");
            return new ArrayList<>();
        }

        /*
        FileInputStream inputStream = null;
        try {
            inputStream = context.openFileInput("projects.json");
            InputStreamReader reader = new InputStreamReader(inputStream);
            Gson gson = new Gson();
            Type listType = new TypeToken<List<ProjectModel>>() {}.getType();
            List<ProjectModel> projects = gson.fromJson(reader, listType);
            reader.close();
            return projects != null ? projects : new ArrayList<ProjectModel>();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        return new ArrayList<ProjectModel>(); // Return an empty list if there was an error
        */
    }

}
