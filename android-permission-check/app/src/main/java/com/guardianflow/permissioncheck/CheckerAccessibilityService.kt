package com.guardianflow.permissioncheck

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Test only. It exists so Android lists it under Accessibility; it deliberately reads and stores nothing. */
class CheckerAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty.
    }

    override fun onInterrupt() {
        // Intentionally empty.
    }
}
