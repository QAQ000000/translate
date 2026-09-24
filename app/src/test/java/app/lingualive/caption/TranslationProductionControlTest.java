package app.lingualive.caption;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class TranslationProductionControlTest {
    @Test
    public void producesNormallyByDefault() {
        TranslationProductionControl control = new TranslationProductionControl();

        assertTrue(control.shouldProduceStable());
        assertTrue(control.shouldProduceDraft(false));
        assertTrue(control.shouldProduceDraft(true));
    }

    @Test
    public void permanentFailureStopsProductionUntilConfigurationChanges() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onPermanentFailure();

        assertFalse(control.shouldProduceStable());
        assertFalse(control.shouldProduceDraft(false));
        assertFalse(control.shouldProduceDraft(true));
        assertTrue(control.isPermanentlyStopped());

        control.onConfigurationChanged();

        assertTrue(control.shouldProduceStable());
        assertTrue(control.shouldProduceDraft(false));
        assertFalse(control.isPermanentlyStopped());
    }

    @Test
    public void overloadPausesOnlyDraftProductionUntilQueueDrains() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();

        assertTrue(control.isOverloadPaused());
        assertTrue("stable source remains admissible", control.shouldProduceStable());
        assertFalse("backlog blocks drafts", control.shouldProduceDraft(true));
        assertFalse("still draining", control.shouldProduceDraft(true));
        assertTrue("drained queue resumes drafts", control.shouldProduceDraft(false));
        assertFalse(control.isOverloadPaused());
        assertTrue(control.shouldProduceDraft(false));
    }

    @Test
    public void permanentFailureOverridesOverloadPause() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();
        control.onPermanentFailure();

        assertFalse(control.isOverloadPaused());
        assertFalse("permanent stop does not resume on an empty queue",
                control.shouldProduceDraft(false));
        assertFalse(control.shouldProduceStable());
    }

    @Test
    public void configurationChangeClearsBothStops() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();
        control.onConfigurationChanged();
        assertTrue(control.shouldProduceDraft(true));
        assertTrue(control.shouldProduceStable());

        control.onPermanentFailure();
        control.onConfigurationChanged();
        assertTrue(control.shouldProduceDraft(true));
    }
}
