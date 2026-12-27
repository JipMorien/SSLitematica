package com.jip.sslitematica;

/**
 * How wide text is in the game's normal font. Dialogs centre every row, so rows only line up if they are
 * equally wide, and spaces are the only way to do that.
 */
final class TextWidth {
    /** Room that is always added, because spaces can't fill 1, 2, 3, 6, 7 or 11 pixels. */
    private static final int GAP = 12;
    private static final int SPACE = 4;
    private static final int BOLD_SPACE = 5;

    private TextWidth() {
    }

    static int of(String text) {
        return text.chars().map(TextWidth::of).sum();
    }

    /** Spaces that fill a column up to its widest text, plus a gap. §l makes the last ones bold, so a pixel wider. */
    static String padding(int width, int widest) {
        int missing = widest - width + GAP;
        int bold = missing % SPACE;
        return " ".repeat((missing - bold * BOLD_SPACE) / SPACE) + (bold == 0 ? "" : "§l" + " ".repeat(bold) + "§r");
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
