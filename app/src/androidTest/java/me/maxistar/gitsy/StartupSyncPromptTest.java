package me.maxistar.gitsy;

import android.content.Context;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.ViewInteraction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.hamcrest.Matcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertEquals;

@RunWith(AndroidJUnit4.class)
public class StartupSyncPromptTest {
    private Context context;

    private static final class MemoryBackend implements WidgetSyncStore.Backend {
        private String value;
        @Override public String read() { return value; }
        @Override public void write(String value) { this.value = value; }
    }

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        repository().save(new StartupSyncSettings(
                StartupSyncMode.ASK_IF_STALE, StartupSyncInterval.ONE_HOUR));
        ArrayList<ProjectModel> projects = new ArrayList<>();
        ProjectModel project = new ProjectModel(
                "https://example.invalid/notes.git", "user", "token", "content://notes");
        project.folderName = "prompt-project";
        project.setStatus(ProjectModel.STATUS_READY);
        project.setLastSync(0);
        projects.add(project);
        FileUtils.saveProjectList(context, projects);
        ServiceLocator.getInstance().replaceStartupSyncSessionForTests(new StartupSyncSession());
        ProjectService.started = false;
    }

    @After
    public void tearDown() {
        context.deleteFile("projects.json");
        context.getSharedPreferences(
                SharedPreferencesStartupSyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    @Test
    public void recreationKeepsOnePromptAndAcceptWithoutRememberKeepsAsk() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            onPromptView(withText(R.string.startup_sync_prompt_title)).check(matches(isDisplayed()));
            onPromptView(withId(R.id.startup_sync_remember_choice)).check(matches(not(isChecked())));
            scenario.recreate();
            onPromptView(withText(R.string.startup_sync_prompt_title)).check(matches(isDisplayed()));
            makePendingProjectIneligible(scenario);
            onPromptView(withText(R.string.startup_sync_prompt_synchronize)).perform(click());
            assertEquals(StartupSyncMode.ASK_IF_STALE, repository().load().getMode());
        }
    }

    @Test
    public void rememberedAcceptChangesModeToIfStale() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            onPromptView(withText(R.string.startup_sync_prompt_title)).check(matches(isDisplayed()));
            onPromptView(withId(R.id.startup_sync_remember_choice)).perform(click());
            makePendingProjectIneligible(scenario);
            onPromptView(withText(R.string.startup_sync_prompt_synchronize)).perform(click());
            assertEquals(StartupSyncMode.IF_STALE, repository().load().getMode());
            assertEquals(StartupSyncInterval.ONE_HOUR, repository().load().getInterval());
        }
    }

    @Test
    public void rememberedDeclineChangesModeToNever() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onPromptView(withText(R.string.startup_sync_prompt_title)).check(matches(isDisplayed()));
            onPromptView(withId(R.id.startup_sync_remember_choice)).perform(click());
            onPromptView(withText(R.string.startup_sync_prompt_not_now)).perform(click());
            assertEquals(StartupSyncMode.NEVER, repository().load().getMode());
            assertEquals(StartupSyncInterval.ONE_HOUR, repository().load().getInterval());
        }
    }

    @Test
    public void dismissActsAsUnrememberedDecline() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onPromptView(withText(R.string.startup_sync_prompt_title)).check(matches(isDisplayed()));
            pressBack();
            assertEquals(StartupSyncMode.ASK_IF_STALE, repository().load().getMode());
        }
    }

    @Test
    public void liveWidgetOperationDoesNotShowRecoveryWarningAfterActivityLaunch() throws Exception {
        ArrayList<ProjectModel> projects = new ArrayList<>();
        ProjectModel active = project("prompt-project", ProjectModel.STATUS_SYNC_IN_PROGRESS);
        projects.add(active);
        FileUtils.saveProjectList(context, projects);
        ProjectRepository.getInstance().loadProjects(context);

        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        WidgetSyncStore store = new WidgetSyncStore(new MemoryBackend(), "test-process");
        String runId = store.begin(System.currentTimeMillis());
        CountDownLatch executing = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        WidgetSyncBatch batch = new WidgetSyncBatch(store, gate, new WidgetSyncBatch.Projects() {
            @Override public java.util.List<String> load() { return Collections.singletonList(active.getFolderName()); }
            @Override public ProjectModel find(String id) { return ProjectRepository.getInstance().findProject(id); }
        }, project -> {
            executing.countDown();
            if (!finish.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
            return new WidgetSyncState.Item(project.getFolderName(), WidgetSyncState.Outcome.SUCCESS, "none");
        });
        Thread widgetRun = new Thread(() -> batch.run(runId, () -> true, () -> false, () -> {}));
        widgetRun.start();
        try {
            org.junit.Assert.assertTrue(executing.await(5, TimeUnit.SECONDS));
            try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
                // No dialog root exists on success. Restricting this lookup to isDialog()
                // makes Espresso wait for the very window that must be absent.
                onView(withText(R.string.application_was_stopped)).check(doesNotExist());
                assertEquals(ProjectModel.STATUS_SYNC_IN_PROGRESS,
                        ProjectRepository.getInstance().findProject(active.getFolderName()).getStatus());
            }
        } finally {
            finish.countDown();
            widgetRun.join(5000);
        }
    }

    @Test
    public void staleOperationShowsRecoveryAndResetsOnlyInactiveProjects() {
        ArrayList<ProjectModel> projects = new ArrayList<>();
        ProjectModel active = project("active-project", ProjectModel.STATUS_SYNC_IN_PROGRESS);
        ProjectModel interrupted = project("interrupted-project", ProjectModel.STATUS_TO_SYNC);
        projects.add(active); projects.add(interrupted);
        FileUtils.saveProjectList(context, projects);
        ProjectRepository.getInstance().loadProjects(context);

        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        gate.beginBatch("live-widget-test", ProjectExecutionGate.Source.WIDGET);
        gate.setBatchProjects("live-widget-test", Collections.singleton(active.getFolderName()));
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withText(R.string.application_was_stopped)).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(R.string.application_recovery_reset)).inRoot(isDialog()).perform(click());
            assertEquals(ProjectModel.STATUS_SYNC_IN_PROGRESS,
                    ProjectRepository.getInstance().findProject(active.getFolderName()).getStatus());
            assertEquals(ProjectModel.STATUS_READY,
                    ProjectRepository.getInstance().findProject(interrupted.getFolderName()).getStatus());
        } finally {
            gate.finishBatch("live-widget-test");
        }
    }

    private void makePendingProjectIneligible(ActivityScenario<MainActivity> scenario) {
        scenario.onActivity(activity -> ProjectRepository.getInstance().getProjects().get(0)
                .setStatus(ProjectModel.STATUS_SYNC_IN_PROGRESS));
    }

    private ProjectModel project(String id, int status) {
        ProjectModel project = new ProjectModel(
                "https://example.invalid/notes.git", "user", "token", "content://notes");
        project.folderName = id;
        project.setStatus(status);
        project.setLastSync(0);
        return project;
    }

    private SharedPreferencesStartupSyncSettings repository() {
        return new SharedPreferencesStartupSyncSettings(context);
    }

    private ViewInteraction onPromptView(Matcher<View> matcher) {
        return onView(matcher).inRoot(isDialog());
    }
}
