package app.lingualive.caption;

import java.util.regex.Pattern;

/** Removes credentials from remote errors before they reach UI, logs or truncation. */
final class RemoteErrorSanitizer {
    private static final String REDACTED = "[REDACTED]";
    private static final Pattern CREDENTIAL_FIELD = Pattern.compile(
            "(?i)(\\b(?:authorization|x-api-key|api[_-]?key)\\b[\"']?"
                    + "(?:\\s+value)?\\s*[:=]\\s*)"
                    + "(?:\"[^\"]*\"|'[^']*'|[^\\r\\n,;]+)");
    private static final Pattern BEARER = Pattern.compile(
            "(?i)\\bBearer\\s+[^\\s\"',;]+");

    private RemoteErrorSanitizer() {
    }

    static String redact(String message, String... secrets) {
        String safe = message == null ? "" : message;
        if (secrets != null) {
            for (String secret : secrets) {
                if (secret == null || secret.isEmpty()) {
                    continue;
                }
                // A JSON parse error may contain the escaped input rather than its value.
                String escaped = secret.replace("\\", "\\\\").replace("\"", "\\\"");
                safe = safe.replace(escaped, REDACTED).replace(secret, REDACTED);
            }
        }
        safe = CREDENTIAL_FIELD.matcher(safe).replaceAll("$1" + REDACTED);
        return BEARER.matcher(safe).replaceAll("Bearer " + REDACTED);
    }
}
