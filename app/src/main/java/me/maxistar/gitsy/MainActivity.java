package me.maxistar.gitsy;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;

import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;


import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;


public class MainActivity extends AppCompatActivity implements
        ProjectAdapter.OnProjectListener, StartupSyncPromptDialogFragment.Listener {

    private ProjectViewModel viewModel;
    private RecyclerView recyclerView;
    private ProjectAdapter adapter;
    private View emptyView;
    static final String WIDGET_DETAILS = "widget_details_only";
    private StartupSyncSession startupSyncSession;
    private SharedPreferencesStartupSyncSettings startupSettingsRepository;
    private SshOperationAttentionEvent displayedSshAttention;
    private final ManualSyncNotificationPermission manualSyncNotificationPermission =
            new ManualSyncNotificationPermission();
    private final EventBus.EventListener<SshOperationAttentionEvent> sshAttentionListener =
            event -> runOnUiThread(() -> showSshAttention(event));

    private View syncAllAction;
    private android.animation.ObjectAnimator syncAllAnimator;
    private boolean screenStarted;
    private final EventBus.EventListener<ProjectWorkChangedEvent> workStateListener =
            event -> runOnUiThread(() -> {
                if (screenStarted && !isDestroyed()) { renderSyncAllAction(); invalidateOptionsMenu(); }
            });
    private final EventBus.EventListener<UpdateListEvent> projectUpdates = event -> runOnUiThread(() -> {
        if (isDestroyed()) return;
        viewModel.updateProjects();
        viewModel.saveProjects(getApplicationContext());
        adapter.notifyDataSetChanged();
    });
    private final EventBus.EventListener<ProjectProgressEvent> projectProgress = event -> runOnUiThread(() -> {
        if (isDestroyed() || adapter == null) return;
        adapter.notifyDataSetChanged();
    });

    @Override protected void onStart() {
        super.onStart(); screenStarted = true;
        EventBus.getInstance().subscribe(ProjectWorkChangedEvent.class, workStateListener);
        renderSyncAllAction();
    }

    @Override protected void onStop() {
        screenStarted = false;
        EventBus.getInstance().unsubscribe(ProjectWorkChangedEvent.class, workStateListener);
        stopSyncAllAnimation(); super.onStop();
    }

    private boolean syncAllBusy() {
        return viewModel != null && (viewModel.workInProgress() || ProjectService.started
                || WidgetSyncService.isActive()
                || ServiceLocator.getInstance().getProjectExecutionGate().hasActiveOperations());
    }

    private void stopSyncAllAnimation() {
        if (syncAllAnimator != null) { syncAllAnimator.cancel(); syncAllAnimator = null; }
        if (syncAllAction != null) syncAllAction.setRotation(0f);
    }

    private void renderSyncAllAction() {
        if (syncAllAction == null) return;
        boolean busy = syncAllBusy();
        syncAllAction.setEnabled(!busy);
        syncAllAction.setAlpha(busy ? 0.65f : 1f);
        syncAllAction.setContentDescription(getString(busy ? R.string.sync_all_running : R.string.SyncAll));
        androidx.core.view.ViewCompat.setStateDescription(syncAllAction,
                busy ? getString(R.string.sync_all_running) : null);
        boolean animationsEnabled = android.os.Build.VERSION.SDK_INT >= 26
                ? android.animation.ValueAnimator.areAnimatorsEnabled()
                : android.provider.Settings.Global.getFloat(getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        if (!busy || !screenStarted || !animationsEnabled) { stopSyncAllAnimation(); return; }
        if (syncAllAnimator != null && syncAllAnimator.isRunning()) return;
        syncAllAnimator = android.animation.ObjectAnimator.ofFloat(syncAllAction, View.ROTATION, 0f, 360f);
        syncAllAnimator.setDuration(800L);
        syncAllAnimator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        syncAllAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        syncAllAnimator.start();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        manualSyncNotificationPermission.restoreInstanceState(savedInstanceState);

        recyclerView = findViewById(R.id.recyclerView);
        emptyView = findViewById(R.id.empty_view);
        Button addProjectButton = findViewById(R.id.btn_add_project);

        final int initialPaddingLeft = recyclerView.getPaddingLeft();
        final int initialPaddingTop = recyclerView.getPaddingTop();
        final int initialPaddingRight = recyclerView.getPaddingRight();
        final int initialPaddingBottom = recyclerView.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(recyclerView, (view, windowInsets) -> {
            Insets systemInsets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(view);
            if (Build.VERSION.SDK_INT >= 35 && rootInsets != null) {
                Insets rootSystemInsets = rootInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout());
                systemInsets = Insets.of(
                        Math.max(systemInsets.left, rootSystemInsets.left),
                        Math.max(systemInsets.top, rootSystemInsets.top),
                        Math.max(systemInsets.right, rootSystemInsets.right),
                        Math.max(systemInsets.bottom, rootSystemInsets.bottom));
            }
            view.setPadding(
                    initialPaddingLeft,
                    initialPaddingTop + systemInsets.top,
                    initialPaddingRight,
                    initialPaddingBottom + systemInsets.bottom);
            return windowInsets;
        });
        recyclerView.setClipToPadding(false);
        recyclerView.post(() -> {
            ViewCompat.requestApplyInsets(recyclerView);
            WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(recyclerView);
            if (Build.VERSION.SDK_INT >= 35 && rootInsets != null) {
                Insets systemInsets = rootInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout());
                recyclerView.setPadding(
                        initialPaddingLeft,
                        initialPaddingTop + systemInsets.top,
                        initialPaddingRight,
                        initialPaddingBottom + systemInsets.bottom);
            }
        });
        
        addProjectButton.setOnClickListener(v -> addRepository());
        
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        DividerItemDecoration dividerItemDecoration = new DividerItemDecoration(recyclerView.getContext(), DividerItemDecoration.VERTICAL);
        recyclerView.addItemDecoration(dividerItemDecoration);

        if (adapter == null) {
            adapter = new ProjectAdapter(new ArrayList<>(), this);
            recyclerView.setAdapter(adapter);
        }

        viewModel = new ViewModelProvider(this).get(ProjectViewModel.class);
        viewModel.getProjects().observe(this, projects -> {
            adapter.setProjects(projects);
            checkIfEmpty(projects.size());
            invalidateOptionsMenu();
        });
        startupSyncSession = ServiceLocator.getInstance().getStartupSyncSession();
        startupSettingsRepository = new SharedPreferencesStartupSyncSettings(getApplicationContext());
        viewModel.getProjectsLoaded().observe(this, loaded -> {
            if (!Boolean.TRUE.equals(loaded) || getIntent().getBooleanExtra(WIDGET_DETAILS, false)) return;
            List<ProjectModel> loadedProjects = viewModel.getProjects().getValue();
            List<ProjectModel> projects = loadedProjects == null
                    ? Collections.emptyList() : new ArrayList<>(loadedProjects);
            ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
            new StartupOperationSnapshotProvider(getApplicationContext(), gate).loadAsync(projects,
                    backgroundSnapshot -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        StartupSyncSettings settings = startupSettingsRepository.load();
                        handleStartupDecision(startupSyncSession.evaluate(true,
                                gate.snapshot().merge(backgroundSnapshot), settings, projects));
                    }));
        });
        viewModel.loadProjects(getApplicationContext());
        registerForContextMenu(recyclerView);

        EventBus.getInstance().subscribe(UpdateListEvent.class, projectUpdates);
        EventBus.getInstance().subscribe(ProjectProgressEvent.class, projectProgress);
        EventBus.getInstance().subscribe(SshOperationAttentionEvent.class, sshAttentionListener);



        // try {
        //     ValueEncryptor ecryptor = new ValueEncryptor();
        //     ecryptor.ensureKey();
        //     String encrypted = ecryptor.encryptValue("sometext", "random");
        //     String decrypted = ecryptor.decryptValue(encrypted, "random");
        //     Log.w("dddfdfdfd", decrypted);
        // } catch (Exception e) {
        //     e.printStackTrace();
        // }
    }

    @Override protected void onDestroy() {
        stopSyncAllAnimation();
        EventBus.getInstance().unsubscribe(UpdateListEvent.class, projectUpdates);
        EventBus.getInstance().unsubscribe(ProjectProgressEvent.class, projectProgress);
        EventBus.getInstance().unsubscribe(SshOperationAttentionEvent.class, sshAttentionListener);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle outState) {
        manualSyncNotificationPermission.saveInstanceState(outState);
        super.onSaveInstanceState(outState);
    }

    @Override public void onRequestPermissionsResult(int requestCode,
            @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        manualSyncNotificationPermission.onRequestPermissionsResult(this, requestCode,
                visible -> startManualProjectService());
    }

    private void showSshAttention(SshOperationAttentionEvent event) {
        if (isFinishing() || isDestroyed()) return;
        if (displayedSshAttention == event) return;
        displayedSshAttention = event;
        if (event.getType() == SshOperationAttentionEvent.Type.TRUST_REQUIRED) {
            SshHostTrustRequest request = event.getTrustRequest();
            new AlertDialog.Builder(this).setTitle(R.string.ssh_host_trust_title)
                    .setMessage(getString(R.string.ssh_host_trust_message, request.getHost(),
                            request.getPort(), request.getAlgorithm(), request.getFingerprint()))
                    .setPositiveButton(R.string.ssh_host_trust, (dialog, which) -> {
                        try {
                            if (ServiceLocator.getInstance().acceptSshHost(
                                    getApplicationContext(), request.getToken())) {
                                ServiceLocator.getInstance().clearPendingSshAttention(event);
                                displayedSshAttention = null;
                                event.getProject().setStatus(event.getRetryStatus());
                                viewModel.saveProjects(getApplicationContext());
                                manualSyncNotificationPermission.runOrRequest(this,
                                        visible -> startManualProjectService());
                            }
                        } catch (Exception error) {
                            android.widget.Toast.makeText(this, R.string.ssh_host_trust_error,
                                    android.widget.Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> {
                        ServiceLocator.getInstance().declineSshHost(
                                getApplicationContext(), request.getToken());
                        ServiceLocator.getInstance().clearPendingSshAttention(event);
                        displayedSshAttention = null;
                    })
                    .setCancelable(false).show();
            return;
        }
        int title = event.getType() == SshOperationAttentionEvent.Type.HOST_CHANGED
                ? R.string.ssh_host_changed_title : R.string.ssh_key_missing_title;
        int message = event.getType() == SshOperationAttentionEvent.Type.HOST_CHANGED
                ? R.string.ssh_host_changed_message : R.string.ssh_key_missing_message;
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton(R.string.ssh_key_settings_action, (dialog, which) -> {
                    ServiceLocator.getInstance().clearPendingSshAttention(event);
                    displayedSshAttention = null;
                    startActivity(new Intent(this, SettingsActivity.class));
                })
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> {
                    ServiceLocator.getInstance().clearPendingSshAttention(event);
                    displayedSshAttention = null;
                }).show();
    }

    private void handleStartupDecision(StartupSyncSession.Decision decision) {
        if (decision.getRememberedMode() != null) {
            StartupSyncSettings current = startupSettingsRepository.load();
            startupSettingsRepository.save(new StartupSyncSettings(
                    decision.getRememberedMode(), current.getInterval()));
        }
        if (decision.getType() == StartupSyncSession.DecisionType.RECOVERY_REQUIRED) {
            showInterruptedOperationRecovery(decision.getInterruptedProjectIds());
        } else if (decision.getType() == StartupSyncSession.DecisionType.PROMPT) {
            if (getSupportFragmentManager().findFragmentByTag(StartupSyncPromptDialogFragment.TAG) == null
                    && !getSupportFragmentManager().isStateSaved()) {
                StartupSyncPromptDialogFragment.newInstance(
                        decision.getPendingCount(), decision.getInterval())
                        .show(getSupportFragmentManager(), StartupSyncPromptDialogFragment.TAG);
            }
        } else if (decision.getType() == StartupSyncSession.DecisionType.START) {
            viewModel.syncProjects(getApplicationContext(), decision.getProjects());
            startService(new Intent(this, ProjectService.class));
        }
    }

    @Override
    public void onStartupSyncResponse(boolean synchronize, boolean remember) {
        List<ProjectModel> current = viewModel.getProjects().getValue();
        handleStartupDecision(startupSyncSession.respond(
                synchronize, remember, current == null ? Collections.emptyList() : current));
    }

    @Override
    protected void onResume() {
        super.onResume();
        displayedSshAttention = null;
        SshOperationAttentionEvent pending = ServiceLocator.getInstance().getPendingSshAttention();
        if (pending != null) showSshAttention(pending);
        viewModel.updateProjects();
        adapter.notifyDataSetChanged();
    }

    private void checkIfEmpty(int size) {
        if (size == 0) {
            recyclerView.setVisibility(View.GONE);
            emptyView.setVisibility(View.VISIBLE);
        } else {
            recyclerView.setVisibility(View.VISIBLE);
            emptyView.setVisibility(View.GONE);
        }
    }

    private void deleteProjectById(int groupId) {
        new AlertDialog.Builder(this)
            .setTitle(R.string.delete_project_title)
            .setMessage(R.string.delete_project_message)
            .setPositiveButton(android.R.string.yes, (dialog, which) -> {
                viewModel.deleteProject(getApplicationContext(), groupId); // groupId used as the position
            })
            .setNegativeButton(android.R.string.no, null)
            .show();
    }

    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item) {
        if (viewModel.workInProgress()) {
            return false;
        }

        if (item.getItemId() == 0) { // Delete option
            deleteProjectById(item.getGroupId());
            return true;
        }
        if (item.getItemId() == 1) { // Synchronyze option
            viewModel.syncProject(getApplicationContext(), item.getGroupId()); // groupId used as the position
            manualSyncNotificationPermission.runOrRequest(this,
                    visible -> startManualProjectService());
            return true;
        }
        if (item.getItemId() == 2) { // Edit action
            editProjectById(item.getGroupId());
            return true;
        }
        return false;
    }

    private void editProjectById(int position) {
        editProjectById(position, false);
    }

    private void editProjectById(int position, boolean authenticationRecovery) {
        Intent intent = new Intent(this, EditProjectActivity.class);
        intent.putExtra("position", position);
        intent.putExtra(EditProjectActivity.EXTRA_AUTHENTICATION_RECOVERY, authenticationRecovery);
        startActivity(intent);
    }


    @Override
    public void onProjectDelete(int position) {
        viewModel.deleteProject(getApplicationContext(), position);
    }

    @Override
    public void onProjectCheckCredentials(int position) {
        ProjectModel project = ProjectRepository.getInstance().getProject(position);
        if (project.getSyncFailureCategory() == SyncFailureCategory.SAF_RECOVERY) {
            startActivity(new Intent(this, SafRecoveryActivity.class)
                    .putExtra(SafRecoveryActivity.PROJECT, project.getFolderName()));
            return;
        }
        editProjectById(position, true);
    }


    void addRepository() {
        Intent intent = new Intent(MainActivity.this, EditProjectActivity.class);
        startActivity(intent);
    }

    @SuppressLint("RestrictedApi")
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        stopSyncAllAnimation();
        getMenuInflater().inflate(R.menu.main_menu, menu);
        syncAllAction = menu.findItem(R.id.menu_sync_all).getActionView();
        syncAllAction.setOnClickListener(view -> syncAllRepos());
        androidx.appcompat.widget.TooltipCompat.setTooltipText(syncAllAction, getString(R.string.SyncAll));
        renderSyncAllAction();

        if (menu instanceof MenuBuilder) {
            MenuBuilder m = (MenuBuilder) menu;
            m.setOptionalIconsVisible(true);
        }

        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        // check if the projects are in progress and block unsafe items
        boolean blockMenu = !syncAllBusy();

        MenuItem addRepoMenu = menu.findItem(R.id.menu_add_repo);
        addRepoMenu.setEnabled(blockMenu);

        MenuItem syncAllMenu = menu.findItem(R.id.menu_sync_all);
        syncAllMenu.setEnabled(blockMenu);
        renderSyncAllAction();

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == R.id.menu_add_repo) {
            addRepository();
        } else if (itemId == R.id.menu_sync_all) {
            syncAllRepos();
            return true;
        } else if (itemId == R.id.menu_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void syncAllRepos() {
        if (syncAllBusy()) return;
        viewModel.syncAllProjects(getApplicationContext());
        manualSyncNotificationPermission.runOrRequest(this,
                visible -> startManualProjectService());
    }

    private void startManualProjectService() {
        startService(new Intent(this, ProjectService.class));
    }

    private void showInterruptedOperationRecovery(Set<String> interruptedProjectIds) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.application_was_stopped)
                .setMessage(R.string.application_was_stopped_message)
                .setPositiveButton(R.string.application_recovery_reset,
                        (dialog, which) -> resetProjectsStatus(interruptedProjectIds))
                .show();
    }

    private void resetProjectsStatus(Set<String> interruptedProjectIds) {
        viewModel.resetProjectsStatus(getApplicationContext(), interruptedProjectIds);
    }


}
