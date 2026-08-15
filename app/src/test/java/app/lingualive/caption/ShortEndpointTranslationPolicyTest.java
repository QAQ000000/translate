package app.lingualive.caption;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ShortEndpointTranslationPolicyTest {
    @Test
    public void holdsShortJapaneseSemanticEndpoint() {
        assertTrue(ShortEndpointTranslationPolicy.shouldHold(
                "あら", "ja", EndpointReason.MODEL));
        assertFalse(ShortEndpointTranslationPolicy.shouldHold(
                "動かないで", "ja", EndpointReason.MODEL));
        assertFalse(ShortEndpointTranslationPolicy.shouldHold(
                "あら", "en", EndpointReason.MODEL));
        assertFalse(ShortEndpointTranslationPolicy.shouldHold(
                "あら", "ja", EndpointReason.MAX_DURATION));
    }

    @Test
    public void turnsHeldSuffixIntoJapaneseMergePrefix() {
        assertEquals("あら、", ShortEndpointTranslationPolicy.deferredFragment(
                "あら", "あら", "ja"));
        assertEquals("、", ShortEndpointTranslationPolicy.deferredFragment(
                "", "あら", "ja"));
    }

    @Test
    public void holdsJapaneseContinuationParticlesLonger() {
        assertEquals(ShortEndpointTranslationPolicy.CONTINUATION_HOLD_MS,
                ShortEndpointTranslationPolicy.holdDurationMs("し。", "ja"));
        assertEquals(ShortEndpointTranslationPolicy.CONTINUATION_HOLD_MS,
                ShortEndpointTranslationPolicy.holdDurationMs("けど。", "ja"));
        assertEquals(ShortEndpointTranslationPolicy.HOLD_MS,
                ShortEndpointTranslationPolicy.holdDurationMs("はあ。", "ja"));
        assertEquals(ShortEndpointTranslationPolicy.HOLD_MS,
                ShortEndpointTranslationPolicy.holdDurationMs("し。", "zh-CN"));
    }

    @Test
    public void holdsAndDirectlyJoinsIncompleteJapaneseVerbEnding() {
        assertTrue(ShortEndpointTranslationPolicy.shouldHold(
                "と話していまし。", "ja", EndpointReason.MODEL));
        assertEquals(ShortEndpointTranslationPolicy.CONTINUATION_HOLD_MS,
                ShortEndpointTranslationPolicy.holdDurationMs(
                        "と話していまし。", "ja"));
        assertEquals("まし", ShortEndpointTranslationPolicy.deferredFragment(
                "まし", "と話していまし。", "ja"));
        assertEquals("", ShortEndpointTranslationPolicy.deferredFragment(
                "", "と話していまし。", "ja"));

        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        assertTrue(buffer.offerStable(ShortEndpointTranslationPolicy.deferredFragment(
                "と話していまし", "と話していまし。", "ja"), false).isEmpty());
        assertTrue(buffer.offerStable(ShortEndpointTranslationPolicy.deferredFragment(
                "た", "た。", "ja"), false).isEmpty());
        assertEquals("と話していました。", SubtitlePunctuation.atEndpoint(
                buffer.drainPending(), "ja"));
    }

    @Test
    public void heldInterjectionMergesWithFollowingSentence() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();

        assertTrue(ShortEndpointTranslationPolicy.shouldHold(
                "あら。", "ja", EndpointReason.MODEL));
        assertTrue(buffer.offerStable(
                ShortEndpointTranslationPolicy.deferredFragment(
                        "あら", "あら。", "ja"), false)
                .isEmpty());
        assertEquals("あら、", buffer.pendingText());

        assertTrue(buffer.offerStable("動かないで", false).isEmpty());
        assertEquals(List.of("あら、動かないで。"), buffer.offerStable(
                SubtitlePunctuation.fragmentAtEndpoint("", "動かないで。", "ja"), true));
        assertEquals("", buffer.pendingText());
    }
}
