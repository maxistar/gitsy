package me.maxistar.gitsy;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;
import androidx.lifecycle.ViewModelProvider;

import java.util.ArrayList;
import java.util.List;

public class EditProjectActivity extends AppCompatActivity {

    public static final String TAG = "GitSyDebug";
    public static final String EXTRA_AUTHENTICATION_RECOVERY = "authenticationRecovery";
    EditText repoUrlEditor;

    EditText userNameEditor;

    EditText passwordEditor;
    EditText sshPortEditor;
    RadioGroup authenticationTypeGroup;
    TextView sshKeyAvailability;
    TextView sshUsernameSource;
    TextView sshPortSource;
    TextView tokenNote;
    TextView httpsNote;
    private Button saveButton;
    private ProjectViewModel viewModel;
    private String fallbackSshUsername = "";
    private String fallbackSshPort = "22";
    private boolean renderingAuthentication;
    private boolean authenticationRecovery;
    private final ManualSyncNotificationPermission manualSyncNotificationPermission =
            new ManualSyncNotificationPermission();

    private static final int REQUEST_CODE_OPEN_DIRECTORY = 1;

    private static final int REQUEST_CODE_OPEN_TEST_DIRECTORY = 2;

    private String account;
    private long repositoryId;
    private String selectedUrl;
    private ProjectModel original;
    private static final int PICK_OAUTH = 701;

    private boolean oauthMode() {
        return authenticationTypeGroup.getCheckedRadioButtonId() == R.id.authenticationTypeOAuth;
    }

    private void bindSelection(ProjectModel project) {
        if (oauthMode()) project.bindOAuth(account, repositoryId);
    }

