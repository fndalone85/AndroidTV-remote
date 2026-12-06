package com.example.tvremote

enum class RemoteKey(
    val androidKeyCode: Int,
    val samsungKey: String,
    val hidKeyboardUsage: Byte = 0,
    val hidConsumerUsage: Int = 0
) {
    POWER(androidKeyCode = 26, samsungKey = "KEY_POWER", hidConsumerUsage = 0x0030),
    INPUT(androidKeyCode = 178, samsungKey = "KEY_SOURCE", hidConsumerUsage = 0x00B8),
    MUTE(androidKeyCode = 164, samsungKey = "KEY_MUTE", hidConsumerUsage = 0x00E2),
    DPAD_UP(androidKeyCode = 19, samsungKey = "KEY_UP", hidKeyboardUsage = 0x52.toByte()),
    DPAD_DOWN(androidKeyCode = 20, samsungKey = "KEY_DOWN", hidKeyboardUsage = 0x51.toByte()),
    DPAD_LEFT(androidKeyCode = 21, samsungKey = "KEY_LEFT", hidKeyboardUsage = 0x50.toByte()),
    DPAD_RIGHT(androidKeyCode = 22, samsungKey = "KEY_RIGHT", hidKeyboardUsage = 0x4F.toByte()),
    DPAD_CENTER(androidKeyCode = 23, samsungKey = "KEY_ENTER", hidKeyboardUsage = 0x28.toByte()),
    BACK(androidKeyCode = 4, samsungKey = "KEY_RETURN", hidConsumerUsage = 0x0224),
    HOME(androidKeyCode = 3, samsungKey = "KEY_HOME", hidConsumerUsage = 0x0223),
    MENU(androidKeyCode = 82, samsungKey = "KEY_MENU", hidConsumerUsage = 0x0040),
    VOLUME_UP(androidKeyCode = 24, samsungKey = "KEY_VOLUP", hidConsumerUsage = 0x00E9),
    VOLUME_DOWN(androidKeyCode = 25, samsungKey = "KEY_VOLDOWN", hidConsumerUsage = 0x00EA),
    CHANNEL_UP(androidKeyCode = 166, samsungKey = "KEY_CHUP", hidConsumerUsage = 0x009C),
    CHANNEL_DOWN(androidKeyCode = 167, samsungKey = "KEY_CHDOWN", hidConsumerUsage = 0x009D),
    MEDIA_REWIND(androidKeyCode = 89, samsungKey = "KEY_REWIND", hidConsumerUsage = 0x00B4),
    MEDIA_PLAY_PAUSE(androidKeyCode = 85, samsungKey = "KEY_PLAY_PAUSE", hidConsumerUsage = 0x00CD),
    MEDIA_FAST_FORWARD(androidKeyCode = 90, samsungKey = "KEY_FF", hidConsumerUsage = 0x00B3)
}
