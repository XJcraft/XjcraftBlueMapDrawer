package org.xjcraft.senkosan.bluemap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderChunkTest {

    @Test
    void emptyListStaysAtZero() {
        assertEquals(0, RenderChunk.next(0, 0, 32));
    }

    @Test
    void sizeLargerThanTotalClampsToTotal() {
        assertEquals(10, RenderChunk.next(0, 10, 32));
    }

    @Test
    void exactDivision() {
        assertEquals(32, RenderChunk.next(0, 64, 32));
        assertEquals(64, RenderChunk.next(32, 64, 32));
    }

    @Test
    void remainderClampsOnLastChunk() {
        assertEquals(32, RenderChunk.next(0, 65, 32));
        assertEquals(64, RenderChunk.next(32, 65, 32));
        assertEquals(65, RenderChunk.next(64, 65, 32));
    }

    @Test
    void nonPositiveSizeIsTreatedAsOne() {
        assertEquals(1, RenderChunk.next(0, 10, 0));
        assertEquals(1, RenderChunk.next(0, 10, -5));
    }
}