    private int editPosition = -1; // -1 means we're creating a new project

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_project);
        manualSyncNotificationPermission.restoreInstanceState(savedInstanceState);

        repoUrlEditor = this.findViewById(R.id.repoUrlEditor);
        userNameEditor = this.findViewById(R.id.userNameEditor);
        passwordEditor = this.findViewById(R.id.passwordEditor);
        sshPortEditor = findViewById(R.id.sshPortEditor);
        authenticationTypeGroup = findViewById(R.id.authenticationTypeGroup);
        sshKeyAvailability = findViewById(R.id.sshKeyAvailability);
        sshUsernameSource = findViewById(R.id.sshUsernameSource);
        sshPortSource = findViewById(R.id.sshPortSource);
        tokenNote = findViewById(R.id.tokenNote);
        httpsNote = findViewById(R.id.httpsNote);
        saveButton = findViewById(R.id.buttonSaveProject);

        // Set up the Read More link
        TextView readMoreLink = findViewById(R.id.readMoreLink);
        readMoreLink.setOnClickListener(v -> {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.documentation_url)));
            startActivity(browserIntent);
        });

        viewModel = new ViewModelProvider(this).get(ProjectViewModel.class);

        findViewById(R.id.chooseRepository).setOnClickListener(v -> {
            Intent picker = new Intent(this, OAuthActivity.class);
            if (original != null) {
                picker.putExtra("account", original.oauthAccount);
                picker.putExtra("repository", original.repositoryId);
            }
            startActivityForResult(picker, PICK_OAUTH);
        });

        // Check if we're editing an existing project
        Intent intent = getIntent();
        if (intent != null && intent.hasExtra("position")) {
            editPosition = intent.getIntExtra("position", -1);
            if (editPosition != -1) {
                // Load the project to edit
                ProjectModel project = viewModel.getProjects().getValue().get(editPosition);
                if (project != null) {
                    authenticationRecovery = intent.getBooleanExtra(
                            EXTRA_AUTHENTICATION_RECOVERY, false)
                            && project.getAuthenticationType() == ProjectAuthenticationType.HTTPS
                            && project.getCloneFailureCategory()
                            == CloneFailureCategory.AUTHENTICATION;
                    if (project.getAuthenticationType() == ProjectAuthenticationType.OAUTH) {
                        original = project;
                        account = project.oauthAccount;
                        repositoryId = project.repositoryId;
                        selectedUrl = project.getRepoUrl();
                        authenticationTypeGroup.check(R.id.authenticationTypeOAuth);
                        findViewById(R.id.authenticationTypeHttps).setEnabled(false);
                        findViewById(R.id.authenticationTypeSsh).setEnabled(false);
                    } else {
                        findViewById(R.id.authenticationTypeOAuth).setEnabled(false);
                    }
                    repoUrlEditor.setText(project.getRepoUrl());
                    userNameEditor.setText(project.getUserName());
                    passwordEditor.setText(project.getPassword());
                    if (project.getAuthenticationType() == ProjectAuthenticationType.SSH_KEY) {
                        fallbackSshUsername = project.getUserName() == null ? "" : project.getUserName();
                        fallbackSshPort = String.valueOf(project.getSshPort());
                        authenticationTypeGroup.check(R.id.authenticationTypeSsh);
                        sshPortEditor.setText(String.valueOf(project.getSshPort()));
                    }
                    // Update the button text to indicate we're editing
                    saveButton.setText(authenticationRecovery
                            ? R.string.save_and_retry : R.string.update_project);
                    findViewById(R.id.credentialRecoveryGuidance).setVisibility(
                            authenticationRecovery ? View.VISIBLE : View.GONE);
                    setTitle(R.string.edit_project_title);
                }
            }
        }

        // Add text change listeners to validate input fields
        TextWatcher textWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // Not needed
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // Not needed
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (renderingAuthentication) return;
                if (isSshMode()) {
                    if (s == userNameEditor.getEditableText() && userNameEditor.isEnabled()) {
                        fallbackSshUsername = s.toString();
                    } else if (s == sshPortEditor.getEditableText() && sshPortEditor.isEnabled()) {
                        fallbackSshPort = s.toString();
                    }
                    renderSshConnection();
                }
                renderSecretField();
                validateFields();
            }
        };

        repoUrlEditor.addTextChangedListener(textWatcher);
        userNameEditor.addTextChangedListener(textWatcher);
        passwordEditor.addTextChangedListener(textWatcher);
        sshPortEditor.addTextChangedListener(textWatcher);
        authenticationTypeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            renderAuthenticationMode();
            validateFields();
        });

        if (savedInstanceState != null && savedInstanceState.containsKey("oauthAccount")) {
            account = savedInstanceState.getString("oauthAccount");
            repositoryId = savedInstanceState.getLong("oauthRepository");
            selectedUrl = savedInstanceState.getString("oauthUrl");
        }
        // Initial validation
        renderAuthenticationMode();
        validateFields();

        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Implement save logic, e.g., save to ViewModel or return result to main
                // activity
                saveProject();
            }
        });

        Button testButton = this.findViewById(R.id.testButton);
        // testButton.setVisibility(View.VISIBLE);
        testButton.setOnClickListener(
                v -> {
                    openFolderPicker(REQUEST_CODE_OPEN_TEST_DIRECTORY);
                });
    }

    /**
     * Validates input fields and updates the save button state
     */
    private void validateFields() {
        String repoUrl = repoUrlEditor.getText().toString().trim();
        String userName = userNameEditor.getText().toString().trim();
        ProjectModel candidate = new ProjectModel(repoUrl, userName,
                passwordEditor.getText().toString().trim(), "pending");
        if (isSshMode()) {
            SshConnectionResolution resolution = resolveSshConnection();
            if (resolution == null) { saveButton.setEnabled(false); return; }
            candidate.useSshKeyAuthentication(resolution.getUsername(), resolution.getPort());
        }
        bindSelection(candidate);
        boolean valid = new ProjectAuthenticationValidator().validate(candidate)
                == ProjectAuthenticationValidator.Result.VALID;
        if (isSshMode()) valid = valid && hasGlobalSshKey();
        if (oauthMode()) valid &= repoUrl.equals(selectedUrl);
        saveButton.setEnabled(valid);
    }

    private void renderAuthenticationMode() {
        boolean ssh = isSshMode();
        passwordEditor.setVisibility(ssh ? View.GONE : View.VISIBLE);
        sshPortEditor.setVisibility(ssh ? View.VISIBLE : View.GONE);
        sshKeyAvailability.setVisibility(ssh ? View.VISIBLE : View.GONE);
        sshUsernameSource.setVisibility(ssh ? View.VISIBLE : View.GONE);
        sshPortSource.setVisibility(ssh ? View.VISIBLE : View.GONE);
        httpsNote.setVisibility(ssh ? View.GONE : View.VISIBLE);
        sshKeyAvailability.setText(hasGlobalSshKey()
                ? R.string.ssh_key_available : R.string.ssh_key_unavailable);
        boolean oauth = oauthMode();
        findViewById(R.id.chooseRepository).setVisibility(oauth ? View.VISIBLE : View.GONE);
        repoUrlEditor.setEnabled(!oauth);
        if (oauth) {
            passwordEditor.setVisibility(View.GONE);
            httpsNote.setVisibility(View.GONE);
            userNameEditor.setEnabled(false);
            repoUrlEditor.setText(selectedUrl);
            userNameEditor.setText(account);
        } else if (ssh) renderSshConnection();
        else userNameEditor.setEnabled(true);
        renderSecretField();
    }

    private void renderSecretField() {
        boolean token = !isSshMode() && !oauthMode()
                && TokenOnlyHosts.requiresToken(repoUrlEditor.getText().toString());
        passwordEditor.setHint(token ? R.string.access_token : R.string.password);
        tokenNote.setVisibility(token ? View.VISIBLE : View.GONE);
    }

    private void renderSshConnection() {
        if (renderingAuthentication) return;
        renderingAuthentication = true;
        try {
            SshConnectionResolution resolution = resolveSshConnection();
            boolean usernameFromUrl = resolution != null && resolution.isUsernameFromUrl();
            boolean portFromUrl = resolution != null && resolution.isPortFromUrl();
            userNameEditor.setEnabled(!usernameFromUrl);
            sshPortEditor.setEnabled(!portFromUrl);
            setTextIfDifferent(userNameEditor, usernameFromUrl
                    ? resolution.getUsername() : fallbackSshUsername);
            setTextIfDifferent(sshPortEditor, portFromUrl
                    ? String.valueOf(resolution.getPort()) : fallbackSshPort);
            sshUsernameSource.setText(usernameFromUrl
                    ? R.string.ssh_value_from_url : R.string.ssh_username_fallback);
            sshPortSource.setText(portFromUrl ? R.string.ssh_value_from_url
                    : "22".equals(fallbackSshPort) ? R.string.ssh_port_default
                    : R.string.ssh_port_fallback);
        } finally { renderingAuthentication = false; }
    }

    private SshConnectionResolution resolveSshConnection() {
        Integer port = null;
        try {
            if (!fallbackSshPort.trim().isEmpty()) port = Integer.parseInt(fallbackSshPort.trim());
            return SshRepositoryUri.resolve(repoUrlEditor.getText().toString().trim(),
                    fallbackSshUsername, port);
        } catch (Exception ignored) { return null; }
    }

    private static void setTextIfDifferent(EditText editor, String value) {
        if (!editor.getText().toString().equals(value)) editor.setText(value);
    }

    private boolean isSshMode() {
        return authenticationTypeGroup.getCheckedRadioButtonId() == R.id.authenticationTypeSsh;
    }

    private int sshPort() {
        try { return Integer.parseInt(sshPortEditor.getText().toString().trim()); }
        catch (NumberFormatException ignored) { return -1; }
    }

    private boolean hasGlobalSshKey() {
        try {
            return new EncryptedFileSshIdentityRepository(getApplicationContext(),
                    ServiceLocator.getInstance().getValueEncryptor()).contains();
        } catch (Exception ignored) { return false; }
    }

    public void openFolderPicker(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(intent, requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_OAUTH && resultCode == RESULT_OK && data != null) {
            account = data.getStringExtra("account");
            repositoryId = data.getLongExtra("repository", 0);
            selectedUrl = data.getStringExtra("address");
            renderAuthenticationMode();
            validateFields();
            return;
        }

        if (requestCode == REQUEST_CODE_OPEN_DIRECTORY && resultCode == RESULT_OK) {
            Uri folderUri = data.getData();
            Log.i(TAG, "selected folder: " + folderUri.toString());

            if (folderUri != null) {
                // Persist access permissions
                getContentResolver().takePersistableUriPermission(folderUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);

                // Save the URI for later use
                // storeFolderUri(folderUri);
                // folderUrl = folderUri;

                // new MainActivity.CloneRepoTask(this, gitService,
                // fileStorageService).execute();
                if (checkIfDirectoryIsEmpty(folderUri)) {
                    showAlertDialog();
                } else {
                    saveAndClose(folderUri.toString());
                }
                Log.d(TAG, "Selected Folder URI: " + folderUri.toString());
            }
        } else if (requestCode == REQUEST_CODE_OPEN_TEST_DIRECTORY && resultCode == RESULT_OK) {
            Uri folderUri = data.getData();
            if (folderUri != null) {
                // Persist access permissions
                getContentResolver().takePersistableUriPermission(folderUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }
            persistUriPermissions(data);
            Log.d(TAG, "Selected Folder URI: " + folderUri.toString());
        } else if (resultCode == RESULT_CANCELED) {
            // isCloning = false;
            // updateUiState();
        }
    }

    @SuppressLint("WrongConstant")
    private void persistUriPermissions(Intent data) {
        // Check for the freshest data.
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            int takeFlags = data.getFlags()
                    & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            getContentResolver().takePersistableUriPermission(uri, takeFlags);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        manualSyncNotificationPermission.saveInstanceState(outState);
        outState.putString("oauthAccount", account);
        outState.putString("oauthUrl", selectedUrl);
        outState.putLong("oauthRepository", repositoryId);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        manualSyncNotificationPermission.onRequestPermissionsResult(this, requestCode,
                visible -> {
                    startService(new Intent(this, ProjectService.class));
                    if (visible) finish();
                });
    }

    void saveAndClose(String uri) {
        String rUrl = repoUrlEditor.getText().toString();
        String uName = userNameEditor.getText().toString();
        String pwd = passwordEditor.getText().toString();

        ProjectModel project = new ProjectModel(rUrl, uName, pwd, uri);
        if (isSshMode()) {
            SshConnectionResolution resolution = resolveSshConnection();
            if (resolution == null) return;
            project.useSshKeyAuthentication(resolution.getUsername(), resolution.getPort());
        }
        bindSelection(project);
        // Add new project
        viewModel.addProject(getApplicationContext(), project);

        // Start the service for new projects
        manualSyncNotificationPermission.runOrRequest(this, visible -> {
            startService(new Intent(this, ProjectService.class));
            if (visible) finish();
        });
    }

    private boolean checkIfDirectoryIsEmpty(Uri uri) {
        DocumentFile pickedDir = DocumentFile.fromTreeUri(this, uri);
        if (pickedDir != null && pickedDir.exists()) {
            DocumentFile[] files = pickedDir.listFiles();
            return files.length > 0;
        }
        return false;
    }

    private void showAlertDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.non_empty_folder_title)
                .setMessage(R.string.non_empty_folder_message)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void saveProject() {
        if (editPosition != -1) {
            // Update existing project
            List<ProjectModel> currentProjects = new ArrayList<>(viewModel.getProjects().getValue());
            if (editPosition < currentProjects.size()) {
                String rUrl = repoUrlEditor.getText().toString();
                String uName = userNameEditor.getText().toString();
                String pwd = passwordEditor.getText().toString();
                ProjectModel project = new ProjectModel(rUrl, uName, pwd, currentProjects.get(editPosition).getFolderUri());
                if (isSshMode()) {
                    SshConnectionResolution resolution = resolveSshConnection();
                    if (resolution == null) return;
                    project.useSshKeyAuthentication(resolution.getUsername(), resolution.getPort());
                }
                bindSelection(project);
                if (oauthMode() && !rUrl.equals(selectedUrl)) return;
                project.folderName = currentProjects.get(editPosition).getFolderName();
                project.status = currentProjects.get(editPosition).getStatus();
                project.cloneFailureCategory = currentProjects.get(editPosition)
                        .getCloneFailureCategory();
                project.lastSync = currentProjects.get(editPosition).getLastSync();
                project.numberFiles = currentProjects.get(editPosition).getNumberFiles();
                if (oauthMode()) {
                    project.setSyncFailureCategory(currentProjects.get(editPosition).getSyncFailureCategory());
                    if (project.status == ProjectModel.STATUS_CLONING_ERROR) authenticationRecovery = true;
                }
                if (authenticationRecovery) {
                    project.setCloneFailureCategory(CloneFailureCategory.NONE);
                    project.setStatus(ProjectModel.STATUS_TO_CLONE);
                }
                //currentProjects.set(editPosition, project);
                if (!viewModel.setProject(project, editPosition, getApplicationContext())) return;
                viewModel.saveProjects(getApplicationContext());
                viewModel.updateProjects();
                if (authenticationRecovery) {
                    manualSyncNotificationPermission.runOrRequest(this, visible -> {
                        startService(new Intent(this, ProjectService.class));
                        if (visible) finish();
                    });
                    return;
                }
            }
            finish();
        } else {
            openFolderPicker(REQUEST_CODE_OPEN_DIRECTORY);
        }
    }

}
