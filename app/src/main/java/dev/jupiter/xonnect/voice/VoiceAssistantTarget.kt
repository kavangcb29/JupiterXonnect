package dev.jupiter.xonnect.voice

enum class VoiceAssistantTarget(
    val id: String,
    val label: String,
    val summary: String,
) {
    AUTO(
        id = "auto",
        label = "Auto (Gemini / Default)",
        summary = "Uses system voice assistant / Gemini overlay",
    ),
    GEMINI_APP(
        id = "gemini_app",
        label = "Gemini App",
        summary = "Prefers Google Gemini app overlay",
    ),
    GOOGLE_ASSISTANT(
        id = "google_assistant",
        label = "Google Hands-Free",
        summary = "Uses Google hands-free voice search",
    ),
    SYSTEM_COMMAND(
        id = "system_command",
        label = "System Assistant",
        summary = "Standard Android ACTION_VOICE_COMMAND / ASSIST",
    );

    companion object {
        fun fromId(id: String?): VoiceAssistantTarget =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}
