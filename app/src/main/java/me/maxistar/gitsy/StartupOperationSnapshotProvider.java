package me.maxistar.gitsy;

import android.content.Context;

import androidx.work.WorkInfo;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Resolves live and persisted background owners before startup recovery is evaluated. */
final class StartupOperationSnapshotProvider {
    interface Callback { void onReady(ProjectOperationSnapshot snapshot); }

    private final Context context;
    private final ProjectExecutionGate gate;
    private final AndroidWorkManagerGateway workManager;

    StartupOperationSnapshotProvider(Context context, ProjectExecutionGate gate) {
        this.context = context.getApplicationContext();
        this.gate = gate;
        this.workManager = new AndroidWorkManagerGateway(this.context);
    }

    void loadAsync(List<ProjectModel> projects, Callback callback) {
        List<ProjectModel> projectSnapshot = new ArrayList<>(projects);
        new Thread(() -> callback.onReady(load(projectSnapshot)),
                "gitsy-startup-operation-snapshot").start();
    }

    private ProjectOperationSnapshot load(List<ProjectModel> projects) {
        ProjectOperationSnapshot current = gate.snapshot();
        Map<String, ProjectExecutionGate.Source> owners = new HashMap<>();
        for (String id : current.projectIds()) owners.put(id, current.sourceOf(id));
        boolean unscoped = current.hasUnscopedBatch();

        try {
            ListenableFuture<List<WorkInfo>> dailyFuture = workManager.dailyWorkState();
            Map<String, ListenableFuture<List<WorkInfo>>> scheduledFutures = new HashMap<>();
            for (ProjectModel project : projects)
                scheduledFutures.put(project.getFolderName(),
                        workManager.projectWorkState(project.getFolderName()));

            WidgetSyncState widget = new WidgetSyncStore(context).read();
            if (widget.status == WidgetSyncState.Status.RUNNING) {
                if (widget.projectIds.isEmpty()) unscoped = true;
                else for (String id : widget.projectIds)
                    owners.putIfAbsent(id, ProjectExecutionGate.Source.WIDGET);
            }

            List<WorkInfo> daily = dailyFuture.get(5, TimeUnit.SECONDS);
            if (hasRunningWork(daily)) unscoped = true;

            for (Map.Entry<String, ListenableFuture<List<WorkInfo>>> entry : scheduledFutures.entrySet()) {
                List<WorkInfo> scheduled = entry.getValue().get(5, TimeUnit.SECONDS);
                if (hasUnfinishedWork(scheduled))
                    owners.putIfAbsent(entry.getKey(), ProjectExecutionGate.Source.SCHEDULED);
            }
        } catch (Exception unavailable) {
            // Unknown background ownership must not turn a live operation into a recovery warning.
            unscoped = true;
        }
        return new ProjectOperationSnapshot(owners, unscoped);
    }

    private boolean hasRunningWork(List<WorkInfo> work) {
        if (work == null) return false;
        for (WorkInfo info : work) if (info.getState() == WorkInfo.State.RUNNING) return true;
        return false;
    }

    private boolean hasUnfinishedWork(List<WorkInfo> work) {
        if (work == null) return false;
        for (WorkInfo info : work) if (!info.getState().isFinished()) return true;
        return false;
    }
}
