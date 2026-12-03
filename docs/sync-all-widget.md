# Home-screen synchronization widget

Add **GitSy synchronization** from your launcher's Widgets menu. The widget has no configuration screen and always targets all configured projects, like the app's manual sync-all command. It can recover a missing local clone through the existing clone flow.

Tap **Synchronize all** to start without opening GitSy. Startup-sync mode and staleness settings do not filter this explicit request. Repeated taps while it is active do not queue another batch. A project already running in the app or scheduler is skipped for this batch and is not counted as successful. Editing or deleting a project currently executing is blocked until it finishes.

The status area is a separate button for details. With no projects, it opens project setup. Otherwise details list safe outcome categories and links to projects and SSH settings. Viewing results does not start synchronization. To inspect an unknown SSH host fingerprint, open projects and explicitly synchronize that project in the app; the normal trust prompt then applies. Changed host keys are never accepted automatically. Folder access and credentials can be corrected in project settings, then synchronization can be requested again.

During execution GitSy uses a foreground data-sync service and a partial wake lock. Android may hide notification delivery when notifications are disabled; the widget still displays progress and results. The service is non-sticky, has a ten-minute execution watchdog, and uses bounded Git transport timeouts. Interruption is shown as interruption rather than success. Java thread interruption cannot instantly stop every filesystem operation; the project gate remains held until its worker actually exits.

Without a network connection, the request shows **No connection** and is not deferred. Tap again after connectivity returns. A private-network Git server does not require public-internet validation. Existing scheduled synchronization remains independent of widget requests.

The last complete-widget-sync time advances only when every project selected for that batch finishes successfully. Partial failures, attention, busy/removed projects, empty requests and interruptions preserve the previous success time. All widget instances show the same batch summary. A newly started process marks an abandoned run interrupted and never retries it automatically.

The summary contains project IDs and safe outcome codes, not credentials, repository URLs or raw exception messages. It is stored under Android's no-backup directory. No project, credential or schedule migration is required. Adding, restoring, resizing, updating or removing a widget does not itself start a synchronization. Removing the last widget does not abort an already accepted explicit run.

The native RemoteViews layout declares a minimum of 220 × 180 dp with separate 48 dp touch targets; Pixel Launcher displays it as a 3 × 3 widget on the tested phone configuration. Both actions were checked with 1.3× font scale in English, German, Italian and Russian. Launcher cell sizes vary.
