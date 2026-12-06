package com.example.tvremote

enum class RemoteKey(
    val androidKeyCode: Int,
    val hidKeyboardUsage: Byte = 0,
    val hidConsumerUsage: Int = 0
) {
    POWER(androidKeyCode = 26, hidConsumerUsage = 0x0030),
    INPUT(androidKeyCode = 178, hidConsumerUsage = 0x00B8),
    MUTE(androidKeyCode = 164, hidConsumerUsage = 0x00E2),
    DPAD_UP(androidKeyCode = 19, hidKeyboardUsage = 0x52.toByte()),
    DPAD_DOWN(androidKeyCode = 20, hidKeyboardUsage = 0x51.toByte()),
    DPAD_LEFT(androidKeyCode = 21, hidKeyboardUsage = 0x50.toByte()),
    DPAD_RIGHT(androidKeyCode = 22, hidKeyboardUsage = 0x4F.toByte()),
    DPAD_CENTER(androidKeyCode = 23, hidKeyboardUsage = 0x28.toByte()),
    BACK(androidKeyCode = 4, hidConsumerUsage = 0x0224),
    HOME(androidKeyCode = 3, hidConsumerUsage = 0x0223),
    MENU(androidKeyCode = 82, hidConsumerUsage = 0x0040),
    VOLUME_UP(androidKeyCode = 24, hidConsumerUsage = 0x00E9),
    VOLUME_DOWN(androidKeyCode = 25, hidConsumerUsage = 0x00EA),
    CHANNEL_UP(androidKeyCode = 166, hidConsumerUsage = 0x009C),
    CHANNEL_DOWN(androidKeyCode = 167, hidConsumerUsage = 0x009D),
    MEDIA_REWIND(androidKeyCode = 89, hidConsumerUsage = 0x00B4),
    MEDIA_PLAY_PAUSE(androidKeyCode = 85, hidConsumerUsage = 0x00CD),
    MEDIA_FAST_FORWARD(androidKeyCode = 90, hidConsumerUsage = 0x00B3)
}
