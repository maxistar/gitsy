package me.maxistar.gitsy;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SyncAllActionTest {
    private Context context;
    private ProjectExecutionGate gate;
    @Before public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        gate = ServiceLocator.getInstance().getProjectExecutionGate();
        context.deleteFile("projects.json"); ProjectRepository.getInstance().loadProjects(context);
        new SharedPreferencesStartupSyncSettings(context).save(new StartupSyncSettings(StartupSyncMode.NEVER, StartupSyncInterval.ONE_HOUR));
    }
    @After public void tearDown() {
        gate.release("action-test");
        new SharedPreferencesStartupSyncSettings(context).save(StartupSyncSettings.DEFAULT);
    }
    private ActivityScenario<MainActivity> launch() {
        return ActivityScenario.launch(new Intent(context, MainActivity.class).putExtra(MainActivity.WIDGET_DETAILS, true));
    }
    @Test public void visibleIdleActionHasAccessibleLabelAnd48dpTarget() {
        try (ActivityScenario<MainActivity> scenario = launch()) {
            scenario.onActivity(activity -> {
                View action = activity.findViewById(R.id.syncAllAction);
                assertNotNull(action); assertEquals(View.VISIBLE, action.getVisibility()); assertTrue(action.isEnabled());
                assertEquals(activity.getString(R.string.SyncAll), action.getContentDescription());
                assertEquals(0f, action.getRotation(), 0f);
                assertTrue(action.getWidth() >= 48 * activity.getResources().getDisplayMetrics().density);
                assertTrue(action.getHeight() >= 48 * activity.getResources().getDisplayMetrics().density);
            });
        }
    }
    @Test public void gateFailureStopsIndicatorAndPreventsDuplicateDispatch() throws Exception {
        try (ActivityScenario<MainActivity> scenario = launch()) {
            assertTrue(gate.tryAcquire("action-test"));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                View action = activity.findViewById(R.id.syncAllAction);
                assertFalse(action.isEnabled());
                assertEquals(activity.getString(R.string.sync_all_running), action.getContentDescription());
                action.performClick();
                assertFalse(ProjectService.started);
            });
            SystemClock.sleep(120);
            scenario.onActivity(activity -> {
                if (android.animation.ValueAnimator.areAnimatorsEnabled())
                    assertTrue(activity.findViewById(R.id.syncAllAction).getRotation() > 0);
            });
            gate.release("action-test");
            try {
                gate.runIfAvailable("action-test", null, () -> { throw new Exception("simulated failure"); });
                fail();
            } catch (Exception expected) { }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                View action = activity.findViewById(R.id.syncAllAction);
                assertTrue(action.isEnabled()); assertEquals(0f, action.getRotation(), 0f);
                assertEquals(activity.getString(R.string.SyncAll), action.getContentDescription());
            });
        }
    }
    @Test public void recreationAndForegroundReturnReflectWorkWithoutRetainingOldAnimator() {
        try (ActivityScenario<MainActivity> scenario = launch()) {
            assertTrue(gate.tryAcquire("action-test"));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            final View[] oldView = new View[1];
            scenario.onActivity(activity -> oldView[0] = activity.findViewById(R.id.syncAllAction));
            scenario.moveToState(Lifecycle.State.CREATED);
            assertEquals(0f, oldView[0].getRotation(), 0f);
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.recreate();
            scenario.onActivity(activity -> {
                View current = activity.findViewById(R.id.syncAllAction);
                assertNotSame(oldView[0], current); assertFalse(current.isEnabled());
            });
            assertEquals(0f, oldView[0].getRotation(), 0f);
            scenario.moveToState(Lifecycle.State.CREATED);
            gate.release("action-test");
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.onActivity(activity -> assertTrue(activity.findViewById(R.id.syncAllAction).isEnabled()));
            assertFalse(ProjectService.started);
        }
    }
    @Test public void lightAndDarkThemesShowTheSameAccessibleRefreshAction() throws Exception {
        int original = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode();
        try {
            for (int mode : new int[]{androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
                    androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES}) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(mode));
                try (ActivityScenario<MainActivity> scenario = launch()) {
                    scenario.onActivity(activity -> {
                        android.widget.ImageButton action = activity.findViewById(R.id.syncAllAction);
                        assertNotNull(action.getDrawable()); assertTrue(action.isShown()); assertTrue(action.isEnabled());
                    });
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    // Allow the Activity window transition to reach the compositor before capture.
                    SystemClock.sleep(400);
                    android.graphics.Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
                    android.content.ContentValues values = new android.content.ContentValues();
                    values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                            mode == androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO ? "sync-all-light.png" : "sync-all-dark.png");
                    values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GitSyRefreshChecks");
                    android.net.Uri uri = context.getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    try (java.io.OutputStream output = context.getContentResolver().openOutputStream(uri)) {
                        assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                    }
                    screenshot.recycle();
                }
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(original));
        }
    }

}
