package app.lingualive.caption;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class TranslationProductionControlTest {
    @Test
    public void producesNormallyByDefault() {
        TranslationProductionControl control = new TranslationProductionControl();

        assertTrue(control.shouldProduce(false));
        assertTrue(control.shouldProduce(true));
    }

    @Test
    public void permanentFailureStopsProductionUntilConfigurationChanges() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onPermanentFailure();

        assertFalse(control.shouldProduce(false));
        assertFalse(control.shouldProduce(true));
        assertTrue(control.isPermanentlyStopped());

        control.onConfigurationChanged();

        assertTrue(control.shouldProduce(false));
        assertFalse(control.isPermanentlyStopped());
    }

    @Test
    public void overloadPausesProductionUntilQueueDrains() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();

        assertTrue(control.isOverloadPaused());
        assertFalse("backlog blocks new offers", control.shouldProduce(true));
        assertFalse("still draining", control.shouldProduce(true));
        assertTrue("drained queue resumes production", control.shouldProduce(false));
        assertFalse(control.isOverloadPaused());
        assertTrue(control.shouldProduce(false));
    }

    @Test
    public void permanentFailureOverridesOverloadPause() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();
        control.onPermanentFailure();

        assertFalse(control.isOverloadPaused());
        assertFalse("permanent stop does not resume on an empty queue",
                control.shouldProduce(false));
    }

    @Test
    public void configurationChangeClearsBothStops() {
        TranslationProductionControl control = new TranslationProductionControl();

        control.onOverload();
        control.onConfigurationChanged();
        assertTrue(control.shouldProduce(true));

        control.onPermanentFailure();
        control.onConfigurationChanged();
        assertTrue(control.shouldProduce(true));
    }
}
