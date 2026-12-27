package com.jip.sslitematica;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextWidthTest {
    @Test
    void measuresText() {
        assertEquals(6 + 2 + 3 + 6 + 4, TextWidth.of("Wild "));
    }

    /** A normal space is 4 pixels, and a bold zero-width character is 1. */
    @Test
    void blankIsExactToThePixel() {
        for (int width = 0; width <= 200; width++) {
            String blank = TextWidth.blank(width);
            long spaces = blank.chars().filter(character -> character == ' ').count();
            long pixels = blank.chars().filter(character -> character == '\u200c').count();
            assertEquals(width, spaces * 4 + pixels);
        }
    }
}
