package com.guardianflow.child

import android.app.admin.DeviceAdminReceiver

/** Empty on purpose: it only lets the person turn on "Device administrator" for this app. It asks for no policies. */
class GfAdminReceiver : DeviceAdminReceiver()
