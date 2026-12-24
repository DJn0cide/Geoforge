package com.geoforge.core;

import com.geoforge.core.model.SectionColours;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Which built sections must be built again when the season moves on. Colours here: 0 plain, 100 summer, 200 autumn. */
class SectionColoursTest {
    private final SectionColours s = new SectionColours();

    @Test void onlyWhatChangedEnoughToBeSeen() {
        s.change(true);
        assertFalse(s.look(1, 100, 100 + SectionColours.SEEN - 1, 0));
        assertTrue(s.look(1, 100, 100 + SectionColours.SEEN, 0));       // against what it was built with, not against the last step
        assertFalse(s.look(1, 100, 100 + SectionColours.SEEN, 0));
    }

    @Test void aSectionNeverLookedAtIsBuiltAgainAfterAnInterruptedPass() {
        s.change(true);                         // summer -> autumn, the pass is not finished: section 7 was drawn in summer and is not looked at
        s.change(false);                        // the next step
        assertTrue(s.look(7, 200, 200, 0));     // the step before says "autumn already", which is not how it was drawn
        assertFalse(s.look(7, 200, 200, 0));
        s.change(false);                        // still no pass finished
        assertTrue(s.look(8, 200, 200, 0));
        s.change(true);
        assertFalse(s.look(9, 200, 200, 0));    // from here on the step before is right again
    }

    @Test void firstSeenIsMarkedTwice() {       // its first build may still have run with the old date
        s.change(true);
        assertTrue(s.look(3, 100, 200, 1000));
        assertEquals(SectionColours.NONE, s.again(1000 + SectionColours.WAIT - 1));
        assertEquals(3, s.again(1000 + SectionColours.WAIT));
        assertEquals(SectionColours.NONE, s.again(9999));
        s.change(true);
        assertTrue(s.look(3, 200, 100, 2000));  // known by now: once is enough
        assertEquals(SectionColours.NONE, s.again(9999));
    }

    @Test void forgotten() {
        s.change(true);
        assertTrue(s.look(4, 100, 200, 0));
        s.forget(4);
        assertFalse(s.look(4, 200, 200, 0));
        s.reset();
        assertEquals(SectionColours.NONE, s.again(9999));
    }
}
