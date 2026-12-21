import Foundation
import UserNotifications
import BackgroundTasks
import GFCore

/// Checks each child's phone for the same two warning signs Android's `DeviceWatchWorker` watches
/// for, and shows a local notification when one first appears: the phone has gone quiet for
/// longer than normal (nothing left to report usually means it was turned off or uninstalled), or
/// it says one of its own permission switches is off.
///
/// **Honest limit, unlike Android's version**: Android's WorkManager can reliably run this roughly
/// every 15 minutes even while the app is closed. iOS has no equivalent guarantee without a paid
/// Apple Developer account and push notifications (out of scope for now — see ios/README.md).
/// This uses `BGAppRefreshTask`, which iOS runs at its own discretion — often only while the phone
/// is idle, charging and on Wi-Fi, sometimes far less often than every 15 minutes, and not at all
/// if the app is rarely opened. It also runs the same check every time the app comes to the
/// foreground, which is the one time this is dependable. Never tell the parent this checks "every
/// 15 minutes" the way Android's README can — iOS cannot promise that.
enum DeviceWatch {
    static let taskIdentifier = "com.guardianflow.parent.devicewatch"
    private static let notifCategory = "gf_device_alert"
    private static let stateKey = "gf_parent_watch_state"
    private static let silentForGoneSeconds: TimeInterval = 40 * 60

    /// Call once, early in app launch, before the app finishes launching the scene.
    static func registerBackgroundTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskIdentifier, using: nil) { task in
            guard let task = task as? BGAppRefreshTask else { task.setTaskCompleted(success: false); return }
            handle(task)
        }
    }

    /// Safe to call every time the app is about to leave the foreground - iOS keeps only one
    /// pending request per identifier, so this just refreshes the earliest-possible run time.
    static func scheduleNext() {
        let request = BGAppRefreshTaskRequest(identifier: taskIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    private static func handle(_ task: BGAppRefreshTask) {
        scheduleNext()
        let work = Task {
            await runCheck()
            task.setTaskCompleted(success: true)
        }
        task.expirationHandler = { work.cancel() }
    }

    /// Runs the same check Android's worker does. Safe to call from the foreground too (e.g. on
    /// app launch) - that is in fact the one time on iOS this is dependable.
    static func runCheck(client: SupabaseClient? = nil) async {
        guard let client = client ?? currentClient(), await client.hasSession else { return }
        let family = ParentFamily(client: client)
        guard case .ok(let devices) = await family.devices() else { return }
        let defaults = UserDefaults.standard
        var state = (defaults.dictionary(forKey: stateKey) as? [String: Bool]) ?? [:]
        let now = Date()
        for device in devices where !device.isPending {
            let silentFor = device.lastSeen.map { now.timeIntervalSince($0) } ?? .greatestFiniteMagnitude
            let looksGone = silentFor > silentForGoneSeconds
            let switchesOff = device.switchesOk == false
            let concerning = looksGone || switchesOff
            let wasConcerning = state["bad_\(device.id)"] ?? false
            if concerning && !wasConcerning {
                let why = looksGone
                    ? "has gone quiet — it may have been turned off or uninstalled"
                    : "has a switch turned off"
                await notify(deviceName: device.name, why: why)
            }
            state["bad_\(device.id)"] = concerning
        }
        defaults.set(state, forKey: stateKey)
    }

    private static func notify(deviceName: String, why: String) async {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else { return }
        let content = UNMutableNotificationContent()
        content.title = "\(deviceName) needs attention"
        content.body = "\(deviceName) \(why)."
        content.sound = .default
        content.categoryIdentifier = notifCategory
        let request = UNNotificationRequest(identifier: "gf_device_\(deviceName.hashValue)", content: content, trigger: nil)
        try? await center.add(request)
    }

    /// Asks the person to allow notifications, if they haven't been asked yet. Call this once,
    /// e.g. right after the setup wizard finishes - never silently, and never more than once per
    /// install (iOS only shows its own system prompt the first time either way).
    static func requestNotificationPermissionIfNeeded() async {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        guard settings.authorizationStatus == .notDetermined else { return }
        _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
    }

    /// The app has no app-delegate hook here to reach the already-constructed client through, so
    /// this reads the same Supabase config and session store the rest of the app uses and makes
    /// its own short-lived client for this one background check.
    private static func currentClient() -> SupabaseClient? {
        let cfg = SupabaseConfig.fromInfoPlist()
        guard cfg.isConfigured else { return nil }
        return SupabaseClient(cfg: cfg, store: KeychainSessionStore(name: "parent"))
    }
}
