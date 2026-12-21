import Foundation
import UIKit
import BackgroundTasks
import GFCore

/// Tells the server this phone is still here: battery level, app/OS version, and (for now) no
/// permission switches, since this phone has no enforcement features built yet (see
/// ios/README.md - lock/block/activity-log are on hold pending Apple's Family Controls
/// entitlement). Sending a heartbeat at all is still worth doing now: it's what lets a parent's
/// device list show "Online" / "Last seen" and battery % for an iOS Kids phone, instead of
/// nothing.
///
/// **Honest limit**: like the Parent app's `DeviceWatch`, this uses `BGAppRefreshTask` in the
/// background, which iOS runs at its own discretion - there is no 15-minutes-like guarantee the
/// way Android's WorkManager gives. The one dependable moment is while this app is actually open,
/// which is when this also runs.
enum ChildHeartbeat {
    static let taskIdentifier = "com.guardianflow.child.heartbeat"

    static func registerBackgroundTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskIdentifier, using: nil) { task in
            guard let task = task as? BGAppRefreshTask else { task.setTaskCompleted(success: false); return }
            scheduleNext()
            let work = Task {
                await send(pairing: currentPairing())
                task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { work.cancel() }
        }
    }

    static func scheduleNext() {
        let request = BGAppRefreshTaskRequest(identifier: taskIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    /// Safe to call whenever the app is open and already linked - not before linking, since
    /// there's no device row to attach a heartbeat to yet.
    static func send(pairing: ChildPairing) async {
        guard await pairing.hasSession() else { return }
        let (osVersion, battery): (String, Int?) = await MainActor.run {
            UIDevice.current.isBatteryMonitoringEnabled = true
            let level = UIDevice.current.batteryLevel
            return (UIDevice.current.systemVersion, level >= 0 ? Int((level * 100).rounded()) : nil)
        }
        _ = await pairing.heartbeat(
            battery: battery,
            appVersion: (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "0",
            osVersion: osVersion,
            model: deviceModelIdentifierGF()
        )
    }

    private static func currentPairing() -> ChildPairing {
        ChildPairing(
            client: SupabaseClient(cfg: SupabaseConfig.fromInfoPlist(), store: KeychainSessionStore(name: "child")),
            installStore: UserDefaultsInstallIdStore()
        )
    }
}
