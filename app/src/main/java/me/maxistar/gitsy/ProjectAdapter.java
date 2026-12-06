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
        holder.textView.setText(project.getRepoUrl());
        String statusText = statusToString(holder.itemView, project);
        String fileMetadata = "files: " + project.getNumberFiles()
                + formatLastSync(project.getLastSync());
        boolean fullWidthStatus = statusText.trim().length() > MAX_INLINE_STATUS_LENGTH;
        holder.statusView.setText(statusText);
        holder.filesView.setText(fileMetadata);
        holder.statusFullView.setText(statusText);
        holder.filesFullView.setText(fileMetadata);
        holder.compactStatusRow.setVisibility(fullWidthStatus ? View.GONE : View.VISIBLE);
        holder.fullStatusGroup.setVisibility(fullWidthStatus ? View.VISIBLE : View.GONE);
        boolean authenticationFailure = project.getAuthenticationType() == ProjectAuthenticationType.HTTPS
                && (project.getCloneFailureCategory() == CloneFailureCategory.AUTHENTICATION
                || project.getSyncFailureCategory() == SyncFailureCategory.AUTHENTICATION);
        holder.checkCredentials.setVisibility(authenticationFailure ? View.VISIBLE : View.GONE);
    }

    private String formatLastSync(long lastSync) {
        long now = System.currentTimeMillis();
        if (now - lastSync < 60 * 1000) {
            return ", " + Math.round((now - lastSync) / 1000.0) + "s ago";
        } else if (now - lastSync < 3600 * 1000) {
            return ", " + Math.round((now - lastSync) / (60.0 * 1000)) + "m ago";
        } else if (now - lastSync < 24 * 3600 * 1000) {
            return ", " + Math.round((now - lastSync) / (3600.0 * 1000)) + "h ago";
        } else {
            return ", " + Math.round((now - lastSync) / (24.0 * 3600 * 1000)) + "d ago";
        }

    }

    private String statusToString(View view, ProjectModel project) {
        int status = project.getStatus();
        if (status == ProjectModel.STATUS_TO_CLONE) return " ready to clone";
        if (status == ProjectModel.STATUS_CLONING) return " cloning";
        if (status == ProjectModel.STATUS_CLONING_ERROR) return " cloning error";
        if (status == ProjectModel.STATUS_TO_SYNC) return " ready to sync";
        if (status == ProjectModel.STATUS_SYNC_IN_PROGRESS) return " sync in progress";

        SyncFailureCategory failure = project.getSyncFailureCategory();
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
            return " ready";
        } else if (status == ProjectModel.STATUS_SYNC_ERROR) {
            return " sync error";
        }
        return " something weird";
    }

    @Override
    public int getItemCount() {
        return projectList.size();
    }

    static class ProjectViewHolder extends RecyclerView.ViewHolder implements View.OnCreateContextMenuListener {
        TextView textView;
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
            textView = itemView.findViewById(R.id.item_title);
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
            menu.add(this.getAdapterPosition(), 0, 0, "Delete");
            menu.add(this.getAdapterPosition(), 1, 1, "Synchronize");
            menu.add(this.getAdapterPosition(), 2, 2, "Edit");
        }

    }
}
