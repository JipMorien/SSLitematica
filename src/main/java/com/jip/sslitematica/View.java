package com.jip.sslitematica;

/** How much of a build the player sees. */
enum View {
    LAYER("layer", "one layer"),
    WHOLE("whole", "whole build"),
    OUTLINE("outline", "only outline");

    /** Used in the command. */
    final String id;
    final String label;

    View(String id, String label) {
        this.id = id;
        this.label = label;
    }
}
