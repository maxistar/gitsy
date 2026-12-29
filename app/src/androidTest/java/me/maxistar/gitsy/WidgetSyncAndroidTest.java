package me.maxistar.gitsy;

import android.app.PendingIntent;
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
import java.util.concurrent.atomic.AtomicReference;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WidgetSyncAndroidTest {
    private Context context;
    private WidgetSyncStore store;
    private boolean testDataInitialized;
    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue("WidgetSyncAndroidTest clears app data and must run only on an emulator", isEmulator());
        testDataInitialized = true;
        waitStopped();
        new File(context.getNoBackupFilesDir(), "widget-sync.json").delete();
        store = new WidgetSyncStore(context);
        context.deleteFile("projects.json"); ProjectRepository.getInstance().loadProjects(context);
        new SharedPreferencesStartupSyncSettings(context).save(new StartupSyncSettings(StartupSyncMode.ALWAYS, StartupSyncInterval.ONE_HOUR));
    }
    @After public void tearDown() throws Exception {
        if (!testDataInitialized) return;
        context.stopService(new Intent(context, WidgetSyncService.class)); waitStopped();
        context.deleteFile("projects.json"); ProjectRepository.getInstance().loadProjects(context);
        new SharedPreferencesStartupSyncSettings(context).save(StartupSyncSettings.DEFAULT);
    }
    private ProjectModel project(String id) {
        ProjectModel p = new ProjectModel("https://example.invalid/repo", "user", "secret", "content://missing/tree/root");
        p.folderName = id; p.setStatus(ProjectModel.STATUS_READY);
        ProjectRepository.getInstance().addProject(context, p); return p;
    }
    private boolean isEmulator() {
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE.toLowerCase(java.util.Locale.ROOT);
        String model = Build.MODEL == null ? "" : Build.MODEL.toLowerCase(java.util.Locale.ROOT);
        String fingerprint = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT.toLowerCase(java.util.Locale.ROOT);
        return hardware.contains("ranchu") || hardware.contains("goldfish")
                || model.contains("sdk_gphone") || fingerprint.startsWith("generic");
    }
    @Test public void arrowLoopAndRestingMarkFollowEveryState() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (boolean expanded : new boolean[]{false, true}) {
                WidgetSyncState state = new WidgetSyncState();
                View row = WidgetSyncPresentation.layout(context, state, 1, expanded).apply(context, null);
                android.widget.ProgressBar progress = row.findViewById(R.id.widget_sync_progress);
                android.graphics.drawable.AnimationDrawable loop =
                        (android.graphics.drawable.AnimationDrawable) progress.getIndeterminateDrawable();
                assertFalse(loop.isOneShot());
                int duration = 0;
                for (int i = 0; i < loop.getNumberOfFrames(); i++) duration += loop.getDuration(i);
                assertTrue(Math.abs(duration - 3000) < 100);
                for (WidgetSyncState.Status status : WidgetSyncState.Status.values()) {
                    state.status = status;
                    WidgetSyncPresentation.layout(context, state, 1, expanded).reapply(context, row);
                    boolean running = status == WidgetSyncState.Status.RUNNING;
                    View action = row.findViewById(R.id.widget_sync_action);
                    assertEquals(!running, action.isEnabled());
                    assertTrue(action.getContentDescription().toString().contains(WidgetSyncPresentation.primaryText(context, state)));
                    assertEquals(running ? View.VISIBLE : View.GONE, progress.getVisibility());
                    assertEquals(running ? View.INVISIBLE : View.VISIBLE, row.findViewById(R.id.widget_sync_icon).getVisibility());
                    assertEquals(status == WidgetSyncState.Status.NEVER ? View.GONE : View.VISIBLE,
                            row.findViewById(R.id.widget_sync_badge).getVisibility());
                }
            }
        });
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
                View widget = SyncAllWidgetProvider.views(context, store.read()).apply(context, null);
                screen.setContentView(widget);
                assertTrue(widget.findViewById(R.id.widget_sync_action).hasOnClickListeners());
                assertTrue(widget.findViewById(R.id.widget_sync_status).hasOnClickListeners());
                assertFalse(((TextView) widget.findViewById(R.id.widget_sync_status)).getText().toString().contains("secret"));
                assertTrue(widget.findViewById(R.id.widget_sync_status).getContentDescription().length() > 0);
            });
        }
    }

    @Test public void detailsPendingIntentOptsIntoCreatorBackgroundLaunchOnSupportedAndroid() {
        android.app.ActivityOptions options = SyncAllWidgetProvider.detailsActivityOptions();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            assertNotNull(options);
            assertEquals(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    options.getPendingIntentCreatorBackgroundActivityStartMode());
        } else {
            assertNull(options);
        }
    }

    @Test public void expandedStatusTapOpensDetailsWithoutStartingSynchronization() throws Exception {
        project("details-tap-project");
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        android.app.Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                WidgetSyncDetailsActivity.class.getName(), null, false);
        Intent hostIntent = new Intent(context, MainActivity.class).putExtra(MainActivity.WIDGET_DETAILS, true);
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(hostIntent)) {
            host.onActivity(screen -> {
                WidgetSyncState state = new WidgetSyncState();
                state.status = WidgetSyncState.Status.PARTIAL;
                state.projectIds = java.util.Collections.singletonList("details-tap-project");
                View widget = SyncAllWidgetProvider.views(context, state).apply(context, null);
                screen.setContentView(widget);
                widget.findViewById(R.id.widget_sync_status).performClick();
            });
            android.app.Activity opened = instrumentation.waitForMonitorWithTimeout(monitor, 5000);
            assertNotNull("widget details PendingIntent did not open its activity", opened);
            assertTrue(opened instanceof WidgetSyncDetailsActivity);
            assertFalse(WidgetSyncService.isActive());
            assertEquals(ProjectModel.STATUS_READY,
                    ProjectRepository.getInstance().findProject("details-tap-project").getStatus());
            instrumentation.removeMonitor(monitor);
        }
    }

    @Test public void detailsPendingIntentCanOpenScreenAfterAppMovesToBackground() throws Exception {
        project("background-details-project");
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        android.app.Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                WidgetSyncDetailsActivity.class.getName(), null, false);
        PendingIntent details = SyncAllWidgetProvider.detailsIntent(context, 812);
        assertTrue(instrumentation.getUiAutomation().performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME));
        instrumentation.waitForIdleSync();
        SystemClock.sleep(500);
        try {
            details.send();
        } catch (PendingIntent.CanceledException error) {
            throw new AssertionError("details PendingIntent was canceled", error);
        }
        android.app.Activity opened = instrumentation.waitForMonitorWithTimeout(monitor, 5000);
        assertNotNull("background details PendingIntent did not open its activity", opened);
        assertTrue(opened instanceof WidgetSyncDetailsActivity);
        assertFalse(WidgetSyncService.isActive());
        instrumentation.removeMonitor(monitor);
    }

    @Test public void widgetRefreshAndRestoreDoNotLaunchDetailsActivity() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        android.app.Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                WidgetSyncDetailsActivity.class.getName(), null, false);
        SyncAllWidgetProvider provider = new SyncAllWidgetProvider();
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        provider.onUpdate(context, manager, new int[0]);
        provider.onAppWidgetOptionsChanged(context, manager, 123, new Bundle());
        provider.onRestored(context, new int[]{123}, new int[]{456});
        provider.onReceive(context, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
        instrumentation.waitForIdleSync();
        assertNull("widget lifecycle update or package replacement unexpectedly opened details", monitor.getLastActivity());
        instrumentation.removeMonitor(monitor);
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
            Bundle compact = new Bundle(), expanded = new Bundle();
            compact.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 48);
            compact.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 48);
            compact.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 48);
            compact.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 48);
            expanded.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320);
            expanded.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 320);
            expanded.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240);
            expanded.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 240);
            if (Build.VERSION.SDK_INT >= 31) {
                expanded.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,
                        new java.util.ArrayList<>(java.util.Arrays.asList(new android.util.SizeF(320, 240))));
            }
            manager.updateAppWidgetOptions(first, compact); manager.updateAppWidgetOptions(second, expanded);
            new SyncAllWidgetProvider().onUpdate(context, manager, new int[]{first, second});
            assertEquals(48, manager.getAppWidgetOptions(first).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH));
            assertEquals(320, manager.getAppWidgetOptions(second).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH));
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
                    container.addView(widget, new android.widget.FrameLayout.LayoutParams((int) (220 * density), (int) (WidgetSyncPresentation.height(localized, state, 220) * density)));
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

    @Test public void staleClicksNeverRetryErrorsAndPendingIntentsAreDistinct() {
        WidgetSyncState idle = store.read();
        assertNotEquals(SyncAllWidgetProvider.syncIntent(context, 1, idle), SyncAllWidgetProvider.syncIntent(context, 2, idle));
        assertNotEquals(SyncAllWidgetProvider.detailsIntent(context, 1), SyncAllWidgetProvider.detailsIntent(context, 2));
        assertTrue(SyncAllWidgetProvider.requestRendered(context, idle.runId, () -> true,
                command -> { throw new IllegalStateException("rejected"); }));
        String failedRun = store.read().runId;
        assertFalse(SyncAllWidgetProvider.requestRendered(context, idle.runId, () -> true, command -> fail("stale launch")));
        assertFalse(SyncAllWidgetProvider.requestRendered(context, failedRun, () -> true, command -> fail("error retry")));
        assertEquals(failedRun, store.read().runId);
    }

    @Test public void offlineWidgetActionRetriesExplicitlyAndRejectsStaleOrDuplicateRuns() {
        ProjectModel p = project("offline-retry-project");
        String first = store.begin(1);
        store.projects(first, java.util.Collections.singletonList(p.folderName));
        store.finish(first, WidgetSyncState.Status.OFFLINE, 2);

        AtomicBoolean launched = new AtomicBoolean();
        assertTrue(SyncAllWidgetProvider.requestRendered(context, first, () -> false,
                command -> launched.set(true)));
        assertFalse(launched.get());
        WidgetSyncState stillOffline = store.read();
        assertEquals(WidgetSyncState.Status.OFFLINE, stillOffline.status);
        assertNotEquals(first, stillOffline.runId);
        assertEquals(ProjectModel.STATUS_READY, p.getStatus());
        assertFalse(SyncAllWidgetProvider.requestRendered(context, first, () -> true,
                command -> fail("stale offline action must not launch")));

        AtomicReference<Intent> command = new AtomicReference<>();
        String offlineRun = stillOffline.runId;
        assertTrue(SyncAllWidgetProvider.requestRendered(context, offlineRun, () -> true,
                command::set));
        assertNotNull(command.get());
        String activeRun = store.read().runId;
        assertEquals(WidgetSyncState.Status.RUNNING, store.read().status);
        assertNotEquals(offlineRun, activeRun);
        assertEquals(activeRun, command.get().getStringExtra(WidgetSyncService.RUN_ID));
        assertFalse(SyncAllWidgetProvider.requestRendered(context, offlineRun, () -> true,
                ignored -> fail("stale offline action must not start another run")));
        assertFalse(SyncAllWidgetProvider.requestRendered(context, activeRun, () -> true,
                ignored -> fail("duplicate run must not launch")));
        store.finish(activeRun, WidgetSyncState.Status.INTERRUPTED, 3);
    }

    @Test public void explicitRetryIsAvailableWithoutStartingOnOpen() throws Exception {
        project("retry-project");
        String id = store.begin(1); store.finish(id, WidgetSyncState.Status.OFFLINE, 2);
        try (ActivityScenario<WidgetSyncDetailsActivity> details = ActivityScenario.launch(WidgetSyncDetailsActivity.class)) {
            details.onActivity(screen -> {
                assertEquals(id, store.read().runId);
                View retry = screen.findViewById(R.id.widget_retry);
                assertNotNull(retry); assertTrue(retry.isEnabled());
            });
            ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
            assertTrue(gate.tryAcquire("retry-project"));
            try {
                onView(withText(R.string.widget_retry)).perform(click());
                awaitTerminal(); waitStopped();
                assertNotEquals(id, store.read().runId);
                assertEquals(WidgetSyncState.Status.PARTIAL, store.read().status);
                assertEquals("busy", store.read().items.get(0).reason);
            } finally { gate.release("retry-project"); }
        }
    }

    @Test public void adaptiveStatesLocalesAndLargeFontHaveVisibleTargets() throws Exception {
        for (String language : new String[]{"en", "ru", "de", "it"}) {
            android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
            config.setLocale(new java.util.Locale(language)); config.fontScale = 1.5f;
            Context localized = context.createConfigurationContext(config);
            for (WidgetSyncState.Status status : new WidgetSyncState.Status[]{WidgetSyncState.Status.NEVER,
                    WidgetSyncState.Status.RUNNING, WidgetSyncState.Status.SUCCESS, WidgetSyncState.Status.ATTENTION}) {
                WidgetSyncState state = new WidgetSyncState(); state.status = status;
                state.projectIds = java.util.Arrays.asList("a", "b", "c"); state.lastSuccess = System.currentTimeMillis();
                state.items.add(new WidgetSyncState.Item("a", WidgetSyncState.Outcome.SUCCESS, "none"));
                try (ActivityScenario<WidgetSyncDetailsActivity> activity = ActivityScenario.launch(WidgetSyncDetailsActivity.class)) {
                    activity.onActivity(screen -> {
                        try {
                            java.lang.reflect.Field field = WidgetSyncDetailsActivity.class.getDeclaredField("handler");
                            field.setAccessible(true); ((Handler) field.get(screen)).removeCallbacksAndMessages(null);
                        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                        float density = localized.getResources().getDisplayMetrics().density;
                        android.widget.LinearLayout column = new android.widget.LinearLayout(localized);
                        column.setOrientation(android.widget.LinearLayout.VERTICAL);
                        column.setPadding((int)(16*density), (int)(80*density), 0, 0);
                        View compact = SyncAllWidgetProvider.viewsForSize(localized, state, 1, 48, 48).apply(localized, null);
                        assertNull(compact.findViewById(R.id.widget_sync_status));
                        assertEquals(status != WidgetSyncState.Status.RUNNING, compact.findViewById(R.id.widget_sync_action).isEnabled());
                        assertEquals(status == WidgetSyncState.Status.RUNNING ? View.VISIBLE : View.GONE,
                                compact.findViewById(R.id.widget_sync_progress).getVisibility());
                        assertEquals(status == WidgetSyncState.Status.RUNNING || status == WidgetSyncState.Status.SUCCESS || status == WidgetSyncState.Status.ATTENTION ? View.VISIBLE : View.GONE,
                                compact.findViewById(R.id.widget_sync_badge).getVisibility());
                        column.addView(compact, new android.widget.LinearLayout.LayoutParams((int)(48*density), (int)(48*density)));
                        float height = WidgetSyncPresentation.height(localized, state, 240);
                        View expanded = SyncAllWidgetProvider.viewsForSize(localized, state, 2, 240, height).apply(localized, null);
                        assertNotNull(expanded.findViewById(R.id.widget_sync_status));
                        column.addView(expanded, new android.widget.LinearLayout.LayoutParams((int)(240*density), (int)Math.ceil(height*density)));
                        screen.setContentView(column);
                    });
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(400);
                    activity.onActivity(screen -> {
                        TextView text = screen.findViewById(R.id.widget_sync_status);
                        assertTrue(text.getHeight() >= 48 * localized.getResources().getDisplayMetrics().density);
                        assertTrue(language + " " + status + " actual=" + text.getLayout().getHeight() + " available=" + (text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom()) + " textSize=" + text.getTextSize(), text.getLayout().getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom());
                    });
                    if (Build.VERSION.SDK_INT >= 29) {
                        android.graphics.Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
                        ContentValues values = new ContentValues();
                        values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "compact-" + language + "-" + status + ".png");
                        values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                        values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GitSyCompactChecks");
                        android.net.Uri uri = context.getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                        try (java.io.OutputStream output = context.getContentResolver().openOutputStream(uri)) {
                            assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                        }
                        screenshot.recycle();
                    }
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
