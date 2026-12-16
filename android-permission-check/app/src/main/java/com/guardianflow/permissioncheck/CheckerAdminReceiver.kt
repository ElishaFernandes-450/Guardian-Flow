package com.guardianflow.permissioncheck

import android.app.admin.DeviceAdminReceiver

/** Test only. Lets the app ask Android to list it as a device administrator (it can only lock the screen). */
class CheckerAdminReceiver : DeviceAdminReceiver()
