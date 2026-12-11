package com.droidshield.core.security

object RemoteCommandContract {
    const val ACTION_EXECUTE_REMOTE_COMMAND = "com.droidshield.action.EXECUTE_REMOTE_COMMAND"
    const val ACTION_WAKE_COMMAND_STREAM = "com.droidshield.action.WAKE_COMMAND_STREAM"
    const val EXTRA_COMMAND_ID = "extra_command_id"
    const val EXTRA_DEVICE_ID = "extra_device_id"
    const val EXTRA_COMMAND_TYPE = "extra_command_type"
    const val EXTRA_NONCE = "extra_nonce"
    const val EXTRA_ISSUED_AT = "extra_issued_at"
    const val EXTRA_EXPIRES_AT = "extra_expires_at"
}
