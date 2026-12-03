package me.maxistar.gitsy;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

public class ProjectRepository {
    private static ProjectRepository instance;

    public static synchronized ProjectRepository getInstance() {
        if (instance == null) {
            instance = new ProjectRepository();
        }
        return instance;
    }

    private ArrayList<ProjectModel> projects;
    private boolean loaded;

    public ProjectRepository() {
        projects = new ArrayList<ProjectModel>();
    }

    public synchronized List<ProjectModel> loadProjects(Context context) {
        // Refresh from disk only when it cannot replace models owned by a running operation.
        if (loaded && ServiceLocator.getInstance().getProjectExecutionGate().hasActiveOperations())
            return new ArrayList<>(projects);
        projects = FileUtils.loadProjects(context);
        loaded = true;
        return new ArrayList<>(projects);
    }

    public synchronized List<ProjectModel> ensureProjectsLoaded(Context context) {
        return loaded ? new ArrayList<>(projects) : loadProjects(context);
    }

    public synchronized List<ProjectModel> getProjects() {
        return new ArrayList<>(projects);
    }

    public synchronized void addProject(Context context, ProjectModel project) {
        projects.add(project);
        saveProjects(context);
    }

    public synchronized boolean setProject(Context context, ProjectModel projectModel, int position) {
        if (position < 0 || position >= projects.size()) return false;
        String id = projects.get(position).getFolderName();
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        if (!gate.tryAcquire(id)) return false;
        try { projects.set(position, projectModel); saveProjects(context); return true; }
        finally { gate.release(id); }
    }

    public synchronized boolean deleteProject(Context context, int position) {
        if (position < 0 || position >= projects.size()) return false;
        String id = projects.get(position).getFolderName();
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        if (!gate.tryAcquire(id)) return false;
        try { projects.remove(position); saveProjects(context); return true; }
        finally { gate.release(id); }
    }

    public synchronized void saveProjects(Context context) {
        FileUtils.saveProjectList(context, projects);
    }

    public synchronized ProjectModel getProject(int position) {
        return projects.get(position);
    }

    public synchronized ProjectModel findProject(String folderName) {
        for (ProjectModel project : projects) {
            if (project.getFolderName().equals(folderName)) return project;
        }
        return null;
    }
}
