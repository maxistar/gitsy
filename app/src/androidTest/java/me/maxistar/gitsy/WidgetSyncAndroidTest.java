package me.maxistar.gitsy;

import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.view.View;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WidgetSyncAndroidTest {
    private Context context;
    private WidgetSyncStore store;
    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        waitStopped();
        new File(context.getNoBackupFilesDir(), "widget-sync.json").delete();
        store = new WidgetSyncStore(context);
        context.deleteFile("projects.json"); ProjectRepository.getInstance().loadProjects(context);
        new SharedPreferencesStartupSyncSettings(context).save(new StartupSyncSettings(StartupSyncMode.ALWAYS, StartupSyncInterval.ONE_HOUR));
    }
    @After public void tearDown() throws Exception {
        context.stopService(new Intent(context, WidgetSyncService.class)); waitStopped();
        context.deleteFile("projects.json"); ProjectRepository.getInstance().loadProjects(context);
        new SharedPreferencesStartupSyncSettings(context).save(StartupSyncSettings.DEFAULT);
    }
    private ProjectModel project(String id) {
        ProjectModel p = new ProjectModel("https://example.invalid/repo", "user", "secret", "content://missing/tree/root");
        p.folderName = id; p.setStatus(ProjectModel.STATUS_READY);
        ProjectRepository.getInstance().addProject(context, p); return p;
    }
    @Test public void offlineAndRejectedRequestsDoNotStartWorkOrChangeProjects() {
        ProjectModel p = project("offline-project"); AtomicBoolean launched = new AtomicBoolean();
        SyncAllWidgetProvider.request(context, () -> false, command -> launched.set(true));
        assertFalse(launched.get()); assertEquals(WidgetSyncState.Status.OFFLINE, store.read().status);
        assertEquals(ProjectModel.STATUS_READY, p.getStatus());
        SyncAllWidgetProvider.request(context, () -> true, command -> { throw new IllegalStateException("secret launch error"); });
        assertEquals(WidgetSyncState.Status.START_FAILED, store.read().status);
        assertEquals(0, store.read().lastSuccess);
    }
    @Test public void duplicateTapsAndLauncherUpdatesDoNotQueueMoreRuns() {
        AtomicBoolean launched = new AtomicBoolean();
        SyncAllWidgetProvider.request(context, () -> true, command -> launched.set(true));
        assertTrue(launched.get()); String id = store.read().runId;
        SyncAllWidgetProvider.request(context, () -> true, command -> fail("duplicate launch"));
        new SyncAllWidgetProvider().onUpdate(context, AppWidgetManager.getInstance(context), new int[0]);
        new SyncAllWidgetProvider().onRestored(context, new int[0], new int[0]);
        assertEquals(id, store.read().runId);
        store.finish(id, WidgetSyncState.Status.INTERRUPTED, 2);
    }
    @Test public void realForegroundServiceIsNonStickyAndSkipsBusyProjectWithoutOpeningActivity() throws Exception {
        ProjectModel p = project("busy-project");
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        assertTrue(gate.tryAcquire(p.folderName));
        String notificationOp = shellOutput("cmd appops get " + context.getPackageName() + " POST_NOTIFICATION");
        java.util.regex.Matcher mode = java.util.regex.Pattern.compile("POST_NOTIFICATION: (allow|deny|ignore|default|foreground)").matcher(notificationOp);
        String previousMode = mode.find() ? mode.group(1) : "default";
        // Blocking delivery through AppOps does not kill the instrumented process like permission revocation can.
        shell("cmd appops set " + context.getPackageName() + " POST_NOTIFICATION ignore");
        // Clear only the repository cache to exercise the service's persisted-project cold load.
        java.lang.reflect.Field singleton = ProjectRepository.class.getDeclaredField("instance");
        singleton.setAccessible(true); singleton.set(null, new ProjectRepository());
        try {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().adoptShellPermissionIdentity(
                    "android.permission.START_FOREGROUND_SERVICES_FROM_BACKGROUND");
            try {
                SyncAllWidgetProvider.request(context, () -> true, command -> ContextCompat.startForegroundService(context, command));
                awaitTerminal(); waitStopped();
            } finally { InstrumentationRegistry.getInstrumentation().getUiAutomation().dropShellPermissionIdentity(); }
            assertEquals(WidgetSyncState.Status.PARTIAL, store.read().status);
            assertEquals("busy", store.read().items.get(0).reason);
            assertEquals(ProjectModel.STATUS_READY, p.getStatus());
            assertFalse(ProjectService.started);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> new ProjectViewModel().syncAllProjects(context));
            ProjectModel loaded = ProjectRepository.getInstance().findProject(p.folderName);
            assertEquals(ProjectModel.STATUS_READY, loaded.getStatus());
            assertSame(loaded, ProjectRepository.getInstance().loadProjects(context).get(0));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> assertTrue(
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).isEmpty()));
            assertFalse(ProjectRepository.getInstance().setProject(context, projectReplacement(p), 0));
            assertFalse(ProjectRepository.getInstance().deleteProject(context, 0));
        } finally {
            gate.release(p.folderName);
            shell("cmd appops set " + context.getPackageName() + " POST_NOTIFICATION " + previousMode);
        }
    }
    @Test public void persistedSummaryIsExcludedFromBackupAndReconcilesProcessLoss() throws Exception {
        String id = store.begin(1);
        File file = new File(context.getNoBackupFilesDir(), "widget-sync.json");
        assertTrue(file.isFile());
        com.google.gson.JsonObject json = new com.google.gson.Gson().fromJson(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), com.google.gson.JsonObject.class);
        json.addProperty("owner", "previous-process"); Files.write(file.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(WidgetSyncState.Status.INTERRUPTED, new WidgetSyncStore(context).read().status);
        assertFalse(new WidgetSyncStore(context).isRunning(id));
    }
    @Test public void detailsAndOpenProjectsDoNotStartStartupSynchronization() throws Exception {
        project("details-project");
        try (ActivityScenario<WidgetSyncDetailsActivity> details = ActivityScenario.launch(WidgetSyncDetailsActivity.class)) {
            onView(withText(R.string.widget_sync_open)).perform(click());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertFalse(ProjectService.started);
            assertEquals(ProjectModel.STATUS_READY, ProjectRepository.getInstance().getProject(0).getStatus());
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (android.app.Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                    if (activity instanceof MainActivity) activity.finish();
            });
        }
    }
    @Test public void widgetRemoteViewsHaveSeparateUsableActionsAndSafeStatus() {
        try (ActivityScenario<WidgetSyncDetailsActivity> activity = ActivityScenario.launch(WidgetSyncDetailsActivity.class)) {
            activity.onActivity(screen -> {
                View widget = SyncAllWidgetProvider.views(context, store.read()).apply(screen, null);
                screen.setContentView(widget);
                assertTrue(widget.findViewById(R.id.widget_sync_action).hasOnClickListeners());
                assertTrue(widget.findViewById(R.id.widget_sync_status).hasOnClickListeners());
                assertFalse(((TextView) widget.findViewById(R.id.widget_sync_status)).getText().toString().contains("secret"));
                assertTrue(widget.findViewById(R.id.widget_sync_status).getContentDescription().length() > 0);
            });
        }
    }
    @Test public void twoInstalledWidgetInstancesRenderWithoutStartingWork() throws Exception {
        AppWidgetHost host = new AppWidgetHost(context, 7319);
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        android.content.ComponentName provider = new android.content.ComponentName(context, SyncAllWidgetProvider.class);
        int first = host.allocateAppWidgetId(), second = host.allocateAppWidgetId();
        InstrumentationRegistry.getInstrumentation().getUiAutomation().adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET");
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(first, provider));
            assertTrue(manager.bindAppWidgetIdIfAllowed(second, provider));
            new SyncAllWidgetProvider().onUpdate(context, manager, new int[]{first, second});
            assertNotNull(manager.getAppWidgetInfo(first)); assertNotNull(manager.getAppWidgetInfo(second));
            assertEquals(WidgetSyncState.Status.NEVER, store.read().status);
            assertNotEquals(first, second);
        } finally {
            host.deleteAppWidgetId(first); host.deleteAppWidgetId(second);
            InstrumentationRegistry.getInstrumentation().getUiAutomation().dropShellPermissionIdentity();
        }
    }

    @Test public void minimumSizeAndLargeLocalizedTextKeepBothActionsVisible() throws Exception {
        for (String language : new String[]{"en", "ru", "de", "it"}) {
            android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
            config.setLocale(new java.util.Locale(language)); config.fontScale = 1.3f;
            Context localized = context.createConfigurationContext(config);
            try (ActivityScenario<WidgetSyncDetailsActivity> activity = ActivityScenario.launch(WidgetSyncDetailsActivity.class)) {
                activity.onActivity(screen -> {
                    // This Activity is only a RemoteViews test host here; freeze its own details refresh.
                    try {
                        java.lang.reflect.Field field = WidgetSyncDetailsActivity.class.getDeclaredField("handler");
                        field.setAccessible(true);
                        ((Handler) field.get(screen)).removeCallbacksAndMessages(null);
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                    WidgetSyncState state = new WidgetSyncState(); state.status = WidgetSyncState.Status.ATTENTION;
                    state.lastSuccess = System.currentTimeMillis();
                    state.projectIds = java.util.Arrays.asList("a", "b", "c");
                    state.items.add(new WidgetSyncState.Item("a", WidgetSyncState.Outcome.SUCCESS, "none"));
                    View widget = SyncAllWidgetProvider.views(localized, state).apply(localized, null);
                    android.widget.FrameLayout container = new android.widget.FrameLayout(screen);
                    float density = context.getResources().getDisplayMetrics().density;
                    container.setPadding((int) (16 * density), (int) (120 * density), 0, 0);
                    container.addView(widget, new android.widget.FrameLayout.LayoutParams((int) (220 * density), (int) (180 * density)));
                    screen.setContentView(container);
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                activity.onActivity(screen -> {
                    View action = screen.findViewById(R.id.widget_sync_action);
                    TextView status = screen.findViewById(R.id.widget_sync_status);
                    assertTrue(action.getHeight() >= 48 * context.getResources().getDisplayMetrics().density);
                    assertTrue(status.getHeight() >= 48 * context.getResources().getDisplayMetrics().density);
                    assertTrue(status.getLayout().getHeight() <= status.getHeight() - status.getCompoundPaddingTop() - status.getCompoundPaddingBottom());
                });
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    android.graphics.Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
                    assertNotNull(screenshot);
                    ContentValues values = new ContentValues();
                    values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "gitsy-widget-" + language + ".png");
                    values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GitSyWidgetChecks");
                    android.net.Uri uri = context.getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    try (java.io.OutputStream output = context.getContentResolver().openOutputStream(uri)) {
                        assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                    }
                    screenshot.recycle();
                }
            }
        }
    }

    private void shell(String command) throws Exception { shellOutput(command); }
    private String shellOutput(String command) throws Exception {
        try (ParcelFileDescriptor descriptor = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
             java.io.InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
             java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[512]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString("UTF-8");
        }
    }

    private ProjectModel projectReplacement(ProjectModel p) {
        ProjectModel replacement = new ProjectModel(p.repoUrl, "new", "new-secret", p.folderUri);
        replacement.folderName = p.folderName; return replacement;
    }
    private void awaitTerminal() throws Exception {
        long end = SystemClock.elapsedRealtime() + 15000;
        while (store.read().status == WidgetSyncState.Status.RUNNING && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50);
        assertNotEquals(WidgetSyncState.Status.RUNNING, store.read().status);
    }
    private void waitStopped() throws Exception {
        long end = SystemClock.elapsedRealtime() + 15000;
        while (WidgetSyncService.isActive() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50);
        assertFalse(WidgetSyncService.isActive());
    }
}
