package com.jip.sslitematica;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessTest {
    @Test
    void onlyTheExactWordLetsEveryoneIn() {
        assertTrue(Access.isForEveryone(" Everyone "));
        assertFalse(Access.isForEveryone("operators"));
        assertThrows(IllegalArgumentException.class, () -> Access.isForEveryone("yes"));
        assertThrows(IllegalArgumentException.class, () -> Access.isForEveryone(""));
    }
}
