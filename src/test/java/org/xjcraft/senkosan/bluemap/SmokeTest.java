package org.xjcraft.senkosan.bluemap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SmokeTest {

    @Test
    void java25AndTestFrameworkWork() {
        assertEquals(25, Runtime.version().feature());
    }
}
