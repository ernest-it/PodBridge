# The AAP socket is opened through reflection on android.bluetooth.BluetoothSocket,
# which is a platform class, so nothing of ours needs keeping for it.

# The hidden API bypass works by matching the layout of its own helper classes
# against platform internals, so they must not be renamed, merged or stripped.
-keep class org.lsposed.hiddenapibypass.** { *; }
