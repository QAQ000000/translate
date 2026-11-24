package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RemoteErrorSanitizerTest {
    @Test
    public void knownKeyIsRemovedWithoutDependingOnHeaderOrTokenShape() {
        String key = "synthetic-opaque-secret";
        String safe = RemoteErrorSanitizer.redact("HTTP 401: rejected " + key, key);
        assertFalse(safe.contains(key));
        assertTrue(safe.contains("HTTP 401"));
        assertTrue(safe.contains("rejected"));
    }

    @Test
    public void handlesOkHttpHeaderErrorsAndQuotedCredentialFields() {
        String safe = RemoteErrorSanitizer.redact(
                "Unexpected char in x-api-key value: synthetic-header-secret\n"
                        + "\"Authorization\": \"Bearer synthetic-bearer-secret\"\n"
                        + "api_key='synthetic-api-secret'\nretry later");
        assertFalse(safe.contains("synthetic-"));
        assertTrue(safe.contains("Unexpected char"));
        assertTrue(safe.contains("retry later"));
    }

    @Test
    public void removesEscapedKeyAndLeavesOrdinaryErrorsReadable() {
        String key = "synthetic-\"quoted\\secret";
        String escaped = key.replace("\\", "\\\\").replace("\"", "\\\"");
        assertFalse(RemoteErrorSanitizer.redact("invalid JSON: " + escaped, key)
                .contains("synthetic-"));
        assertEquals("HTTP 503: temporarily unavailable",
                RemoteErrorSanitizer.redact("HTTP 503: temporarily unavailable"));
    }
}
