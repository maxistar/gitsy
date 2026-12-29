package me.maxistar.gitsy;

import android.content.Context;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.ArrayList;
import java.io.File;
import java.util.List;
import java.util.Set;

public class ProjectViewModel extends ViewModel {
    private final MutableLiveData<List<ProjectModel>> projects;
    private final MutableLiveData<Boolean> projectsLoaded = new MutableLiveData<>(false);
    private final ProjectRepository repository;

    public ProjectViewModel() {
        repository = ProjectRepository.getInstance();
        projects = new MutableLiveData<>();
        projects.setValue(repository.getProjects());
    }

    public void loadProjects(Context context) {
        new Thread(() -> {
            List<ProjectModel> loadedProjects = repository.loadProjects(context);
            projects.postValue(loadedProjects);
            projectsLoaded.postValue(true);
        }).start();
    }

    public LiveData<List<ProjectModel>> getProjects() {
        return projects;
    }

    public LiveData<Boolean> getProjectsLoaded() {
        return projectsLoaded;
    }

    public void addProject(Context context, ProjectModel project) {
        repository.addProject(context, project);
        List<ProjectModel> currentProjects = new ArrayList<>(repository.getProjects());
        projects.setValue(currentProjects);
    }

    public void updateProjects() {
        projects.setValue(new ArrayList<>(repository.getProjects()));
    }

    public void saveProjects(Context context) {
        repository.saveProjects(context);
    }

    public void deleteProject(Context context, int position) {
        List<ProjectModel> currentProjects = new ArrayList<>(repository.getProjects());
        if (position >= 0 && position < currentProjects.size()) {
            if (!repository.deleteProject(context, position))
                android.widget.Toast.makeText(context, R.string.widget_sync_busy, android.widget.Toast.LENGTH_LONG).show();
            projects.setValue(repository.getProjects());
        }
    }

    public void syncProject(Context context, int position) {
        List<ProjectModel> currentProjects = new ArrayList<>(repository.getProjects());
        if (position >= 0 && position < currentProjects.size()) {
            ProjectModel model = currentProjects.get(position);
            requestSynchronization(context, model);
            repository.saveProjects(context);
            projects.setValue(repository.getProjects());
        }
    }

    public void syncAllProjects(Context context) {
        List<ProjectModel> currentProjects = new ArrayList<>(repository.getProjects());
        for (ProjectModel model : currentProjects) {
            requestSynchronization(context, model);
        }
        repository.saveProjects(context);
        projects.setValue(repository.getProjects());
    }


    public void syncProjects(Context context, List<ProjectModel> selectedProjects) {
        for (ProjectModel model : selectedProjects) {
            requestSynchronization(context, model);
        }
        repository.saveProjects(context);
        projects.setValue(repository.getProjects());
    }

    private void requestSynchronization(Context context, ProjectModel model) {
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        String id = model.getFolderName();
        if (!gate.tryAcquire(id)) return;
        try {
            ProjectModel current = repository.findProject(id);
            if (current != null) current.setStatus(statusForRequestedSynchronization(context, current));
        } finally { gate.release(id); }
    }

    public boolean allElementsAreReady() {
        List<ProjectModel> currentProjects = repository.getProjects();
        for (ProjectModel model : currentProjects) {
            if (model.getStatus() == ProjectModel.STATUS_TO_SYNC ||
                    model.getStatus() == ProjectModel.STATUS_SYNC_IN_PROGRESS ||
                    model.getStatus() == ProjectModel.STATUS_CLONING ||
                    model.getStatus() == ProjectModel.STATUS_TO_CLONE) {
                return false;
            }
        }
        return true;
    }

    public boolean workInProgress() {
        return !allElementsAreReady();
    }

    public void resetProjectsStatus(Context applicationContext, Set<String> interruptedProjectIds) {
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        for (String id : interruptedProjectIds) {
            if (!gate.tryAcquire(id, ProjectExecutionGate.Source.RECOVERY)) continue;
            try {
                ProjectModel model = repository.findProject(id);
                if (model != null) model.setStatus(ProjectModel.STATUS_READY);
            } finally {
                gate.release(id);
            }
        }
        repository.saveProjects(applicationContext);
        projects.setValue(repository.getProjects());

    }

    public boolean setProject(ProjectModel project, int editPosition, Context applicationContext) {
        if (!repository.setProject(applicationContext, project, editPosition)) {
            android.widget.Toast.makeText(applicationContext, R.string.widget_sync_busy, android.widget.Toast.LENGTH_LONG).show();
            return false;
        }
        projects.setValue(repository.getProjects()); return true;
    }

    static int statusForRequestedSynchronization(Context context, ProjectModel model) {
        return statusForRequestedSynchronization(context.getFilesDir(), model);
    }

    static int statusForRequestedSynchronization(File filesDirectory, ProjectModel model) {
        return ManualSyncRequest.status(filesDirectory, model);
    }
}
