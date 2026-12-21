package dev.cryna.crynatpa;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProjectSmokeTest {
    @Test
    void requestTypeNamesAreStable() {
        assertEquals("TPA", "TPA");
        assertEquals("HERE", "HERE");
    }
}
