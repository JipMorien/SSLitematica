package com.jip.sslitematica;

/**
 * How wide text is in the game's normal font. Dialogs centre every row, so rows only line up if they are
 * equally wide, and the only way to do that is adding invisible characters.
 */
final class TextWidth {
    private static final int SPACE = 4;
    /** Has no width of its own, but bold makes every character 1 pixel wider. */
    private static final String ONE_PIXEL_IF_BOLD = "\u200c";

    private TextWidth() {
    }

    static int of(String text) {
        return text.chars().map(TextWidth::of).sum();
    }

    /** Invisible text of exactly this many pixels. */
    static String blank(int width) {
        int rest = width % SPACE;
        return " ".repeat(width / SPACE) + (rest == 0 ? "" : "§l" + ONE_PIXEL_IF_BOLD.repeat(rest) + "§r");
    }

    private static int of(int character) {
        return switch (character) {
            case '!', '\'', ',', '.', ':', ';', 'i', '|' -> 2;
            case '`', 'l' -> 3;
            case ' ', '"', '(', ')', '*', 'I', '[', ']', 't', '{', '}' -> 4;
            case '<', '>', 'f', 'k' -> 5;
            case '@', '~' -> 7;
            default -> 6;
        };
    }
}
