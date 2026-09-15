package app.lingualive.caption;

import java.util.Locale;

/** Wire format used by a user-configured remote translation endpoint. */
enum RemoteApiFormat {
    ANTHROPIC_MESSAGES("anthropic_messages", "Anthropic Messages"),
    OPENAI_RESPONSES("openai_responses", "OpenAI Responses");

    final String id;
    final String displayName;

    RemoteApiFormat(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    static RemoteApiFormat fromId(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        for (RemoteApiFormat format : values()) {
            if (format.id.equals(normalized)) {
                return format;
            }
        }
        return ANTHROPIC_MESSAGES;
    }
}
