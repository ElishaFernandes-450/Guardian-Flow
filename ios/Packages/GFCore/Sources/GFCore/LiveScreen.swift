import Foundation

private enum LiveScreenError: Error { case malformed }

public extension ParentFamily {
    private func sendLiveCommand(familyId: String, childId: String, deviceId: String, command: String) async -> ApiResult<String> {
        guard let uid = await client.userId else {
            return .err(code: "session_ended", message: ErrorText.friendly(code: "session_ended", rawMessage: nil, httpStatus: 401), httpStatus: 401)
        }
        let row: [String: Any] = [
            "family_id": familyId, "child_id": childId, "device_id": deviceId, "command": command,
            "status": "pending", "created_by": uid,
            "expires_at": ISO8601DateFormatter().string(from: Date().addingTimeInterval(120)),
        ]
        return await client.insert(table: "device_commands", row: row).map { rows throws -> String in
            guard let first = rows.first as? [String: Any], let id = first["id"] as? String else { throw LiveScreenError.malformed }
            return id
        }
    }

    /// Asks the child's phone to start sharing its screen. Returns the new command's id, which
    /// you poll with `commandStatus`.
    func requestLive(familyId: String, childId: String, deviceId: String) async -> ApiResult<String> {
        await sendLiveCommand(familyId: familyId, childId: childId, deviceId: deviceId, command: "live_view")
    }

    /// Tells the child's phone to stop sharing its screen.
    func stopLive(familyId: String, childId: String, deviceId: String) async -> ApiResult<String> {
        await sendLiveCommand(familyId: familyId, childId: childId, deviceId: deviceId, command: "live_view_stop")
    }

    /// The current status of a live-screen (or any device) command: "pending", "delivered",
    /// "completed", "failed", or nil if the row can't be found.
    func commandStatus(id: String) async -> ApiResult<String?> {
        (await client.select(table: "device_commands", query: "select=status&id=eq.\(id)"))
            .map { rows in (rows.first as? [String: Any])?["status"] as? String }
    }

    /// The newest live-screen picture, as JPEG bytes. Only has anything once the command's
    /// status is "delivered". `fresh: true` (the default) is important here — without it, a
    /// cached copy of the previous frame could be returned instead of the latest one.
    func liveFrame(familyId: String, childId: String) async -> ApiResult<Data> {
        await client.downloadObject(bucket: "live-view", path: "\(familyId)/\(childId)/frame.jpg", fresh: true)
    }
}
