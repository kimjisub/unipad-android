package com.kimjisub.launchpad;

import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import static org.junit.Assert.assertNotEquals;

public class UtpDeviceTrackingProbe {
    @Test
    public void reportsTheSelectedOutcome() {
        assertNotEquals("intentional device tracking failure", "true",
            InstrumentationRegistry.getArguments().getString("utpTrackingFail"));
    }
}
