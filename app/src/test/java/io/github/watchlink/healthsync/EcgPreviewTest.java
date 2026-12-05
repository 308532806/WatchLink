package io.github.watchlink.healthsync;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class EcgPreviewTest {
    @Test public void stableWindowSkipsInitialSettlingOnStandardRecordings() {
        var source = Collections.nCopies(15000, 100_000f);
        var phone = EcgPreview.prepare(source, 500, 400);
        assertEquals(1251, phone.points().size());
        assertEquals(2f, phone.from(), 0f);
        assertEquals(4.5f, phone.until(), 0f);
        assertEquals(2f, phone.points().get(0).seconds(), 0f);
        assertEquals(4.5f, phone.points().get(1250).seconds(), 0f);
        var wide = EcgPreview.prepare(source, 500, 700);
        assertEquals(2501, wide.points().size());
        assertEquals(2f, wide.from(), 0f);
        assertEquals(7f, wide.until(), 0f);
    }

    @Test public void centersAsymmetricQrsEnvelopeWithTopHeadroom() {
        var samples = new ArrayList<>(Collections.nCopies(3001, 400_000f));
        // Narrow 5-sample QRS R-peak (+1.2 mV) and smaller S-trough (-0.3 mV).
        for (int i = 1500; i < 1505; i++) samples.set(i, 1_600_000f);
        for (int i = 1505; i < 1510; i++) samples.set(i, 100_000f);
        var result = EcgPreview.prepare(samples, 500, 400);
        assertEquals(0, result.points().get(0).millivolts(), 0.0001);
        assertEquals(1.2, result.points().get(500).millivolts(), 0.0001);
        var frame = EcgPreview.frame(result, 15.86f);
        // Line renderer height (gain * (high - low)) must match physical grid height so line and gradient fill align.
        assertEquals(15.86f, (frame.high() - frame.low()) * frame.gain(), 0.01f);
        assertTrue("Top headroom above R-peak >= 25%", (frame.high() - 1.2f) / (frame.high() - frame.low()) >= 0.25f);
        assertTrue("Bottom margin below S-trough >= 14%", (-0.3f - frame.low()) / (frame.high() - frame.low()) >= 0.14f);
        assertTrue("Waveform shifted slightly downward so R-peak has extra top headroom", frame.high() - 1.2f > -0.3f - frame.low());
        assertEquals(1_600_000f, samples.get(1500), 0);
    }

    @Test public void emptyShortFlatAndOutlierLimitsAreSafe() {
        assertTrue(EcgPreview.prepare(List.of(), 500, 400).points().isEmpty());
        assertTrue(EcgPreview.prepare(Collections.nCopies(499, 0f), 500, 400).points().isEmpty());
        assertEquals(1, EcgPreview.prepare(Collections.nCopies(501, 0f), 500, 400).points().size());
        var flat = EcgPreview.prepare(Collections.nCopies(600, 0f), 500, 400);
        var flatFrame = EcgPreview.frame(flat, 15.8f);
        assertEquals(10f, flatFrame.gain(), 0.01f);
        assertTrue(flatFrame.low() < -0.6f && flatFrame.high() > 0.8f);
        var samples = new ArrayList<>(Collections.nCopies(1751, 0f));
        for (int i = 600; i < 700; i++) samples.set(i, 10_000_000f);
        var outlier = EcgPreview.prepare(samples, 500, 400);
        var outlierFrame = EcgPreview.frame(outlier, 15.8f);
        assertEquals(1.5f, outlierFrame.gain(), 0.01f);
        assertEquals(15.8f, (outlierFrame.high() - outlierFrame.low()) * outlierFrame.gain(), 0.05f);
        samples.set(501, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> EcgPreview.prepare(samples, 500, 400));
    }
}
