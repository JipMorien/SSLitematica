package com.jip.sslitematica;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BlueprintLibraryTest {
    @Test
    void keepsNormalNames() throws IOException {
        assertEquals("Wizard Tower (v2.1)", BlueprintLibrary.safeName("Wizard Tower (v2.1).litematic"));
        assertEquals("BIG", BlueprintLibrary.safeName("BIG.LITEMATIC"));
    }

    @Test
    void removesFoldersAndStrangeCharacters() throws IOException {
        assertEquals("evil", BlueprintLibrary.safeName("../../mods/evil.litematic"));
        assertEquals("evil", BlueprintLibrary.safeName("C:\\Windows\\evil.litematic"));
        assertEquals("a_b_c", BlueprintLibrary.safeName("a:b\u0000c.litematic"));
        assertEquals("blueprint", BlueprintLibrary.safeName("...litematic"));
        assertEquals("_con", BlueprintLibrary.safeName("con.litematic"));
        assertEquals("_NUL.x", BlueprintLibrary.safeName("NUL.x.litematic"));
        assertEquals(60, BlueprintLibrary.safeName("x".repeat(500) + ".litematic").length());
    }

    @Test
    void refusesOtherFiles() {
        assertThrows(IOException.class, () -> BlueprintLibrary.safeName("mod.jar"));
        assertThrows(IOException.class, () -> BlueprintLibrary.safeName(""));
    }
}
