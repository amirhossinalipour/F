# Focus Mode — Android implementation

- The setup screen offers Normal and Focus modes for timed study sessions.
- Focus mode is available only in the native Android APK; browser/PWA versions cannot monitor other apps.
- The user chooses launcher-visible apps to keep available. Unselected third-party apps are sent back to Home when their window opens.
- Essential Android surfaces and default handlers for Home, Phone, SMS, Camera, Alarms, and Settings remain available.
- The optional Accessibility service reads only the event package name. It does not retrieve window content, text, messages, notifications, passwords, or keystrokes (canRetrieveWindowContent=false).
- The allowlist is stored locally in Android SharedPreferences. It is not uploaded to the website or a server.
- The focus target is 5–180 minutes. Reaching the target does not stop the guard; a successfully saved study session or explicit cancellation does.
- Closing the finish form leaves the timer paused and the focus guard active, so the session can be completed later.
- This is a voluntary focus aid, not a security lock. The user can disable Accessibility in Android Settings or uninstall the app at any time.
- The app list uses launcher intent visibility and does not request QUERY_ALL_PACKAGES.

## Build

Run the **Build Android APK** workflow manually from GitHub Actions. The resulting app-debug.apk is uploaded as the masir-motalehe-android-debug-apk artifact.