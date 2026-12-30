package me.maxistar.gitsy;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Button;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import android.view.ContextMenu;

public class ProjectAdapter extends RecyclerView.Adapter<ProjectAdapter.ProjectViewHolder> {
    // Keep brief state labels inline; detailed failure guidance gets the full row width.
    private static final int MAX_INLINE_STATUS_LENGTH = 24;
    private List<ProjectModel> projectList;
    private final FolderLabels labels = new FolderLabels();
    private OnProjectListener onProjectListener;

    public interface OnProjectListener {
        void onProjectDelete(int position);
        void onProjectCheckCredentials(int position);
        // void onProjectSynchronize(int position);
    }

    public ProjectAdapter(List<ProjectModel> projectList, OnProjectListener listener) {
        this.projectList = projectList;
        this.onProjectListener = listener;
    }

    public void setProjects(List<ProjectModel> projects) {
        this.projectList = new ArrayList<>(projects);
        notifyDataSetChanged(); // Important to notify the adapter of data change
    }

    @NonNull
    @Override
    public ProjectViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View itemView = LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item, parent, false);
        return new ProjectViewHolder(itemView, onProjectListener);
    }

    @Override
    public void onBindViewHolder(@NonNull ProjectViewHolder holder, int position) {
        ProjectModel project = projectList.get(position);
        String uri = project.getFolderUri();
        holder.boundUri = uri;
        holder.repository.setText(project.getRepoUrl());
        labels.load(holder.itemView.getContext(), uri, label -> {
            if (java.util.Objects.equals(uri, holder.boundUri)) holder.heading.show(label);
        });
        String statusText = statusToString(holder.itemView, project);
        String fileMetadata = formatFileMetadata(holder.itemView, project);
        boolean fullWidthStatus = statusText.trim().length() > MAX_INLINE_STATUS_LENGTH;
        holder.statusView.setText(statusText);
        holder.filesView.setText(fileMetadata);
        holder.statusFullView.setText(statusText);
        holder.filesFullView.setText(fileMetadata);
        holder.compactStatusRow.setVisibility(fullWidthStatus ? View.GONE : View.VISIBLE);
        holder.fullStatusGroup.setVisibility(fullWidthStatus ? View.VISIBLE : View.GONE);
        boolean review = project.getSyncFailureCategory() == SyncFailureCategory.SAF_RECOVERY;
        boolean oauth = project.getAuthenticationType() == ProjectAuthenticationType.OAUTH;
        holder.checkCredentials.setText(review ? R.string.saf_review : oauth ? R.string.oauth_reconnect : R.string.check_credentials);
        boolean authenticationFailure = (oauth || project.getAuthenticationType() == ProjectAuthenticationType.HTTPS)
                && (project.getCloneFailureCategory() == CloneFailureCategory.AUTHENTICATION
                || project.getSyncFailureCategory() == SyncFailureCategory.AUTHENTICATION);
        holder.checkCredentials.setVisibility(review || authenticationFailure ? View.VISIBLE : View.GONE);
    }

    private String formatFileMetadata(View view, ProjectModel project) {
        long lastSync = project.getLastSync();
        if (project.getStatus() == ProjectModel.STATUS_CLONING && lastSync <= 0) {
            return view.getContext().getString(R.string.project_last_sync_never);
        }
        String lastSyncText = formatLastSync(view, lastSync);
        return view.getContext().getString(
                R.string.project_files_metadata, project.getNumberFiles(), lastSyncText);
    }

    private String formatLastSync(View view, long lastSync) {
        if (lastSync <= 0) {
            return view.getContext().getString(R.string.project_last_sync_never);
        }

        long elapsed = System.currentTimeMillis() - lastSync;
        int amount;
        int plural;
        if (elapsed < 60 * 1000) {
            amount = Math.max(0, Math.round(elapsed / 1000.0f));
            plural = R.plurals.project_time_seconds_ago;
        } else if (elapsed < 3600 * 1000) {
            amount = Math.round(elapsed / (60.0f * 1000));
            plural = R.plurals.project_time_minutes_ago;
        } else if (elapsed < 24 * 3600 * 1000) {
            amount = Math.round(elapsed / (3600.0f * 1000));
            plural = R.plurals.project_time_hours_ago;
        } else {
            amount = Math.round(elapsed / (24.0f * 3600 * 1000));
            plural = R.plurals.project_time_days_ago;
        }
        return view.getContext().getResources().getQuantityString(plural, amount, amount);
    }

    private String statusToString(View view, ProjectModel project) {
        int status = project.getStatus();
        if (status == ProjectModel.STATUS_TO_CLONE) return view.getContext().getString(R.string.project_status_ready_to_clone);
        if (status == ProjectModel.STATUS_CLONING) {
            CloneProgress progress = project.getCloneProgress();
            return progress == null ? view.getContext().getString(R.string.project_status_cloning)
                    : CloneProgressText.row(view.getContext(), progress);
        }
        if (project.getSyncFailureCategory() == SyncFailureCategory.SAF_RECOVERY) {
            return view.getContext().getString(R.string.saf_review_needed);
        }
        if (status == ProjectModel.STATUS_CLONING_ERROR) return view.getContext().getString(R.string.project_status_clone_error);
        if (status == ProjectModel.STATUS_TO_SYNC) return view.getContext().getString(R.string.project_status_ready_to_sync);
        if (status == ProjectModel.STATUS_SYNC_IN_PROGRESS) {
            SyncProgress progress = project.getSyncProgress();
            return progress == null ? view.getContext().getString(R.string.project_status_syncing)
                    : view.getContext().getString(R.string.project_status_syncing_progress,
                    progress.getOverallPercent());
        }

        SyncFailureCategory failure = project.getSyncFailureCategory();
        if (failure == SyncFailureCategory.REPOSITORY_ACCESS) {
            return view.getContext().getString(R.string.oauth_denied);
        }
        if (failure != SyncFailureCategory.NONE) {
            int message = failure == SyncFailureCategory.TRANSIENT
                    ? R.string.scheduled_sync_failure_transient
                    : failure == SyncFailureCategory.AUTHENTICATION
                    ? R.string.scheduled_sync_failure_authentication
                    : failure == SyncFailureCategory.SSH_ATTENTION
                    ? R.string.scheduled_sync_failure_ssh
                    : failure == SyncFailureCategory.FOLDER_ACCESS
                    ? R.string.scheduled_sync_failure_folder
                    : R.string.scheduled_sync_failure_attention;
            return view.getContext().getString(message);
        }
        if (status == ProjectModel.STATUS_READY) {
            return view.getContext().getString(R.string.project_status_ready);
        } else if (status == ProjectModel.STATUS_SYNC_ERROR) {
            return view.getContext().getString(R.string.project_status_sync_error);
        }
        return view.getContext().getString(R.string.project_status_unknown);
    }

    @Override
    public int getItemCount() {
        return projectList.size();
    }

    static class ProjectViewHolder extends RecyclerView.ViewHolder implements View.OnCreateContextMenuListener {
        FolderHeading heading;
        TextView repository;
        String boundUri;
        TextView statusView;
        TextView filesView;
        TextView statusFullView;
        TextView filesFullView;
        View compactStatusRow;
        View fullStatusGroup;
        Button checkCredentials;
        OnProjectListener onProjectListener;

        public ProjectViewHolder(View itemView, OnProjectListener listener) {
            super(itemView);
            heading = itemView.findViewById(R.id.item_title);
            repository = itemView.findViewById(R.id.item_repository);
            statusView = itemView.findViewById(R.id.item_status);
            filesView = itemView.findViewById(R.id.item_files);
            statusFullView = itemView.findViewById(R.id.item_status_full);
            filesFullView = itemView.findViewById(R.id.item_files_full);
            compactStatusRow = itemView.findViewById(R.id.item_compact_status_row);
            fullStatusGroup = itemView.findViewById(R.id.item_full_status_group);
            checkCredentials = itemView.findViewById(R.id.item_check_credentials);
            this.onProjectListener = listener;
            checkCredentials.setOnClickListener(view -> {
                int position = getAdapterPosition();
                if (position != RecyclerView.NO_POSITION) {
                    onProjectListener.onProjectCheckCredentials(position);
                }
            });
            itemView.setOnCreateContextMenuListener(this); // Register for context menu
        }

        @Override
        public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
            menu.add(this.getAdapterPosition(), 0, 0, R.string.project_menu_delete);
            menu.add(this.getAdapterPosition(), 1, 1, R.string.project_menu_synchronize);
            menu.add(this.getAdapterPosition(), 2, 2, R.string.project_menu_edit);
        }

    }
}
