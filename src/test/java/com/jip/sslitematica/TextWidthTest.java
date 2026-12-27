package com.jip.sslitematica;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextWidthTest {
    @Test
    void measuresText() {
        assertEquals(6 + 2 + 3 + 6 + 4, TextWidth.of("Wild "));
    }

    /** Whatever the difference is, the padding must fill it to the pixel. */
    @Test
    void paddingAlwaysFillsTheColumn() {
        for (int width = 0; width <= 200; width++) {
            String padding = TextWidth.padding(width, 200);
            int bold = padding.contains("§l") ? padding.length() - padding.indexOf("§l") - 4 : 0;
            int normal = padding.replace("§l", "").replace("§r", "").length() - bold;
            assertEquals(200 + 12, width + normal * 4 + bold * 5);
        }
    }
}
